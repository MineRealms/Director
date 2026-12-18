package director.capture;

import java.io.*;
import java.nio.file.*;
import java.util.Locale;

/** Render-thread only. The returned bytes contain H.264/HEVC, never RGBA frames. */
final class NativeEncoder implements AutoCloseable {
    private static boolean loaded;
    private long handle;

    private static synchronized void load() throws IOException {
        if(loaded)return;
        String os=System.getProperty("os.name","").toLowerCase(Locale.ROOT);
        String arch=System.getProperty("os.arch","");
        String platform=os.startsWith("windows")?"windows":os.startsWith("linux")?"linux":"";
        if(platform.isEmpty()||!(arch.equals("amd64")||arch.equals("x86_64")))
            throw new IOException("CUDA interop requires Windows/Linux x86-64");
        String name=System.mapLibraryName("director_nv");
        String key="/director/native/"+platform+"-x86_64/"+name;
        try(InputStream stream=NativeEncoder.class.getResourceAsStream(key)){
            if(stream==null)throw new IOException("Missing "+key);
            Path dir=Files.createTempDirectory("director-nv-");
            dir.toFile().deleteOnExit();
            Path library=dir.resolve(name);
            Files.copy(stream,library);
            library.toFile().deleteOnExit();
            System.load(library.toAbsolutePath().toString());
            loaded=true;
        }catch(LinkageError e){throw new IOException("Cannot load "+key,e);}
    }
    NativeEncoder(int[] ids,int w,int h,int pitch,int fps,boolean hdr)throws IOException{
        load();
        handle=open(ids,w,h,pitch,fps,hdr);
        if(handle==0)throw new IOException("No NVENC session");
    }
    byte[] packet(int slot,int frame)throws IOException{
        if(handle==0)throw new IOException("Encoder closed");
        return encode(handle,slot,frame);
    }
    @Override public void close(){if(handle!=0){destroy(handle);handle=0;}}
    private static native long open(int[] ids,int width,int height,int stride,int fps,boolean pq)throws IOException;
    private static native byte[] encode(long handle,int slot,int index)throws IOException;
    private static native void destroy(long handle);
}
