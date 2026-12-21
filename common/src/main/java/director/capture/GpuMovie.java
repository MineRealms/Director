package director.capture;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.lwjgl.opengl.*;
import static org.lwjgl.opengl.GL43C.*;
import static org.lwjgl.glfw.GLFW.*;

/** Converts in VRAM, interops in VRAM. Only compressed bytes go through the pipe. */
final class GpuMovie implements DirectMovie {
    final int w,h,width,height,pitch,scale;
    final boolean pq;
    static int supersample=1;
    static float focus=8,aperture,shutter;
    static int depth;
    static float farPlane=512;
    static float[] motion;
    private final Path output,log,partial;
    private final int[] ids=new int[3];
    private int program,queued,written;
    private long payload,computeNs,encodeNs,waitNs,start;
    private final ArrayDeque<Future<Void>> pending=new ArrayDeque<>(3);
    private long sharedContext;
    private volatile Thread contextThread;
    private final long[] fences=new long[3];
    private final ExecutorService worker=Executors.newSingleThreadExecutor(task->{
        Thread t=new Thread(()->{
            try{task.run();}finally{GL.setCapabilities(null);glfwMakeContextCurrent(0);}
        },"Director CUDA encoder");t.setDaemon(true);contextThread=t;return t;
    });
    private Process ffmpeg;
    private OutputStream stream;
    private NativeEncoder encoder;
    private boolean closed;
    private final int[] locations=new int[12];
    private static final String[] NAMES={"size","pitchWords","scaleFactor","hdr","focus","aperture","shutter","linearSource","prevFromClip","nearPlane","farPlane"};
    private static final float[] IDENTITY={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};

    GpuMovie(Path path,int width,int height,int fps,boolean hdr)throws IOException{
        this(path,width,height,fps,hdr,false);
    }
    GpuMovie(Path path,int width,int height,int fps,boolean hdr,boolean live)throws IOException{
        this.width=width;this.height=height;scale=supersample;
        w=width/scale;h=height/scale;pq=hdr;
        output=path;log=path.resolveSibling(path.getFileName()+".log");
        partial=path.resolveSibling("partial-"+path.getFileName());
        pitch=((w*(pq?2:1)+255)/256)*256;
        if(Files.exists(path)||Files.exists(partial))throw new FileAlreadyExistsException(path.toString());
        if(!GL.getCapabilities().OpenGL43 || !glGetString(GL_VENDOR).toLowerCase(Locale.ROOT).contains("nvidia"))
            throw new IOException("需要由 NVIDIA 渲染的 OpenGL 4.3 上下文");
        if(w%2!=0||h%2!=0||w*scale!=width||h*scale!=height||w>4096||h>2160)
            throw new IOException("NVENC 输出宽高须为偶数，最大 4096 × 2160");
        int old=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
        try{
            build();
            long bytes=(long)pitch*h*3/2;
            for(int i=0;i<3;i++){
                ids[i]=glGenBuffers();
                glBindBuffer(GL_SHADER_STORAGE_BUFFER,ids[i]);glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,GL_DYNAMIC_COPY);
                if(glGetBufferParameteri(GL_SHADER_STORAGE_BUFFER,GL_BUFFER_SIZE)!=bytes)throw new IOException("显存不足");
            }
            encoder=new NativeEncoder(ids,w,h,pitch,fps,pq);
            glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
            try{sharedContext=glfwCreateWindow(1,1,"Director encoder",0,glfwGetCurrentContext());}
            finally{glfwWindowHint(GLFW_VISIBLE,GLFW_TRUE);}
            if(sharedContext==0)throw new IOException("Cannot create a shared GL context");
            try{
                worker.submit(()->{
                    glfwMakeContextCurrent(sharedContext);
                    GL.createCapabilities();
                }).get(10,TimeUnit.SECONDS);
            }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
            catch(ExecutionException|TimeoutException e){throw new IOException("Cannot activate shared GL context",e);}
            var command=new ArrayList<>(List.of(System.getProperty("director.ffmpeg","ffmpeg"),"-nostdin","-hide_banner","-loglevel","error","-n",
                "-fflags","+genpts","-r",String.valueOf(fps),"-f",pq?"hevc":"h264","-i","pipe:0","-c:v","copy","-an"));
            if(pq)Collections.addAll(command,"-tag:v","hvc1");
            command.addAll(VideoPipe.muxOptions(live));
            command.add(partial.toString());
            ffmpeg=new ProcessBuilder(command).redirectError(log.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            stream=new BufferedOutputStream(ffmpeg.getOutputStream(),65536);
            start=System.nanoTime();
        }catch(IOException|RuntimeException|Error failure){close();throw failure;}
        finally{glBindBuffer(GL_SHADER_STORAGE_BUFFER,old);}
    }
    private void build()throws IOException{
        try(InputStream file=GpuMovie.class.getResourceAsStream("/director/yuv.comp")){
            if(file==null)throw new IOException("Missing yuv.comp");
            int cs=glCreateShader(GL_COMPUTE_SHADER);
            try{
                glShaderSource(cs,new String(file.readAllBytes(),StandardCharsets.UTF_8));glCompileShader(cs);
                if(glGetShaderi(cs,GL_COMPILE_STATUS)==0)throw new IOException(glGetShaderInfoLog(cs));
                program=glCreateProgram();glAttachShader(program,cs);glLinkProgram(program);
                if(glGetProgrami(program,GL_LINK_STATUS)==0)throw new IOException(glGetProgramInfoLog(program));
                for(int i=0;i<NAMES.length;i++)locations[i]=glGetUniformLocation(program,NAMES[i]);
            }finally{glDeleteShader(cs);}
        }
    }
    @Override public void capture(int tex)throws IOException{
        if(closed)throw new IOException("Native recorder closed");
        if(pending.size()==ids.length)drain();
        long tick=System.nanoTime();
        int prog=glGetInteger(GL_CURRENT_PROGRAM),active=glGetInteger(GL_ACTIVE_TEXTURE);
        int old=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING),base=glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING,0);
        long offset=glGetInteger64i(GL_SHADER_STORAGE_BUFFER_START,0),bytes=glGetInteger64i(GL_SHADER_STORAGE_BUFFER_SIZE,0);
        glActiveTexture(GL_TEXTURE0);int src=glGetInteger(GL_TEXTURE_BINDING_2D),s0=glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(GL_TEXTURE1);int z=glGetInteger(GL_TEXTURE_BINDING_2D),s1=glGetInteger(GL_SAMPLER_BINDING);
        try{
            glBindSampler(1,0);glBindTexture(GL_TEXTURE_2D,depth>0?depth:tex);
            glActiveTexture(GL_TEXTURE0);glBindSampler(0,0);glBindTexture(GL_TEXTURE_2D,tex);
            if(queued==0 && (glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_WIDTH)!=width||
               glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_HEIGHT)!=height))throw new IOException("Invalid capture texture dimensions");
            glUseProgram(program);
            glUniform2i(locations[0],w,h);glUniform1i(locations[1],pitch/4);glUniform1i(locations[2],scale);
            glUniform1i(locations[3],pq?1:0);glUniform1f(locations[4],focus);
            glUniform1f(locations[5],depth>0?aperture:0);glUniform1f(locations[6],depth>0 && motion!=null?shutter:0);
            int format=glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_INTERNAL_FORMAT);
            glUniform1i(locations[7],pq && (format==GL_RGBA16F||format==GL_RGBA32F)?1:0);
            glUniformMatrix4fv(locations[8],false,motion==null?IDENTITY:motion);
            glUniform1f(locations[9],.05f);glUniform1f(locations[10],farPlane);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,ids[queued%3]);
            glDispatchCompute((w+31)/32,(h+15)/16,1);
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT|GL_SHADER_STORAGE_BARRIER_BIT);
            // Submit GL commands before the worker imports this slot. CUDA's map
            // operation orders these GL writes before NVENC can read the buffer.
            fences[queued%3]=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            glFlush();
            int index=queued++;
            pending.addLast(worker.submit(()->{encode(index);return null;}));
        }finally{
            if(base!=0&&bytes>0)glBindBufferRange(GL_SHADER_STORAGE_BUFFER,0,base,offset,bytes);
            else glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,base);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,old);
            glUseProgram(prog);
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,src);glBindSampler(0,s0);
            glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,z);glBindSampler(1,s1);
            glActiveTexture(active);computeNs+=System.nanoTime()-tick;
        }
    }
    private void drain()throws IOException{
        long t=System.nanoTime();
        try{
            pending.removeFirst().get(20,TimeUnit.SECONDS);
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new IOException(e);
        }catch(ExecutionException e){
            throw new IOException("GPU encoder: "+e.getCause(),e.getCause());
        }catch(TimeoutException e){throw new IOException("GPU encoder timeout",e);}
        finally{waitNs+=System.nanoTime()-t;}
    }
    private void encode(int index)throws IOException{
        long t=System.nanoTime();
        if(index!=written)throw new IOException("Out of order GPU frame");
        int slot=index%3;
        long fence=fences[slot];
        try{
            int status;
            do{
                if(Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
                status=glClientWaitSync(fence,0,100_000_000L);
            }while(status==GL_TIMEOUT_EXPIRED);
            if(status==GL_WAIT_FAILED)throw new IOException("Shared GL fence failed");
        }finally{glDeleteSync(fence);fences[slot]=0;}
        byte[] compressed=encoder.packet(index%3,index);
        if(compressed==null||compressed.length==0||!ffmpeg.isAlive())throw new IOException("No encoded frame, see "+log);
        stream.write(compressed);payload+=compressed.length;written++;encodeNs+=System.nanoTime()-t;
    }
    @Override public String codec(){return pq?"cuda-gl-nvenc-hevc-pq":"cuda-gl-nvenc-h264";}
    @Override public void finish()throws IOException{
        try{
            while(!pending.isEmpty())drain();
            stream.close();stream=null;
            if(written==0||written!=queued||!ffmpeg.waitFor(30,TimeUnit.SECONDS)||ffmpeg.exitValue()!=0||Files.size(partial)==0)
                throw new IOException("Mux failed, see "+log);
            Files.move(partial,output);
            Files.writeString(output.resolveSibling(output.getFileName()+".stats"),String.format(Locale.ROOT,
                "encoder=%s%nframes=%d%ninput=%dx%d%noutput=%dx%d%nseconds=%.3f%nrawReadbackBytes=0%ncompressedBytes=%d%nsubmitMs=%.3f%nencodeMuxMs=%.3f%nqueueWaitMs=%.3f%n",
                codec(),written,width,height,w,h,(System.nanoTime()-start)/1e9,payload,computeNs/1e6/written,encodeNs/1e6/written,waitNs/1e6/written));
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        finally{close();}
    }
    @Override public void close(){
        if(closed)return;
        closed=true;
        if(ffmpeg!=null && ffmpeg.isAlive())ffmpeg.destroyForcibly();
        worker.shutdownNow();
        // Never release the JNI handle or GL storage while the worker is using it.
        boolean interrupted=false;
        while(!worker.isTerminated()){
            try{worker.awaitTermination(1,TimeUnit.SECONDS);}
            catch(InterruptedException e){interrupted=true;}
        }
        // ExecutorService can be terminated just before the thread wrapper
        // detaches its GLFW context. Destroy the window only after detach.
        Thread owner=contextThread;
        while(owner!=null && owner.isAlive()){
            try{owner.join();}catch(InterruptedException e){interrupted=true;}
        }
        if(interrupted)Thread.currentThread().interrupt();
        if(stream!=null)try{stream.close();}catch(IOException ignored){}
        if(encoder!=null)encoder.close();
        if(sharedContext!=0)glfwDestroyWindow(sharedContext);
        for(long fence:fences)if(fence!=0)glDeleteSync(fence);
        for(int id:ids)if(id!=0)glDeleteBuffers(id);
        if(program!=0)glDeleteProgram(program);
    }
}
