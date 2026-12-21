package director.capture;

import java.io.*;

/** Render-thread only. The returned bytes contain H.264/HEVC, never RGBA frames. */
final class NativeEncoder implements AutoCloseable {
    private long handle;
    NativeEncoder(int[] ids,int w,int h,int pitch,int fps,boolean hdr)throws IOException{
        NativeLibraries.load("director_nv");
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
