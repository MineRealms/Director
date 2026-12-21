package director.capture;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Objects;

/** Writes screenshots owned by this instance. Take the screenshots on the render thread. */
public final class PngWriter implements AutoCloseable {
    private static final int MAX_FRAMES = 4;
    private static final long PIXEL_BUDGET = 64L << 20;

    private enum State { OPEN, FINISHING, FINISHED, CANCELLED }

    private record Frame(Path path, NativeImage image) {}

    private final Object lock = new Object();
    private final ArrayDeque<Frame> pending = new ArrayDeque<>(MAX_FRAMES);
    private final int width, height, capacity;
    // Count images being encoded as well as queued images against the same budget.
    private int outstanding;
    private State state = State.OPEN;
    private IOException failure;

    public PngWriter(int width, int height) {
        long pixels = (long) width * height;
        if (width < 1 || height < 1 || pixels > 4096L * 2160)
            throw new IllegalArgumentException("PNG 画面尺寸无效");
        this.width = width;
        this.height = height;
        capacity = (int) Math.min(MAX_FRAMES, PIXEL_BUDGET / (4 * pixels));
        int workers = Math.min(capacity, Math.max(1, Runtime.getRuntime().availableProcessors() - 1));
        try {
            for (int i = 1; i <= workers; i++) {
                Thread worker = new Thread(this::writeLoop, "Director PNG " + i);
                worker.setDaemon(true);
                worker.start();
            }
        } catch (RuntimeException | Error startFailure) {
            close();
            throw startFailure;
        }
    }

    /** The sole render-thread producer waits before allocating another screenshot. */
    public void awaitCapacity() throws IOException {
        try {
            synchronized (lock) {
                while (state == State.OPEN && outstanding == capacity) lock.wait();
                if (state == State.CANCELLED) throw failure;
                if (state != State.OPEN) throw new IOException("PNG 序列已结束");
                if (Thread.interrupted()) throw new InterruptedException();
            }
        } catch (InterruptedException interrupted) {
            throw abortOnInterrupt(interrupted);
        }
    }

    /** Takes ownership of the image, including when submission fails. */
    public void submit(Path path, NativeImage image) throws IOException {
        Objects.requireNonNull(image, "image");
        boolean queued = false;
        try {
            Objects.requireNonNull(path, "path");
            if (image.getWidth() != width || image.getHeight() != height)
                throw new IOException("PNG 画面尺寸已变更");
            synchronized (lock) {
                awaitCapacity();
                pending.addLast(new Frame(path, image));
                outstanding++;
                queued = true;
                lock.notifyAll();
            }
        } finally {
            if (!queued) image.close();
        }
    }

    public void finish() throws IOException {
        try {
            synchronized (lock) {
                if (state == State.OPEN) {
                    state = State.FINISHING;
                    lock.notifyAll();
                }
                while (state == State.FINISHING && outstanding != 0) lock.wait();
                if (state == State.CANCELLED) throw failure;
                state = State.FINISHED;
            }
        } catch (InterruptedException interrupted) {
            throw abortOnInterrupt(interrupted);
        }
    }

    private IOException abortOnInterrupt(InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        IOException cause = new IOException("PNG 序列写入中断", interrupted);
        cancel(cause);
        return cause;
    }

    private void writeLoop() {
        try {
            while (true) {
                Frame frame;
                synchronized (lock) {
                    while (state == State.OPEN && pending.isEmpty()) lock.wait();
                    frame = pending.pollFirst();
                    if (frame == null) return;
                }
                try {
                    write(frame);
                } catch (IOException | RuntimeException | Error error) {
                    cancel(new IOException("PNG 帧写入失败：" + frame.path() + "（" + error.getMessage() + "）", error));
                    return;
                } finally {
                    synchronized (lock) {
                        outstanding--;
                        lock.notifyAll();
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            abortOnInterrupt(interrupted);
        }
    }

    private void write(Frame frame) throws IOException {
        try (NativeImage image = frame.image()) {
            Path target = frame.path().toAbsolutePath();
            Path temporary = Files.createTempFile(target.getParent(), ".director-", ".png.tmp");
            try {
                image.writeToFile(temporary);
                synchronized (lock) {
                    if (state != State.CANCELLED) {
                        Files.move(temporary, target);
                        temporary = null;
                    }
                }
            } finally {
                if (temporary != null) Files.deleteIfExists(temporary);
            }
        }
    }

    @Override public void close() {
        cancel(new IOException("PNG 序列已取消"));
    }

    private void cancel(IOException cause) {
        synchronized (lock) {
            if (state == State.FINISHED || state == State.CANCELLED) return;
            state = State.CANCELLED;
            failure = cause;
            while (!pending.isEmpty()) {
                pending.removeFirst().image().close();
                outstanding--;
            }
            lock.notifyAll();
        }
    }
}
