package director.capture;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Random;

/** Real JNI on the host. Other OS/GPU combinations exercise routing, not hardware. */
public final class CapturePlatformTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        check(NativeLibraries.platform("Mac OS X","arm64").equals("macos-aarch64"));
        check(NativeLibraries.platform("Darwin","x86_64").equals("macos-x86_64"));
        check(NativeLibraries.platform("Linux","aarch64").equals("linux-aarch64"));
        check(NativeLibraries.platform("Windows 11","AMD64").equals("windows-x86_64"));
        try {
            NativeLibraries.platform("Windows 11","x86");
            throw new AssertionError("32-bit JVM matched a 64-bit library");
        } catch (IOException expected) {}
        check(VideoPipe.candidates("auto","Mac OS X","Apple M1").equals(List.of("videotoolbox","cpu")));
        check(VideoPipe.candidates("preview","Windows 11","ATI Technologies Inc.").get(0).equals("amf"));
        var linux=VideoPipe.candidates("auto","Linux","Mesa AMD Radeon");
        check(linux.get(0).equals("vaapi") && linux.contains("amf") && linux.get(linux.size()-1).equals("cpu"));
        check(VideoPipe.candidates("amf","Linux","Mesa").equals(List.of("amf")));
        var options=VideoPipe.begin("ffmpeg","vaapi","/dev/dri/renderD129");
        VideoPipe.outputOptions(options,"vaapi",false,30);
        check(options.contains("/dev/dri/renderD129") && options.contains("h264_vaapi")
                && options.get(options.indexOf("-vf")+1).endsWith("format=nv12,hwupload"));
        var apple=VideoPipe.begin("ffmpeg","videotoolbox","");
        VideoPipe.outputOptions(apple,"videotoolbox",true,60);
        check(apple.contains("h264_videotoolbox") && apple.get(apple.indexOf("-allow_sw")+1).equals("0")
                && !apple.contains("-vaapi_device"));
        check(DirectMovie.Backend.select("auto","macos-aarch64","Apple M2")==DirectMovie.Backend.METAL);
        check(DirectMovie.Backend.select("gpu","windows-x86_64","ATI Technologies Inc.")==DirectMovie.Backend.D3D11);
        check(DirectMovie.Backend.select("auto","linux-x86_64","Mesa Radeon")==DirectMovie.Backend.VULKAN);
        check(DirectMovie.Backend.select("auto","linux-aarch64","NVIDIA")==DirectMovie.Backend.NVIDIA);
        try {
            DirectMovie.Backend.select("metal","windows-x86_64","Radeon");
            throw new AssertionError("explicit metal selected a foreign ABI");
        } catch(IOException expected) {}

        // Compare the actual native output to a floating-point reference. Use
        // non-tile-aligned dimensions so stride, orientation and channel errors show up.
        int w=78, h=46;
        var resolve=new NativeResolve(w,h);
        var src=ByteBuffer.allocateDirect(w*h*4);
        byte[] raw=new byte[src.capacity()], out=new byte[w*h];
        var random=new Random(41);
        for(int pass=0; pass<2; pass++) {
            random.nextBytes(raw);
            src.put(0,raw);
            resolve.copy(src,out);
            for(int y=0;y<h/2;y++) for(int x=0;x<w/2;x++) {
                int start=(y*w/2+x)*4;
                for(int c=0;c<3;c++) {
                    double sum=0;
                    for(int i=0;i<4;i++) {
                        int p=((y*2+i/2)*w+x*2+i%2)*4+c;
                        sum+=Math.pow((raw[p]&255)/255.0,2.2);
                    }
                    double expected=Math.pow(sum*.25,1/2.2)*255;
                    check(Math.abs((out[start+c]&255)-expected)<1);
                }
                check((out[start+3]&255)==255);
            }
        }
        try {
            resolve.copy(ByteBuffer.allocateDirect(4),out);
            throw new AssertionError("short input frame was accepted");
        } catch(IOException expected) {}
        System.out.println("Capture: host JNI 4x SSAA, buffer bounds, ABI selection and encoder routing passed");
    }
}
