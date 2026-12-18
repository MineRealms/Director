package director.capture;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** One ordered pipe per shot. No game state, framebuffer or GL calls on the writer. */
final class VideoPipe implements AutoCloseable {
    private static final byte[] END = {};
    private final ArrayBlockingQueue<byte[]> spare, pending;
    private final AtomicReference<Throwable> error = new AtomicReference<>();
    private final Process process;
    private final Thread writer;
    private final Path file, temp, log;
    final String encoder;
    long written, ioNs, waitNs;

    VideoPipe(Path output, int width, int height, int fps, String mode) throws IOException {
        file = output.toAbsolutePath();
        Files.createDirectories(file.getParent());
        if (Files.exists(file)) throw new FileAlreadyExistsException(file.toString());
        String name = file.getFileName().toString();
        temp = file.resolveSibling("partial-" + name);
        log = file.resolveSibling(name + ".log");
        int size = Math.multiplyExact(4,Math.multiplyExact(width,height));
        int capacity = Math.max(2, Math.min(5, (48 << 20)/size));
        spare = new ArrayBlockingQueue<>(capacity);
        pending = new ArrayBlockingQueue<>(capacity+1);
        for (int i=0;i<capacity;i++) spare.add(new byte[size]);
        String exe = System.getProperty("director.ffmpeg","ffmpeg");
        String dims = width + "x" + height;
        boolean preview = mode.equals("preview");
        encoder = choose(exe, mode, dims, fps);
        var cmd = begin(exe);
        Collections.addAll(cmd, "-n","-f","rawvideo","-pixel_format","rgba","-video_size",dims,
                "-framerate",Integer.toString(fps),"-i","pipe:0","-an","-vf",
                "vflip,scale=" + (preview ? "min(1280\\,iw):-2:" : "") +
                "in_range=full:out_range=limited:out_color_matrix=bt709,pad=ceil(iw/2)*2:ceil(ih/2)*2,format=nv12",
                "-colorspace","bt709","-color_primaries","bt709","-color_trc","bt709","-g",Integer.toString(fps*2));
        cmd.addAll(settings(encoder,preview));
        // Fragmented MP4 avoids a second full copy for faststart.
        Collections.addAll(cmd, "-movflags","+frag_keyframe+empty_moov+default_base_moof",temp.toString());
        process = new ProcessBuilder(cmd).redirectError(log.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        writer = new Thread(this::writeLoop, "Director encoder");
        writer.setDaemon(true);
        writer.start();
    }

    private static List<String> begin(String exe) {
        return new ArrayList<>(List.of(exe,"-hide_banner","-nostdin","-loglevel","error"));
    }

    private static List<String> settings(String encoder, boolean preview) {
        return switch (encoder) {
            case "nvenc" -> List.of("-c:v","h264_nvenc","-preset",preview?"p2":"p5","-rc","vbr","-cq",preview?"23":"16","-b:v","0");
            case "qsv" -> List.of("-c:v","h264_qsv","-global_quality",preview?"24":"17");
            case "amf" -> List.of("-c:v","h264_amf","-quality",preview?"speed":"quality","-b:v",preview?"8M":"35M");
            case "videotoolbox" -> List.of("-c:v","h264_videotoolbox","-b:v",preview?"8M":"35M");
            case "cpu" -> List.of("-c:v","libx264","-preset",preview?"ultrafast":"veryfast","-crf",preview?"22":"15","-threads","4");
            default -> throw new IllegalArgumentException("Unknown video encoder " + encoder);
        };
    }

    private String choose(String exe,String mode,String dims,int fps) throws IOException {
        boolean auto = mode.equals("auto") || mode.equals("preview");
        String os=System.getProperty("os.name","").toLowerCase(Locale.ROOT);
        List<String> candidates = !auto ? List.of(mode)
                : os.contains("mac") ? List.of("videotoolbox","cpu")
                : os.contains("win") ? List.of("nvenc","qsv","amf","cpu") : List.of("nvenc","qsv","cpu");
        for (String codec:candidates) {
            var test=begin(exe);
            Collections.addAll(test,"-f","lavfi","-i","color=s="+dims+":r="+fps,"-frames:v","2","-pix_fmt","nv12");
            test.addAll(settings(codec,mode.equals("preview")));
            Collections.addAll(test,"-f","null","-");
            Process probe = new ProcessBuilder(test).redirectError(log.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (probe.waitFor(5,TimeUnit.SECONDS) && probe.exitValue()==0) return codec;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new IOException(interrupted);
            } finally {
                if (probe.isAlive()) probe.destroyForcibly();
            }
        }
        throw new IOException("编码器不可用，详见 " + log);
    }

    private void writeLoop() {
        try (OutputStream stream = process.getOutputStream()) {
            while (true) {
                byte[] bytes=pending.take();
                if (bytes==END) break;
                long start=System.nanoTime();
                stream.write(bytes);
                ioNs+=System.nanoTime()-start;
                written++;
                spare.add(bytes);
            }
        } catch (Throwable ex) {
            error.set(ex);
            process.destroyForcibly();
        }
    }

    byte[] acquire() throws IOException {
        long start=System.nanoTime();
        try {
            do {
                if(error.get()!=null || !process.isAlive()) throw new IOException("FFmpeg 已退出，详见 " + log,error.get());
                byte[] buf=spare.poll(50,TimeUnit.MILLISECONDS);
                if (buf!=null) return buf;
            } while(System.nanoTime()-start<20_000_000_000L);
            throw new IOException("编码超时，详见 " + log);
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt(); throw new IOException(e);
        } finally { waitNs+=System.nanoTime()-start; }
    }

    void submit(byte[] data) { pending.add(data); }

    void finish(int expected) throws IOException {
        pending.add(END);
        try {
            writer.join(30_000);
            if(writer.isAlive() || !process.waitFor(30,TimeUnit.SECONDS) || error.get()!=null
                    || process.exitValue()!=0 || written!=expected || !Files.isRegularFile(temp) || Files.size(temp)==0)
                throw new IOException("视频未完成，详见 " + log,error.get());
            Files.move(temp,file);
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt(); throw new IOException(e);
        } finally { close(); }
    }

    @Override public void close() {
        writer.interrupt();
        if(process.isAlive()) process.destroyForcibly();
    }
}
