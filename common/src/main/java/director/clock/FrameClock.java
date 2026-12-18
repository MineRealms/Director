package director.clock;

/**
 * One writer (the client) requests logical ticks; the integrated server consumes
 * them one by one. There is never more than one outstanding tick. No wall-time
 * accumulation, and the server thread never waits for the renderer.
 */
public final class FrameClock {
    private final int fps;
    private int frame;
    private int consumed;
    private volatile int requested;
    private volatile int completed;
    private boolean running;

    public FrameClock(int fps) {
        if (fps < 1 || fps > 60) throw new IllegalArgumentException("fps");
        this.fps = fps;
    }

    // Interpolate previous -> current, hence one priming tick at t=0.
    private int target() { return 1 + Math.toIntExact((long)frame * 20 / fps); }
    public float partial() { return ((long)frame * 20 % fps) / (float)fps; }
    public float delta() { return 20f / fps; }
    public int frame() { return frame; }
    public int consumed() { return consumed; }
    public int completed() { return completed; }
    public boolean ready() { return consumed == target(); }
    public void submitted() {
        if (!ready()) throw new IllegalStateException("未同步游戏时间");
        frame++;
    }

    /** Called only when the capture is visible and unpaused. */
    public void request() {
        if (consumed < target() && requested == consumed) requested++;
    }
    public boolean available() { return completed > consumed; }
    public int consume() {
        if (!available()) return 0;
        consumed++;
        return 1;
    }

    /** Server thread only. */
    public boolean beginTick() {
        if (completed >= requested || running) return false;
        running = true;
        return true;
    }
    public void endTick() {
        // A capture may have started in the middle of a server tick.
        if (running) {
            running = false;
            completed++;
        }
    }
}
