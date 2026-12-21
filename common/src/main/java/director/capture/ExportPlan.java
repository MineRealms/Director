package director.capture;

import java.util.Locale;

/** Output limits shared by source shots and compiled edits, independent of the renderer. */
public final class ExportPlan {
    public static final long RESERVE = 512L << 20;
    private static final int MAX_SECONDS = 30 * 60;
    private static final double TIME_EPSILON = 1e-9; // Same tolerance as decimal edit points.

    private ExportPlan() {}

    /** Samples cover [0, seconds). Keep the previous 3600-frame allowance even at 1 fps. */
    public static int frameCount(double seconds, int fps) {
        if (fps < 1 || fps > 60) throw new IllegalArgumentException("输出帧率为 1 到 60");
        if (!Double.isFinite(seconds) || seconds <= 0) throw new IllegalArgumentException("镜头时长无效");
        int limit = Math.max(3600, MAX_SECONDS * fps);
        // A computed end such as 0.1 + 0.2 must not add another frame at t=0.3.
        double frames = seconds * fps;
        double nearest = Math.rint(frames);
        if (Math.abs(frames - nearest) <= TIME_EPSILON * fps) frames = nearest;
        if (frames > limit)
            throw new IllegalArgumentException(fps + " fps 单次最多输出 " + limit / fps / 60 + " 分钟（" + limit + " 帧）");
        return Math.max(1, (int)Math.ceil(frames));
    }

    /** Estimate PNG storage from raw RGBA. Streaming video has no fixed per-frame file size. */
    public static long requiredBytes(boolean png, int width, int height, int frames) {
        return RESERVE + (png ? 4L * width * height * frames : 0L);
    }

    public static String pngName(int frame) {
        return String.format(Locale.ROOT, "%06d.png", frame);
    }
}
