package director.capture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Optional FFmpeg integration test. Pass an empty directory; use tiny images for a full 30-minute run. */
public final class LongVideoTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectories(Path.of(args[0]));
        int fps = 60;
        int frames = ExportPlan.frameCount(1800, fps);
        Path target = root.resolve("long.mp4");
        try (VideoPipe pipe = new VideoPipe(target, 16, 16, fps, "cpu")) {
            for (int i = 0; i < frames; i++) {
                byte[] rgba = pipe.acquire();
                Arrays.fill(rgba, (byte)i);
                pipe.submit(rgba);
            }
            pipe.finish(frames);
        }
        Process probe = new ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "v:0",
                "-count_frames", "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", target.toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String actual = new String(probe.getInputStream().readAllBytes()).strip();
        if (probe.waitFor() != 0 || !actual.equals("108000")) throw new AssertionError("Decoded " + actual);
        Path cancelled = root.resolve("cancelled.mp4");
        try (VideoPipe pipe = new VideoPipe(cancelled, 16, 16, fps, "cpu")) {
            for (int i = 0; i < 3601; i++) pipe.submit(pipe.acquire());
        }
        if (Files.exists(cancelled)) throw new AssertionError("Published cancelled recording");
        System.out.println("LongVideo: 108000 frames decoded, cancellation after 3601 frames passed");
    }
}
