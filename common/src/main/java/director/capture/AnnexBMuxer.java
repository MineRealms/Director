package director.capture;

import java.io.*;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

/** Repackage H.264 without decoding it. Limit the writer to one outstanding JNI packet. */
final class AnnexBMuxer implements AutoCloseable {
    private final Path file, partial, progress, log;
    private final Process ffmpeg;
    private final ExecutorService writer=Executors.newSingleThreadExecutor(job -> {
        Thread thread=new Thread(job,"Director H.264 mux");
        thread.setDaemon(true);
        return thread;
    });
    private Future<?> pending;
    private long bytes;

    AnnexBMuxer(Path path, int fps) throws IOException {
        this(path,fps,false);
    }

    AnnexBMuxer(Path path, int fps, boolean live) throws IOException {
        file=path;
        partial=file.resolveSibling("partial-"+file.getFileName());
        progress=file.resolveSibling(file.getFileName()+".progress");
        log=file.resolveSibling(file.getFileName()+".log");
        if(Files.exists(file) || Files.exists(partial)) throw new FileAlreadyExistsException(file.toString());
        var command=new ArrayList<>(List.of(System.getProperty("director.ffmpeg","ffmpeg"),"-hide_banner","-nostdin",
                "-loglevel","error","-nostats","-progress",progress.toString(),"-n",
                "-fflags","+genpts","-r",Integer.toString(fps),"-f","h264","-i","pipe:0","-c:v","copy","-an"));
        command.addAll(VideoPipe.muxOptions(live));
        command.add(partial.toString());
        ffmpeg=new ProcessBuilder(command)
                .redirectError(log.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
    }

    void accept(byte[] packet) throws IOException {
        if(packet==null) throw new IOException("Missing native encoder result");
        if(!ffmpeg.isAlive()) throw new IOException("FFmpeg 已退出，详见 "+log);
        if(packet.length==0) return; // Hardware can buffer input until drain.
        awaitWriter();
        pending=writer.submit(()->{ffmpeg.getOutputStream().write(packet);return null;});
        bytes+=packet.length;
    }

    private void awaitWriter() throws IOException {
        if(pending==null) return;
        try {
            pending.get(20,TimeUnit.SECONDS);
            pending=null;
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch(ExecutionException | TimeoutException e) {
            throw new IOException("FFmpeg 管道写入失败，详见 "+log,e);
        }
    }

    long finish(int expected) throws IOException {
        awaitWriter();
        pending=writer.submit(()->{ffmpeg.getOutputStream().close();return null;});
        awaitWriter();
        try {
            if(!ffmpeg.waitFor(30,TimeUnit.SECONDS) || ffmpeg.exitValue()!=0
                    || expected<=0 || bytes==0 || Files.size(partial)==0)
                throw new IOException("视频未完成，详见 "+log);
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        String lastFrame="", state="";
        try(var reader=Files.newBufferedReader(progress)) {
            for(String line;(line=reader.readLine())!=null;) {
                if(line.startsWith("frame=")) lastFrame=line.substring(6).trim();
                if(line.startsWith("progress=")) state=line.substring(9).trim();
            }
        }
        if(!"end".equals(state) || !Integer.toString(expected).equals(lastFrame))
            throw new IOException("成片帧数不符：预计 "+expected+"，实际 "+lastFrame+"，详见 "+progress);
        Files.move(partial,file);
        return bytes;
    }

    @Override public void close() {
        if(ffmpeg.isAlive()) ffmpeg.destroyForcibly();
        writer.shutdownNow();
    }
}
