package director.capture;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.Locale;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryUtil;

/** Render-thread only. The caller owns the simulation clock. Frames are read bottom-up. */
public final class MovieRecorder implements AutoCloseable {
    private final VideoPipe pipe;
    private final DirectMovie gpu;
    private final NativeResolve resolve;
    private final Path file;
    private final int size, width, height;
    private final int[] ring;
    private int issued, consumed;
    private long readNs, copyNs, start;
    private ByteBuffer sync;
    private boolean closed;

    public MovieRecorder(Path file, int width, int height, int fps, String mode) throws IOException {
        this(file,width,height,fps,mode,false);
    }

    public MovieRecorder(Path file, int width, int height, int fps, String mode, boolean live) throws IOException {
        if(width<2 || height<2 || width>8192 || height>8192 || (long)width*height>8192L*4320 || fps<1 || fps>120)
            throw new IllegalArgumentException("Invalid resolution or fps");
        this.file=file;
        this.width=width;
        this.height=height;
        size=width*height*4;
        boolean automatic=mode.equals("auto");
        boolean explicit=mode.equals("gpu")||mode.equals("hdr")||mode.equals("metal")||mode.equals("amf_gpu");
        DirectMovie selected=null;
        if(explicit || (automatic && !Boolean.getBoolean("director.syncRead") && !Boolean.getBoolean("director.disableInterop"))){
            try{selected=DirectMovie.open(file,width,height,fps,mode,live);}
            catch(IOException|LinkageError ex){
                if(explicit)throw new IOException("GPU interop: "+ex.getMessage(),ex);
                Files.writeString(file.resolveSibling(file.getFileName()+".fallback.txt"),ex.toString());
            }
        }
        gpu=selected;
        if(gpu!=null){ring=new int[0];pipe=null;resolve=null;return;}
        if(GpuMovie.aperture>0 || GpuMovie.shutter>0)
            throw new IOException("景深和运动模糊需要 NVIDIA 显存直编，使用 /director optics reset 可恢复默认");
        int scale=GpuMovie.supersample;
        if((long)width*height>4096L*2160*scale*scale)throw new IOException("回读模式输出上限为 4096 × 2160");
        resolve=scale==2?new NativeResolve(width,height):null;
        pipe=new VideoPipe(file,width/scale,height/scale,fps,mode,
                GL11.glGetString(GL11.GL_VENDOR),GL11.glGetString(GL11.GL_RENDERER),live);
        ring=new int[Boolean.getBoolean("director.syncRead") ? 0 : size>16*1024*1024 ? 2 : 3];
        int old=GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            for(int i=0;i<ring.length;i++){
                ring[i]=GL15.glGenBuffers();
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,ring[i]);
                GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER,size,GL15.GL_STREAM_READ);
                if(GL15.glGetBufferParameteri(GL21.GL_PIXEL_PACK_BUFFER,GL15.GL_BUFFER_SIZE)!=size)
                    throw new IOException("像素缓冲区分配失败");
            }
            if(ring.length==0) sync=MemoryUtil.memAlloc(size);
        } catch(IOException | RuntimeException | Error ex) {
            close(); throw ex;
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,old);
        }
        start=System.nanoTime();
    }

    public String encoder(){return gpu!=null?gpu.codec():pipe.encoder;}

    public void capture(int texture, int w, int h) throws IOException {
        if(closed || w!=width || h!=height || texture<=0) throw new IOException("输出已关闭或画面尺寸已变更");
        if(gpu!=null){gpu.capture(texture);return;}
        int old=GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int oldTex=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int alignment=GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        int stride=GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH);
        int x=GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS);
        int y=GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS);
        try {
            if(ring.length!=0 && issued-consumed==ring.length) drain();
            long t=System.nanoTime();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            if(issued==0 && (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_WIDTH)!=width ||
                    GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,0,GL11.GL_TEXTURE_HEIGHT)!=height))
                throw new IOException("颜色附件的尺寸不匹配");
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH,0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS,0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS,0);
            if(ring.length==0){
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,0);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,sync);
                byte[] bytes=pipe.acquire();
                copy(sync,bytes);
                pipe.submit(bytes);
                consumed++;
            } else {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,ring[issued%ring.length]);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,0L);
            }
            readNs+=System.nanoTime()-t;
            issued++;
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,old);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,oldTex);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,alignment);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH,stride);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS,x);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS,y);
        }
    }

    private void copy(ByteBuffer source, byte[] output) throws IOException {
        if(resolve==null) source.get(0,output);
        else resolve.copy(source,output);
    }

    private void drain() throws IOException {
        byte[] bytes=pipe.acquire();
        long t=System.nanoTime();
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,ring[consumed%ring.length]);
        ByteBuffer map=GL15.glMapBuffer(GL21.GL_PIXEL_PACK_BUFFER,GL15.GL_READ_ONLY,size,null);
        if(map==null) throw new IOException("像素缓冲区映射失败");
        boolean valid;
        try { copy(map,bytes); }
        finally { valid=GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER); }
        if(!valid) throw new IOException("读取画面时缓冲区失效");
        copyNs+=System.nanoTime()-t;
        pipe.submit(bytes);
        consumed++;
    }

    public void finish() throws IOException {
        if(closed) throw new IOException("Movie already closed");
        if(gpu!=null){try{gpu.finish();}finally{close();}return;}
        int old=GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            while(consumed<issued) drain();
            pipe.finish(issued);
            double scale=1e-6 / Math.max(1,issued);
            String stats=String.format(Locale.ROOT,"encoder=%s%nframes=%d%npbos=%d%nseconds=%.3f%nreadMs=%.3f%nmapCopyMs=%.3f%nwriterMs=%.3f%nqueueWaitMs=%.3f%n",
                    encoder(),issued,ring.length,(System.nanoTime()-start)/1e9,readNs*scale,copyNs*scale,pipe.ioNs*scale,pipe.waitNs*scale);
            stats+="input="+width+"x"+height+"\nssaa="+(resolve==null?"off":"native-4x")
                    +"\nrawReadbackBytes="+(long)size*issued+"\n";
            Files.writeString(file.resolveSibling(file.getFileName()+".stats"),stats);
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,old);
            close();
        }
    }

    @Override public void close(){
        if(closed) return;
        closed=true;
        if(gpu!=null){gpu.close();return;}
        pipe.close();
        for(int id:ring) if(id!=0) GL15.glDeleteBuffers(id);
        if(sync!=null) MemoryUtil.memFree(sync);
    }
}
