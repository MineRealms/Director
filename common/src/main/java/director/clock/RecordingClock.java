package director.clock;

import director.replay.ReplayEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import java.util.concurrent.locks.LockSupport;

public final class RecordingClock implements AutoCloseable {
    public enum Mode { AUTO, FIXED, CAMERA }
    private static Mode mode = Mode.AUTO;
    private static volatile RecordingClock active;
    private final MinecraftServer server;
    private final boolean replay;
    private final FrameClock steps;
    private int sampled = -1;
    private long waiting;
    private volatile String failure;
    private volatile long pulse = System.nanoTime();

    public static Mode mode() { return mode; }
    public static void mode(Mode value) { mode = value; }

    private static boolean privateWorld(MinecraftServer server) {
        return server != null && !server.isPublished() && server.getPlayerCount() == 1;
    }

    public RecordingClock(Minecraft client, int fps) {
        replay = ReplayEngine.playing();
        var host = client.getSingleplayerServer();
        boolean local = !replay && privateWorld(host) && client.getConnection() != null
                && client.getConnection().getConnection().isMemoryConnection();
        if (!local && !replay && mode == Mode.FIXED)
            throw new IllegalStateException("固定步长只支持未开放局域网的单人世界");
        server = local && mode != Mode.CAMERA ? host : null;
        steps = new FrameClock(fps);
    }

    public void start() {
        if (server == null) return;
        if (active != null) throw new IllegalStateException("另一个录制时钟尚未关闭");
        pulse = System.nanoTime();
        active = this;
    }
    public String description() { return replay ? "replay" : server == null ? "camera-only" : "fixed-20tps"; }

    public String summary(int frames, int fps) {
        if (server == null) return "";
        int expected = 1 + Math.toIntExact((frames-1L)*20/fps);
        if (failure != null) throw new IllegalStateException(failure);
        if (steps.frame() != frames || steps.consumed() != expected || steps.completed() != expected)
            throw new IllegalStateException("录制时钟未对齐");
        return "serverTicks=" + steps.completed() + "\nclientTicks=" + steps.consumed() + "\n";
    }

    public boolean prepare(int frame, int fps, boolean visible) {
        if (failure != null) throw new IllegalStateException(failure);
        if (replay != ReplayEngine.playing()) throw new IllegalStateException("回放场景已改变");
        if (!visible) return false;
        if (replay) ReplayEngine.sample(frame / (double)fps);
        return server == null || sampled == frame;
    }
    public void submitted(boolean more) {
        if (server != null) {
            steps.submitted();
            // Allow server work to overlap with encoder and buffer swaps.
            if (more) steps.request();
        }
    }

    @Override public void close() {
        if (active == this) active = null;
        if (replay) ReplayEngine.resumeClock();
    }

    public static boolean permit(MinecraftServer server) {
        if (ReplayEngine.playing() && privateWorld(server)) return false;
        RecordingClock c = active;
        if (c == null || c.server != server) return true;
        if (c.failure != null) return true;
        if (server.isPublished() || server.getPlayerCount() != 1 || !server.isRunning()) {
            c.failure = "单人世界已关闭或开放局域网";
            return true;
        }
        if (System.nanoTime() - c.pulse > 30_000_000_000L) {
            c.failure = "渲染线程超时，已恢复服务器";
            return true;
        }
        return c.steps.beginTick();
    }

    public static void completed(MinecraftServer server) {
        RecordingClock c = active;
        if (c != null && c.server == server) c.steps.endTick();
    }

    public record Advance(int ticks, float partial, float delta) {}

    /** Called at the end of the vanilla timer update, preserving lastMs and UI time.
     * Never wait on a server future here. A busy server may itself need client work. */
    public static Advance advance() {
        RecordingClock c = active;
        if (c == null || c.failure != null) return null;
        c.pulse = System.nanoTime();
        Minecraft client = Minecraft.getInstance();
        if (client.getSingleplayerServer() != c.server || client.level == null || client.player == null
                || client.getConnection() == null || c.server.isPublished()) {
            c.failure = "拍摄世界已改变";
            return null;
        }
        FrameClock f = c.steps;
        if (client.screen != null || client.getOverlay() != null || client.isPaused() || director.Studio.capturePaused()) {
            c.waiting = 0;
            return new Advance(0, f.partial(), 0);
        }
        f.request();
        if (!f.ready() && !f.available()) {
            if (c.waiting == 0) c.waiting = c.pulse;
            if (c.pulse - c.waiting > 15_000_000_000L) {
                c.failure = "集成服务器未响应，已停止录制";
                return null;
            }
            // A short park avoids redundant heavy renders at near-realtime cadence.
            // Yield back to the event loop for scheduled work, resource reloads and input.
            long end = c.pulse + 8_000_000L;
            while (!f.available() && System.nanoTime() < end && !Thread.currentThread().isInterrupted())
                LockSupport.parkNanos(250_000);
            if (!f.available()) return new Advance(0, f.partial(), 0);
        }
        c.waiting = 0;
        int ticks = f.consume();
        if (f.ready()) c.sampled = f.frame();
        return new Advance(ticks, f.partial(), f.ready() ? f.delta() : 0);
    }
}
