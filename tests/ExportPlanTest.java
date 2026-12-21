package director.capture;

/** Run without Minecraft, a GPU or a large output drive. */
public final class ExportPlanTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void reject(double duration, int fps) {
        try {
            ExportPlan.frameCount(duration, fps);
            throw new AssertionError("Accepted " + duration + "s at " + fps + " fps");
        } catch (IllegalArgumentException expected) {}
    }

    public static void main(String[] args) {
        for (int fps = 1; fps <= 60; fps++) {
            int seconds = fps == 1 ? 3600 : 1800;
            check(ExportPlan.frameCount(seconds, fps) == seconds * fps);
            reject(seconds + .000001, fps);
            // End an edit at every possible grid point, allowing for floating-point roundoff.
            for (int i = 1; i <= seconds * fps; i++) {
                double end = i / (double)fps;
                check(ExportPlan.frameCount(end, fps) == i);
                check(ExportPlan.frameCount(Math.nextUp(end), fps) == i);
            }
        }
        check(ExportPlan.frameCount(.1 + .2, 30) == 9);
        check(ExportPlan.frameCount(.1 + .200001, 30) == 10);
        check(ExportPlan.frameCount(.001, 1) == 1);
        check(ExportPlan.frameCount(120.01, 30) == 3601);
        for (int fps : new int[]{-1, 0, 61, Integer.MAX_VALUE}) reject(1, fps);
        for (double duration : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY, Double.MAX_VALUE})
            reject(duration, 60);

        int frames = ExportPlan.frameCount(1800, 60);
        check(ExportPlan.pngName(0).equals("000000.png"));
        check(ExportPlan.pngName(99999).equals("099999.png"));
        check(ExportPlan.pngName(100000).equals("100000.png"));
        check(ExportPlan.pngName(frames - 1).equals("107999.png"));
        long reserve = 512L << 20;
        check(ExportPlan.requiredBytes(true, 4096, 2160, frames) == reserve + 3_822_059_520_000L);
        check(ExportPlan.requiredBytes(false, 8192, 4320, frames) == reserve);
        System.out.println("ExportPlan: duration, edit rounding, six-digit names and disk budgets passed");
    }
}
