package director.clock;

import java.util.Arrays;

public final class LiveClockTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void main(String[] args) {
        var playerView = new LiveClock();
        for (int i = 0; i < 300; i++) {
            check(playerView.prepare(i * 3_000_000L, true));
            playerView.submitted();
        }
        try { playerView.submitted(); throw new AssertionError("Two submissions from one render"); }
        catch (IllegalStateException expected) { }
        check(playerView.timestamps(900_000_000L).length == 301);
        check(!playerView.prepare(1_801_000_000_000L, true) && playerView.ended());
        check(playerView.timestamps(1_801_000_000_000L)[300] == 1_800_000_000L);
        var live = new LiveClock(1, 30, 30);
        check(!live.prepare(-1_000_000_000L, false));
        check(live.prepare(0, true));
        // First render was obscured before readback; the first real image is still PTS zero.
        check(live.prepare(10_000_000, true));
        live.submitted();
        check(!live.prepare(30_000_000, true) && Math.abs(live.seconds() - .02) < 1e-9);
        check(live.prepare(510_000_000, true));
        live.submitted();
        check(!live.prepare(510_000_000, true));
        check(!live.prepare(511_000_000, true)); // no catch-up burst
        check(!live.prepare(530_000_000, false));
        check(!live.prepare(4_000_000_000L, false));
        check(!live.prepare(5_000_000_000L, true));
        check(live.prepare(5_100_000_000L, true));
        live.submitted();
        check(Arrays.equals(live.timestamps(5_150_000_000L), new long[]{0, 500000, 620000, 670000}));
        check(!live.prepare(6_000_000_000L, true) && live.ended());
        check(Arrays.equals(live.timestamps(6_000_000_000L), new long[]{0, 500000, 620000, 1000000}));

        var one = new LiveClock(10, 1, 10);
        check(one.prepare(0, true));
        one.submitted();
        check(!one.prepare(300_000_000, false));
        check(Arrays.equals(one.timestamps(60_000_000_000L), new long[]{0, 300000}));
        for (int fps = 1; fps <= 60; fps++) {
            var sample = new LiveClock(2, fps, 2 * fps);
            for (int millis = 0; millis <= 2000; millis++)
                if (sample.prepare(millis * 1_000_000L, true)) sample.submitted();
            long[] times = sample.timestamps(2_000_000_000L);
            check(times[0] == 0 && times[times.length - 1] == 2_000_000 && times.length <= 2 * fps + 1);
            for (int i = 1; i < times.length - 1; i++)
                check((times[i] - times[i-1]) * fps >= 1_000_000);
        }
        System.out.println("LiveClock: stalls, pause, early stop, real-time playback and 1-60 fps limits passed");
    }
}
