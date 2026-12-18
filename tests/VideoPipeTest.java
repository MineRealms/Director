package director.capture;

import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;

/** Small integration test with a real ffmpeg. Run with an empty output directory. */
public final class VideoPipeTest {
    public static void main(String[] args) throws Exception {
        Path root=Files.createDirectories(Path.of(args[0]));
        for(String mode:new String[]{"cpu","preview","auto"}){
            Path out=root.resolve(mode+".mp4");
            try(VideoPipe pipe=new VideoPipe(out,128,72,30,mode)){
                for(int frame=0;frame<30;frame++){
                    byte[] rgba=pipe.acquire();
                    Arrays.fill(rgba,(byte)(frame*7));
                    Arrays.fill(rgba,0,128*36*4,(byte)246);
                    pipe.submit(rgba);
                }
                pipe.finish(30);
                if(pipe.written!=30 || Files.size(out)==0) throw new AssertionError(mode);
                System.out.println(mode+" -> "+pipe.encoder+" OK");
            }
            try(VideoPipe unexpected=new VideoPipe(out,128,72,30,mode)){
                throw new AssertionError("Overwrote output");
            }catch(FileAlreadyExistsException ok){}
        }
        Path bad=root.resolve("short.mp4");
        try(VideoPipe pipe=new VideoPipe(bad,128,72,30,"cpu")){
            pipe.submit(pipe.acquire());
            try{
                pipe.finish(2);
                throw new AssertionError("Accepted a truncated sequence");
            }catch(IOException expected){
                if(Files.exists(bad))throw new AssertionError("Published partial data");
            }
        }
        System.out.println("Short write rejected");
    }
}
