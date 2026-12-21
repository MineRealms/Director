package director;

import director.timeline.Shot;
import director.capture.ExportPlan;
import director.capture.MovieRecorder;
import director.capture.PngWriter;
import director.capture.CaptureSize;
import director.clock.RecordingClock;
import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** A single render-thread transaction owns the clock, framebuffer size and output. */
final class FrameSequence {
    final Path folder;
    final int count;
    private final int fps, width, height, spaceCheckInterval;
    private int frame;
    private boolean armed;
    private final MovieRecorder movie;
    private final PngWriter images;
    private final RecordingClock clock;
    private final Minecraft client;
    private boolean released;

    FrameSequence(Minecraft client, Shot shot, int fps, String mode) throws IOException {
        this.fps = fps;
        this.client = client;
        count = ExportPlan.frameCount(shot.duration(), fps);
        clock = new RecordingClock(client, fps);
        try {
            CaptureSize.begin(client, mode);
            width = client.getMainRenderTarget().width;
            height = client.getMainRenderTarget().height;
            boolean png = mode.equals("png");
            if (width <= 0 || height <= 0 || width > 8192 || height > 8192
                    || (long)width * height > (png ? 4096L * 2160 : 8192L * 4320))
                throw new IllegalArgumentException(png ? "PNG 最大像素预算 4096 × 2160" : "视频最大像素预算 8192 × 4320");
            Path root = client.gameDirectory.toPath().resolve(png?"director/frames":"director/movies");
            Files.createDirectories(root);
            long required = ExportPlan.requiredBytes(png, width, height, count);
            if (Files.getFileStore(root).getUsableSpace() < required)
                throw new IOException("可用空间不足，预计至少需要 " + ((required + 1048575) >> 20) + " MiB");
            // A second of uncompressed 4K PNG input may exceed the entire free-space reserve.
            spaceCheckInterval = png ? Math.min(fps, (int)((64L << 20) / (4L * width * height))) : fps;
            String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").format(LocalDateTime.now());
            folder = Files.createDirectory(root.resolve(shot.id() + "-" + stamp));
            Files.writeString(folder.resolve("sequence.txt"), "shot=" + shot.id() + "\nfps=" + fps + "\nframes=" + count
                    + "\nsize=" + width + "x" + height + "\nclock=" + clock.description()
                    + "\ntracking=" + EntityTracking.description() + "\n", StandardOpenOption.CREATE_NEW);
            clock.start();
            movie=png?null:new MovieRecorder(folder.resolve("video.mp4"),width,height,fps,mode);
            images=png?new PngWriter(width,height):null;
        } catch (IOException | RuntimeException | Error failure) {
            release();
            throw failure;
        }
    }
    String location(){return "director/"+folder.getParent().getFileName()+"/"+folder.getFileName()+(movie==null?"":"/video.mp4");}
    private void release(){
        if (released) return;
        released = true;
        try { clock.close(); }
        finally { CaptureSize.restore(client); }
    }
    void cancel(){
        if (released) return;
        try { if(movie!=null) movie.close(); else images.close(); }
        finally { release(); }
    }

    void prepare(Playback player, boolean visible) {
        armed = clock.prepare(frame, fps, visible && !player.paused());
        player.seek(frame / (double)fps, System.nanoTime());
    }

    boolean save(Minecraft client) throws IOException {
        if (!armed || client.screen != null || client.getOverlay() != null || client.isPaused()) return false;
        armed = false;
        if (frame % spaceCheckInterval == 0 && Files.getFileStore(folder).getUsableSpace() < ExportPlan.RESERVE)
            throw new IOException("磁盘余量过低，已保留现有帧");
        if (client.getMainRenderTarget().width != width || client.getMainRenderTarget().height != height)
            throw new IOException("分辨率变化，已停止输出");
        if(movie!=null) {
            CaptureSize.frame(client);
            movie.capture(client.getMainRenderTarget().getColorTextureId(),width,height);
        }
        else {
            images.awaitCapacity();
            images.submit(folder.resolve(ExportPlan.pngName(frame)), Screenshot.takeScreenshot(client.getMainRenderTarget()));
        }
        clock.submitted(frame + 1 < count);
        frame++;
        if (frame < count) return false;
        String ticks = clock.summary(count, fps);
        try { if(movie!=null) movie.finish(); else images.finish(); }
        finally { release(); }
        if (!ticks.isEmpty()) Files.writeString(folder.resolve("sequence.txt"), ticks, StandardOpenOption.APPEND);
        Files.createFile(folder.resolve("complete"));
        return true;
    }
}
