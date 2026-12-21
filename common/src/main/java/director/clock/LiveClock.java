package director.clock;

import java.util.Arrays;

/** Render-thread clock. Only submitted renders consume a slot; delayed frames never accrue credit. */
public final class LiveClock {
    public static final int MAX_FRAMES = 999_999;
    public static final int MAX_SECONDS = 1800;
    private final long limitNs;
    private final int fps;
    private final long[] ptsUs;
    private int frames;
    private long previous, elapsed, last;
    private boolean running, ready;

    /** Player-view capture has no sampling cap. */
    public LiveClock() {
        fps = 0;
        limitNs = MAX_SECONDS * 1_000_000_000L;
        ptsUs = new long[MAX_FRAMES];
    }

    public LiveClock(double seconds, int fps, int capacity) {
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 3600.000000001
                || fps < 1 || fps > 60 || capacity < 1 || capacity > 108000)
            throw new IllegalArgumentException("Invalid live recording budget");
        limitNs = Math.max(1, Math.round(seconds * 1e9));
        this.fps = fps;
        ptsUs = new long[capacity];
    }

    /** Sample the camera even if this render is too early to encode. */
    public boolean prepare(long now, boolean visible) {
        if (running && frames > 0) elapsed = Math.min(limitNs, elapsed + (now - previous));
        previous = now;
        running = visible;
        ready = visible && !ended() && frames < ptsUs.length
                && (fps == 0 || frames == 0 || (elapsed - last) * fps >= 1_000_000_000L);
        return ready;
    }

    public void submitted() {
        if (!ready) throw new IllegalStateException("实时帧未对齐");
        ready = false;
        last = elapsed;
        // Distinct renders can share one timer quantum. MP4 requires positive sample deltas.
        ptsUs[frames] = frames == 0 ? 0 : Math.max(elapsed / 1000, ptsUs[frames - 1] + 1);
        frames++;
    }

    public double seconds() { return elapsed * 1e-9; }
    public boolean ended() { return elapsed >= limitNs || (fps == 0 && frames == MAX_FRAMES); }

    /** Final entry is the exclusive end, including a positive duration for a single-frame clip. */
    public long[] timestamps(long now) {
        if (frames == 0) throw new IllegalStateException("没有可保存的实时帧");
        long end = running ? Math.min(limitNs, elapsed + (now - previous)) : elapsed;
        long[] result = Arrays.copyOf(ptsUs, frames + 1);
        result[frames] = Math.max(result[frames - 1] + 1, Math.round(end / 1000.0));
        return result;
    }
}
