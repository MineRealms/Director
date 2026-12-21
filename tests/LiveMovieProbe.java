package director.capture;

import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;
import java.util.List;

/** Optional FFmpeg / ffprobe integration. Supply a fresh output directory and optionally encode.ps1. */
public final class LiveMovieProbe {
    private static String run(String... command) throws Exception {
        var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String out = new String(process.getInputStream().readAllBytes());
        if (process.waitFor() != 0) throw new AssertionError(Arrays.toString(command));
        return out;
    }

    private static void check(Path video, long[] times) throws Exception {
        var packets = run("ffprobe","-v","error","-show_entries","packet=pts,duration",
                "-of","csv=p=0",video.toString()).lines().toList();
        if (packets.size() != times.length - 1) throw new AssertionError(packets);
        for (int i = 0; i < packets.size(); i++)
            if (!packets.get(i).equals(times[i] + "," + (times[i+1] - times[i])))
                throw new AssertionError(video + ": " + packets);
        run("ffmpeg","-v","error","-xerror","-i",video.toString(),"-fps_mode","passthrough","-f","null","-");
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createDirectories(Path.of(args[0]));
        for (long[] times : List.of(new long[]{0,171717}, new long[]{0,35000,108777,334444,500001},
                new long[]{0,8333,16666,25000,33333,41667})) {
            int count = times.length - 1;
            Path file = root.resolve("cpu-" + count + ".mp4");
            try (var pipe = new VideoPipe(file,128,72,30,"cpu","","",true)) {
                for (int i = 0; i < count; i++) {
                    byte[] data = pipe.acquire();
                    Arrays.fill(data, (byte)(i * 43));
                    pipe.submit(data);
                }
                pipe.finish(count);
            }
            try {
                LiveMp4.retime(file, new long[]{0,50000,250000});
                throw new AssertionError("Accepted wrong sample count");
            } catch (IOException expected) { }
            LiveMp4.retime(file, times);
            check(file, times);

            Path stream = root.resolve("stream-" + count + ".h264");
            run("ffmpeg","-v","error","-n","-i",file.toString(),"-c:v","copy","-f","h264",stream.toString());
            Path direct = root.resolve("direct-" + count + ".mp4");
            try (var mux = new AnnexBMuxer(direct, 30, true)) {
                mux.accept(Files.readAllBytes(stream));
                mux.finish(count);
            }
            LiveMp4.retime(direct, times);
            check(direct, times);

            if (args.length > 1) {
                var folder = Files.createDirectory(root.resolve("png-" + count));
                run("ffmpeg","-v","error","-n","-i",file.toString(),"-fps_mode","passthrough",
                        "-start_number","0",folder.resolve("%06d.png").toString());
                Files.writeString(folder.resolve("sequence.txt"),"clock=live\nuncapped=true\nfps=60\nframes=" + count
                        + "\ndurationUs=" + times[count] + "\n");
                Files.write(folder.resolve("timestamps-us.txt"), Arrays.stream(times).mapToObj(Long::toString).toList());
                Files.createFile(folder.resolve("complete"));
                run(System.getProperty("os.name").startsWith("Windows") ? "powershell" : "pwsh",
                        "-NoProfile","-ExecutionPolicy","Bypass","-File",args[1],"-Sequence",folder.toString());
                check(Path.of(folder + ".mp4"), times);
            }
        }
        System.out.println("VFR: one frame, irregular intervals and 120 fps including last packet verified");
    }
}
