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
        this(output,width,height,fps,mode,"","",false);
    }

    VideoPipe(Path output, int width, int height, int fps, String mode, String vendor, String renderer, boolean live) throws IOException {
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
        List<String> options = candidates(mode,System.getProperty("os.name",""),vendor+" "+renderer);
        String device = options.contains("vaapi") ? vaapiDevice() : "";
        encoder = choose(exe, options, dims, fps, preview, device, live);
        var cmd = begin(exe,encoder,device);
        Collections.addAll(cmd, "-n","-f","rawvideo","-pixel_format","rgba","-video_size",dims,
                "-framerate",Integer.toString(fps),"-i","pipe:0");
        outputOptions(cmd,encoder,preview,fps);
        if (live) Collections.addAll(cmd, "-bf", "0");
        cmd.addAll(muxOptions(live));
        cmd.add(temp.toString());
        process = new ProcessBuilder(cmd).redirectError(log.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        writer = new Thread(this::writeLoop, "Director encoder");
        writer.setDaemon(true);
        writer.start();
    }

    // LiveMp4 replaces the final moov's sample durations. Keep media before it and avoid edits.
    static List<String> muxOptions(boolean live) {
        return live ? List.of("-use_editlist","0","-movie_timescale","1000000","-video_track_timescale","1000000")
                : List.of("-movflags","+frag_keyframe+empty_moov+default_base_moof");
    }

    static List<String> candidates(String mode, String os, String adapter) {
        if (!mode.equals("auto") && !mode.equals("preview")) return List.of(mode);
        os=os.toLowerCase(Locale.ROOT);
        adapter=adapter.toLowerCase(Locale.ROOT);
        if(os.startsWith("mac") || os.startsWith("darwin")) return List.of("videotoolbox","cpu");
        boolean linux=os.startsWith("linux");
        if(!linux && !os.startsWith("windows")) return List.of("cpu");
        var order=new LinkedHashSet<String>();
        if(adapter.contains("amd") || adapter.contains("radeon") || adapter.contains("ati technologies")) {
            if(linux) order.add("vaapi");
            order.add("amf");
        } else if(adapter.contains("intel")) order.add("qsv");
        order.add("nvenc");
        order.add("qsv");
        if(linux) order.add("vaapi");
        order.add("amf");
        order.add("cpu");
        return List.copyOf(order);
    }

    private static String vaapiDevice() {
        String configured=System.getProperty("director.vaapiDevice","");
        if(!configured.isBlank()) return configured;
        // On hybrid Linux machines a Radeon need not be renderD128.
        try(var nodes=Files.list(Path.of("/dev/dri"))) {
            var devices=nodes.filter(p->p.getFileName().toString().matches("renderD[0-9]+"))
                    .filter(p->Files.isReadable(p) && Files.isWritable(p)).sorted().toList();
            for(Path node:devices) {
                var vendor=Path.of("/sys/class/drm",node.getFileName().toString(),"device/vendor");
                try { if(Files.readString(vendor).strip().equalsIgnoreCase("0x1002")) return node.toString(); }
                catch(IOException ignored) { }
            }
            if(!devices.isEmpty()) return devices.get(0).toString();
        } catch(IOException | UncheckedIOException ignored) { }
        return "/dev/dri/renderD128";
    }

    static List<String> begin(String exe, String codec, String device) {
        var command=new ArrayList<>(List.of(exe,"-hide_banner","-nostdin","-loglevel","error"));
        if(codec.equals("vaapi")) Collections.addAll(command,"-vaapi_device",device);
        return command;
    }

    static void outputOptions(List<String> cmd, String codec, boolean preview, int fps) {
        String filters="vflip,scale=" + (preview ? "min(1280\\,iw):-2:" : "") +
                "in_range=full:out_range=limited:out_color_matrix=bt709,pad=ceil(iw/2)*2:ceil(ih/2)*2,format=nv12";
        if(codec.equals("vaapi")) filters+=",hwupload";
        Collections.addAll(cmd,"-an","-vf",filters,"-colorspace","bt709","-color_primaries","bt709",
                "-color_trc","bt709","-g",Integer.toString(fps*2));
        cmd.addAll(settings(codec,preview));
    }

    private static List<String> settings(String encoder, boolean preview) {
        return switch (encoder) {
            case "nvenc" -> List.of("-c:v","h264_nvenc","-preset",preview?"p2":"p5","-rc","vbr","-cq",preview?"23":"16","-b:v","0");
            case "qsv" -> List.of("-c:v","h264_qsv","-global_quality",preview?"24":"17");
            case "amf" -> List.of("-c:v","h264_amf","-quality",preview?"speed":"quality","-b:v",preview?"8M":"35M");
            case "vaapi" -> List.of("-c:v","h264_vaapi","-b:v",preview?"8M":"35M");
            case "videotoolbox" -> List.of("-c:v","h264_videotoolbox","-allow_sw","0","-b:v",preview?"8M":"35M");
            case "cpu" -> List.of("-c:v","libx264","-preset",preview?"ultrafast":"veryfast","-crf",preview?"22":"15","-threads","4");
            default -> throw new IllegalArgumentException("Unknown video encoder " + encoder);
        };
    }

    private String choose(String exe,List<String> candidates,String dims,int fps,boolean preview,String device,boolean live) throws IOException {
        Path probes=file.resolveSibling(file.getFileName()+".probe.log");
        for (String codec:candidates) {
            var test=begin(exe,codec,device);
            Collections.addAll(test,"-f","lavfi","-i","nullsrc=s="+dims+":r="+fps+",format=rgba","-frames:v","2");
            outputOptions(test,codec,preview,fps);
            if (live) Collections.addAll(test,"-bf","0");
            Collections.addAll(test,"-f","null","-");
            Files.writeString(probes,"\n["+codec+"] "+(codec.equals("vaapi")?device:"")+"\n",
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            Process probe = new ProcessBuilder(test).redirectError(ProcessBuilder.Redirect.appendTo(probes.toFile()))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!probe.waitFor(5,TimeUnit.SECONDS)) {
                    Files.writeString(probes,"Timeout after 5s\n",StandardOpenOption.APPEND);
                } else if (probe.exitValue()==0) return codec;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new IOException(interrupted);
            } finally {
                if (probe.isAlive()) probe.destroyForcibly();
            }
        }
        throw new IOException("编码器不可用，详见 " + probes);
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
