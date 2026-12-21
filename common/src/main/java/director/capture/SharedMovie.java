package director.capture;

import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;

/** All GL and native entry points run on the owning render thread, including cancellation. */
final class SharedMovie implements DirectMovie {
    private final Path path;
    private final int width, height, scale;
    private final boolean metal;
    private final String codec;
    private long handle, start;
    private SharedSurface surface;
    private AnnexBMuxer mux;
    private int destination, frames;

    SharedMovie(Path path, int width, int height, int fps, int scale, Backend backend, boolean live) throws IOException {
        this.path=path;
        this.width=width;
        this.height=height;
        this.scale=scale;
        int w=width/scale, h=height/scale;
        if(w<2 || h<2 || w>4096 || h>2160 || (w|h)%2!=0 || w*scale!=width || h*scale!=height)
            throw new IOException("显存直编要求偶数宽高，上限 4096 × 2160");
        codec=switch(backend) {
            case METAL -> "metal-videotoolbox-h264";
            case D3D11 -> "d3d11-amf-h264";
            case VULKAN -> "vulkan-amf-h264";
            default -> throw new IllegalArgumentException("Invalid shared surface backend");
        };
        metal=backend==Backend.METAL;
        NativeLibraries.load(metal?"director_metal":"director_amf");
        try {
            handle=metal?MetalBridge.open(w,h,fps):AmfBridge.open(w,h,fps);
            if(handle==0) throw new IOException("Cannot initialize "+codec);
            surface=new SharedSurface(width,height,scale,metal);
            destination=begin();
            surface.transfer(0,destination);
            mux=new AnnexBMuxer(path,fps,live);
            start=System.nanoTime();
        } catch(IOException | RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private int begin() throws IOException {
        return metal?MetalBridge.begin(handle):AmfBridge.begin(handle);
    }

    @Override public String codec() { return codec; }

    @Override public void capture(int texture) throws IOException {
        if(handle==0) throw new IOException("Encoder closed");
        if(destination==0) destination=begin();
        surface.transfer(texture,destination);
        destination=0;
        mux.accept(metal?MetalBridge.submit(handle,frames):AmfBridge.submit(handle,frames));
        frames++;
    }

    @Override public void finish() throws IOException {
        if(handle==0 || frames==0) throw new IOException("No frames to finish");
        try {
            mux.accept(metal?MetalBridge.finish(handle):AmfBridge.finish(handle));
            long bytes=mux.finish(frames);
            Files.writeString(path.resolveSibling(path.getFileName()+".stats"),String.format(Locale.ROOT,
                    "encoder=%s%nframes=%d%ninput=%dx%d%noutput=%dx%d%nseconds=%.3f%nrawReadbackBytes=0%ncompressedBytes=%d%n",
                    codec,frames,width,height,width/scale,height/scale,(System.nanoTime()-start)*1e-9,bytes));
        } finally { close(); }
    }

    @Override public void close() {
        try {
            if(mux!=null) { mux.close(); mux=null; }
            if(surface!=null) { surface.close(); surface=null; }
        } finally {
            long previous=handle;
            handle=0;
            if(previous!=0) {
                if(metal) MetalBridge.destroy(previous);
                else AmfBridge.destroy(previous);
            }
        }
    }
}
