package director.timeline;

import java.util.StringJoiner;

public final class TimelineTest {
    public static void main(String[] args) {
        orbit(args);
        curves();
        unevenTiming();
        angles();
        targetDegeneracy();
        extremeNumbers();
        invalidData();
        System.out.println("PASS: orbit, curve modes, nonuniform times, angle seams, target degeneracies and validation");
    }

    private static void orbit(String[] args) {
        if (args.length > 0) {
            checkOrbit(Shot.parse(args[0]));
        }
        StringJoiner keys = new StringJoiner(",");
        for (int i = 0; i <= 8; i++) {
            double angle = Math.PI * i / 16;
            keys.add(target(i * 1.5, Math.cos(angle) * 32, 4 + i, Math.sin(angle) * 32, 0, 2, 0, 62 - i * 2));
        }
        checkOrbit(Shot.parse(shot(keys.toString())));
    }

    private static void checkOrbit(Shot shot) {
        check(shot.id().equals("orbit") && shot.duration() == 12 && shot.keyCount() == 9, "orbit metadata");
        close(shot.keyTime(4), 6);
        close(shot.sample(-1).x(), 32);
        close(shot.sample(6).x(), 32 / Math.sqrt(2));
        close(shot.sample(6).fov(), 54);
        close(shot.sample(13).z(), 32);
        close(shot.sample(13).fov(), 46);
        for (int i = 0; i <= 720; i++) {
            Shot.Sample sample = shot.sample(i / 60.0);
            check(Math.abs(Math.hypot(sample.x(), sample.z()) - 32) < 0.3, "smooth orbit radius at frame " + i);
            assertAim(sample, 0, 2, 0);
            close(sample.roll(), 0);
        }
    }

    private static void curves() {
        String first = explicit(0, 0, 0, 0, 0, 60);
        String second = explicit(2, 8, 10, 10, 10, 40);
        String third = explicit(4, 12, 80, -10, 30, 50);
        Shot smooth = Shot.parse(shot(first + "," + second));
        close(smooth.sample(0.5).x(), 1.25);
        close(smooth.sample(0.5).fov(), 56.875);

        Shot mixed = Shot.parse(
                "{\"id\":\"mixed\",\"curve\":\"hold\",\"keys\":["
                        + withCurve(first, "linear") + "," + second + "," + third + "]}");
        close(mixed.sample(0.5).x(), 2);
        close(mixed.sample(0.5).pitch(), 2.5);
        close(mixed.sample(0.5).roll(), 2.5);
        close(mixed.sample(0.5).fov(), 55);
        check(mixed.sample(2).equals(mixed.sample(3.999)), "hold freezes all channels");
        close(mixed.sample(4).x(), 12);
        close(mixed.sample(4).yaw(), 80);
    }

    private static void unevenTiming() {
        Shot shot = Shot.parse(shot(explicit(0, 0, 0, 0, 0, 60) + ","
                + explicit(1, 3, 0, 0, 0, 64) + ","
                + explicit(4, 9, 0, 0, 0, 62) + ","
                + explicit(20, 18, 0, 0, 0, 60)));
        double epsilon = 1e-5;
        double leftSlope = (shot.sample(1).x() - shot.sample(1 - epsilon).x()) / epsilon;
        double rightSlope = (shot.sample(1 + epsilon).x() - shot.sample(1).x()) / epsilon;
        check(Math.abs(leftSlope - rightSlope) < 0.001, "uneven-time position velocity is continuous");
        double previous = 0;
        for (int i = 1; i <= 400; i++) {
            Shot.Sample sample = shot.sample(i * 0.05);
            check(sample.x() >= previous && sample.x() <= 18, "shape-preserving position");
            check(sample.fov() >= 60 && sample.fov() <= 64, "shape-preserving FOV");
            previous = sample.x();
        }
    }

    private static void angles() {
        Shot wrap = Shot.parse(shot(withCurve(explicit(0, 0, 179, 0, 170, 60), "linear")
                + "," + explicit(2, 0, -179, 90, -170, 60)));
        close(wrap.sample(0.5).yaw(), 179.5);
        close(wrap.sample(0.5).roll(), 175);
        close(Math.abs(wrap.sample(1).yaw()), 180);
        close(Math.abs(wrap.sample(1).roll()), 180);
        close(wrap.sample(1).pitch(), 45);

        Shot directions = Shot.parse(shot(
                target(0, 0, 0, 0, 0, 0, 1, 60) + ","
                        + target(1, 0, 0, 0, 1, 1, 0, 60) + ","
                        + target(2, 0, 0, 0, 0, 0, -1, 60) + ","
                        + target(3, 0, 0, 0, -1, 0, 0, 60)));
        close(directions.sample(0).yaw(), 0);
        close(directions.sample(1).yaw(), -90);
        close(directions.sample(1).pitch(), -45);
        close(Math.abs(directions.sample(2).yaw()), 180);
        close(directions.sample(3).yaw(), 90);
    }

    private static void targetDegeneracy() {
        Shot crossing = Shot.parse(shot(withCurve(target(0, 0, 0, -2, 0, 0, 0, 60), "linear")
                + "," + target(2, 0, 0, 2, 0, 0, 0, 60)));
        assertAim(crossing.sample(0.99), 0, 0, 0);
        assertAim(crossing.sample(1.01), 0, 0, 0);
        Shot.Sample center = crossing.sample(1);
        check(finite(center), "finite center of target crossing");
        crossing.sample(1.8);
        check(center.equals(crossing.sample(1)), "random access is deterministic");
        check(Math.abs(crossing.sample(1 - 1e-7).yaw() - crossing.sample(1 + 1e-7).yaw()) < 0.001,
                "orientation is continuous where the camera crosses its target");

        Shot pole = Shot.parse(shot(target(0, 0, 0, 0, 0, 5, 1, 60) + ","
                + target(1, 0, 0, 0, 0, 5, 0, 60) + ","
                + target(2, 0, 0, 0, 0, 5, -1, 60)));
        close(pole.sample(1).pitch(), -90);
        double[] before = cameraUp(pole.sample(1 - 1e-5));
        double[] after = cameraUp(pole.sample(1 + 1e-5));
        check(before[0] * after[0] + before[1] * after[1] + before[2] * after[2] > 0.999999,
                "camera up is continuous over a vertical target");
    }

    private static void extremeNumbers() {
        Shot shot = Shot.parse(shot(explicit(0, -1e306, 1e306, 0, 0, 1) + ","
                + explicit(1e-300, 0, 0, 0, 0, 179) + ","
                + explicit(1e308, 1e306, -1e306, 0, 0, 1)));
        for (double time : new double[]{0, 5e-301, 1e-300, 1, 5e307, 1e308}) {
            Shot.Sample sample = shot.sample(time);
            check(finite(sample), "finite sample at extreme time " + time);
            check(sample.fov() >= 1 && sample.fov() <= 179, "safe FOV at extreme time " + time);
        }
        try {
            shot.sample(Double.NaN);
            throw new AssertionError("accepted NaN sample time");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("finite"), "invalid sample time diagnostic");
        }
    }

    private static void invalidData() {
        String base = shot(target(0, 0, 0, 0, 0, 0, 2, 60) + "," + target(1, 0, 0, 1, 0, 0, 2, 60));
        reject(null, "characters");
        reject("[]", "expected an object");
        reject(base + " {}", "JSON");
        reject(base.replace("\"orbit\"", "\"Orbit!\""), "$.id");
        reject(base.replace("\"keys\"", "\"id\":\"duplicate\",\"keys\""), "duplicate field");
        reject(shot(""), "$.keys");
        reject(shot(explicit(0, 0, 0, 0, 0, 60)), "two keyframes");
        reject(shot(explicit(0.5, 0, 0, 0, 0, 60) + "," + explicit(2, 5, 0, 0, 0, 60)), "start at 0");
        reject(shot(explicit(0, 0, 0, 0, 0, 60) + "," + explicit(0, 5, 0, 0, 0, 60)), "strictly increasing");
        reject(base.replace("\"fov\":60.0", "\"fov\":180"), ".fov");
        reject(base.replace("\"fov\":60.0", "\"fov\":\"60\""), "finite number");
        reject(base.replace("\"fov\":60.0", "\"fov\":1e999"), "finite number");
        reject(base.replace("\"position\":[0.0,0.0,0.0]", "\"position\":[0,0]"), "three coordinates");
        reject(base.replace("\"position\":[0.0,0.0,0.0]", "\"position\":[0,0,0,0]"), "three coordinates");
        reject(base.replace("\"position\":[0.0,0.0,0.0]", "\"position\":[0,-0.0,2]"), "position must differ");
        reject(base.replace("\"keys\"", "\"curve\":\"bezier\",\"keys\""), "$.curve");
        reject(base.replace("\"target\"", "\"targte\""), "unknown keyframe field");
        reject(shot(explicit(0, 0, 0, 91, 0, 60) + "," + explicit(1, 0, 0, 0, 0, 60)), ".pitch");
        reject(shot(explicit(0, 0, 0, 0, 0, 60) + "," + target(1, 0, 0, 0, 0, 0, 2, 60)), "every keyframe");
        reject(base.replace("\"orbit\"", "'orbit'"), "JSON");
    }

    private static double[] cameraUp(Shot.Sample sample) {
        double yaw = Math.toRadians(sample.yaw());
        double pitch = Math.toRadians(sample.pitch());
        double roll = Math.toRadians(sample.roll());
        return new double[]{
                -Math.sin(yaw) * Math.sin(pitch) * Math.cos(roll) - Math.cos(yaw) * Math.sin(roll),
                Math.cos(pitch) * Math.cos(roll),
                Math.cos(yaw) * Math.sin(pitch) * Math.cos(roll) - Math.sin(yaw) * Math.sin(roll)
        };
    }

    private static void assertAim(Shot.Sample sample, double x, double y, double z) {
        double yaw = Math.toRadians(sample.yaw());
        double pitch = Math.toRadians(sample.pitch());
        double dx = x - sample.x();
        double dy = y - sample.y();
        double dz = z - sample.z();
        double length = Math.hypot(Math.hypot(dx, dz), dy);
        close(-Math.sin(yaw) * Math.cos(pitch), dx / length);
        close(-Math.sin(pitch), dy / length);
        close(Math.cos(yaw) * Math.cos(pitch), dz / length);
    }

    private static boolean finite(Shot.Sample sample) {
        return Double.isFinite(sample.x()) && Double.isFinite(sample.y()) && Double.isFinite(sample.z())
                && Double.isFinite(sample.yaw()) && Double.isFinite(sample.pitch()) && Double.isFinite(sample.roll())
                && Double.isFinite(sample.fov());
    }

    private static String shot(String keys) {
        return "{\"id\":\"orbit\",\"keys\":[" + keys + "]}";
    }

    private static String target(double time, double x, double y, double z, double tx, double ty, double tz, double fov) {
        return "{\"t\":" + time + ",\"position\":[" + x + "," + y + "," + z + "],\"target\":["
                + tx + "," + ty + "," + tz + "],\"fov\":" + fov + "}";
    }

    private static String explicit(double time, double x, double yaw, double pitch, double roll, double fov) {
        return "{\"t\":" + time + ",\"position\":[" + x + ",0,0],\"yaw\":"
                + yaw + ",\"pitch\":" + pitch + ",\"roll\":" + roll + ",\"fov\":" + fov + "}";
    }

    private static String withCurve(String key, String curve) {
        return key.substring(0, key.length() - 1) + ",\"curve\":\"" + curve + "\"}";
    }

    private static void reject(String json, String description) {
        try {
            Shot.parse(json);
            throw new AssertionError("accepted bad data " + json);
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(description), "expected " + description + ", got " + expected.getMessage());
        }
    }

    private static void close(double actual, double expected) {
        check(Math.abs(actual - expected) < 1e-8, "expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
