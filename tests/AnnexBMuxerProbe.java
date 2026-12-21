package director.capture;

import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;

/** Independent FFmpeg integration, including delayed packets, missing frames and cancellation. */
public final class AnnexBMuxerProbe {
    public static void main(String[] args) throws Exception {
        var root=Files.createDirectories(Path.of(args[0]));
        var encoder=new ProcessBuilder("ffmpeg","-v","error","-f","lavfi","-i","testsrc2=s=320x180:r=30",
                "-frames:v","30","-c:v","libx264","-bf","0","-f","h264","-")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] stream=encoder.getInputStream().readAllBytes();
        if(encoder.waitFor()!=0 || stream.length==0) throw new AssertionError("No H.264 stream");
        for(int count:new int[]{30,31,0}) {
            Path file=root.resolve("expected-"+count+".mp4");
            try(var mux=new AnnexBMuxer(file,30)) {
                mux.accept(new byte[0]);
                mux.accept(Arrays.copyOfRange(stream,0,17));
                mux.accept(Arrays.copyOfRange(stream,17,stream.length));
                if(count==30) {
                    if(mux.finish(count)!=stream.length) throw new AssertionError("Missing compressed bytes");
                } else if(count==31) {
                    try { mux.finish(count); throw new AssertionError("Published truncated output"); }
                    catch(IOException expected) {
                        if(!expected.getMessage().contains("31")) throw expected;
                    }
                }
            }
            if(Files.exists(file)!=(count==30)) throw new AssertionError(file);
        }
        System.out.println("Annex B: complete, truncated and cancelled output passed");
    }
}
