package director.timeline;

import java.util.List;

/** Immutable source-time cues. Nothing is fired or accumulated by a render tick. */
public record Overlay(double start, double duration, double fadeIn, double fadeOut,
                      Space space, Vector at, boolean billboard, double perspective,
                      int width, int height, int resolution, double span, String gui,
                      List<Pose> motion, List<Mark> draw) {
    public enum Space { SCREEN, ANCHOR, WORLD }
    public enum Kind { TEXT, LINE, ARROW, PATH, RECT, CIRCLE }
    public enum Align { LEFT, CENTER, RIGHT }
    public enum Ease { LINEAR, SMOOTH, HOLD }
    public record Vector(double x, double y, double z) {
        Vector mix(Vector b, double f) {
            return new Vector(x+(b.x-x)*f, y+(b.y-y)*f, z+(b.z-z)*f);
        }
    }
    public record Point(double x, double y) {}
    public record Mark(Kind type, List<Point> points, double size, double stroke, int color,
                       String text, Align align, boolean shadow, boolean fill, double delay, double reveal) {
        public Mark { points = List.copyOf(points); }
        public double progress(double age) {
            return age < delay ? 0 : reveal == 0 ? 1 : Math.min(1, (age-delay)/reveal);
        }
        public String visibleText(double age) {
            int n = (int)Math.floor(progress(age)*text.codePointCount(0,text.length()));
            return text.substring(0, text.offsetByCodePoints(0,n));
        }
    }
    public record Pose(double t, Vector offset, Vector rotation, double scale, double opacity, Ease ease) {
        Pose interpolate(Pose b, double time) {
            double u = (time-t)/(b.t-t);
            double f = switch (ease) {
                case SMOOTH -> u*u*(3-2*u);
                case LINEAR -> u;
                case HOLD -> 0;
            };
            return new Pose(time,offset.mix(b.offset,f),rotation.mix(b.rotation,f),
                    scale+(b.scale-scale)*f, opacity+(b.opacity-opacity)*f,ease);
        }
    }
    public record Frame(Overlay layer, double age, Pose pose, double alpha) {
        public Frame weighted(double weight) { return new Frame(layer,age,pose,alpha*weight); }
    }
    public record Attachment(String shot, int key, String json) {}

    public Overlay {
        motion = List.copyOf(motion);
        draw = List.copyOf(draw);
    }

    Overlay shifted(double base) {
        return new Overlay(base+start,duration,fadeIn,fadeOut,space,at,billboard,perspective,
                width,height,resolution,span,gui,motion,draw);
    }

    // Snap decimal key times, including during reverse edits and fixed-step export.
    Frame sample(double time) {
        double age = time-start;
        if (age < -1e-9 || age >= duration-1e-9) return null;
        age = Math.max(0,age);
        Pose pose = motion.get(0);
        for (int i=1; i<motion.size(); i++) {
            Pose next = motion.get(i);
            if (age+1e-9 < next.t) {
                pose = pose.interpolate(next,age);
                break;
            }
            pose = next;
        }
        double alpha = pose.opacity;
        if (fadeIn > 0) alpha *= Math.min(1,age/fadeIn);
        if (fadeOut > 0) alpha *= Math.min(1,(duration-age)/fadeOut);
        return alpha <= 0 ? null : new Frame(this,age,pose,alpha);
    }
}
