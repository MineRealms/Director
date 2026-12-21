package director.capture;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import static org.lwjgl.opengl.GL11C.*;

/** Direct backends accept a GL texture and only return compressed bytes to the host. */
interface DirectMovie extends AutoCloseable {
    String codec();
    void capture(int texture) throws IOException;
    void finish() throws IOException;
    @Override void close();

    enum Backend {
        NVIDIA, METAL, D3D11, VULKAN;

        static Backend select(String mode, String platform, String adapter) throws IOException {
            boolean mac=platform.startsWith("macos-");
            boolean amdWin=platform.equals("windows-x86_64");
            boolean amdLinux=platform.equals("linux-x86_64");
            String gpu=adapter.toLowerCase(Locale.ROOT);
            if(mode.equals("hdr")) return NVIDIA;
            if(mode.equals("metal")) {
                if(mac) return METAL;
                throw new IOException("Metal 直编仅支持 macOS");
            }
            if(mode.equals("amf_gpu")) {
                if(amdWin) return D3D11;
                if(amdLinux) return VULKAN;
                throw new IOException("AMF 直编仅支持 Windows / Linux x86-64");
            }
            if(mac) return METAL;
            if(gpu.contains("nvidia")) return NVIDIA;
            if(gpu.contains("amd") || gpu.contains("radeon") || gpu.contains("ati technologies")) {
                if(amdWin) return D3D11;
                if(amdLinux) return VULKAN;
            }
            throw new IOException("当前渲染设备没有匹配的显存直编接口");
        }
    }

    static DirectMovie open(Path file, int width, int height, int fps, String mode, boolean live) throws IOException {
        String platform=NativeLibraries.platform(System.getProperty("os.name",""),System.getProperty("os.arch",""));
        Backend backend=Backend.select(mode,platform,glGetString(GL_VENDOR)+" "+glGetString(GL_RENDERER));
        if(backend==Backend.NVIDIA) return new GpuMovie(file,width,height,fps,mode.equals("hdr"),live);
        if(GpuMovie.aperture>0 || GpuMovie.shutter>0)
            throw new IOException("Metal 和 AMF 直编暂不支持景深或快门，请用 /director optics reset");
        return new SharedMovie(file,width,height,fps,GpuMovie.supersample,backend,live);
    }
}
