package director.clock;

import director.DirectorAccess;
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
    private final boolean live;
    private final FrameClock steps;
    private int sampled = -1;
    private long waiting;
    private volatile String failure;
    private volatile long pulse = System.nanoTime();

    public static Mode mode() { return mode; }
    public static void mode(Mode value) { mode = value; }

    public RecordingClock(Minecraft client, int fps) {
        this(client, fps, false);
    }

    public RecordingClock(Minecraft client, int fps, boolean playerView) {
        replay = ReplayEngine.playing();
        if (playerView && replay) throw new IllegalStateException("请先结束回放再录制玩家画面");
        live = playerView || !DirectorAccess.privateWorld(client);
        if (live && replay) throw new IllegalStateException("回放需要私人单人世界");
        if (!playerView && live && mode == Mode.FIXED)
            throw new IllegalStateException("固定步长只支持私人单人世界，请用 /director clock auto 切换到实时录制");
        server = !live && !replay && mode != Mode.CAMERA ? client.getSingleplayerServer() : null;
        steps = new FrameClock(fps);
    }

    public void start() {
        if (server == null) return;
        if (active != null) throw new IllegalStateException("另一个录制时钟尚未关闭");
        pulse = System.nanoTime();
        active = this;
    }
    public boolean live() { return live; }
    public String description() {
        if (live) return "live";
        if (replay) return "replay";
        return server == null ? "camera-only" : "fixed-20tps";
    }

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
        if (!live && !DirectorAccess.privateWorld(Minecraft.getInstance()))
            throw new IllegalStateException("单人世界已关闭或开放局域网");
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
        if (ReplayEngine.playing() && DirectorAccess.privateServer(server)) return false;
        RecordingClock c = active;
        if (c == null || c.server != server) return true;
        if (c.failure != null) return true;
        if (!DirectorAccess.privateServer(server) || !server.isRunning()) {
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
                || !DirectorAccess.privateWorld(client)) {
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
