package director.timeline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

/**
 * An immutable camera timeline. Position and target coordinates are offsets from
 * the same anchor. Angles are degrees in Minecraft's camera coordinate system.
 */
public final class Shot {
    public record Sample(double x, double y, double z, double yaw, double pitch, double roll, double fov) {}

    enum Curve { LINEAR, SMOOTH, HOLD }

    record Key(double time, Vec position, Vec target, double yaw, double pitch,
               double roll, double fov, Curve curve) {}

    record Vec(double x, double y, double z) {
        Vec minus(Vec other) {
            return new Vec(x - other.x, y - other.y, z - other.z);
        }

        Vec plus(Vec other) {
            return new Vec(x + other.x, y + other.y, z + other.z);
        }

        Vec scale(double scalar) {
            return new Vec(x * scalar, y * scalar, z * scalar);
        }

        double dot(Vec other) {
            return x * other.x + y * other.y + z * other.z;
        }

        double length() {
            return Math.hypot(Math.hypot(x, z), y);
        }

        Vec unit(double length) {
            return new Vec(x / length, y / length, z / length);
        }
    }

    private final String id;
    private final Key[] keys;
    private final double[] cuts;
    private final DoubleFunction<Sample> composition;

    private final DoubleFunction<List<Overlay.Frame>> cueTrack;

    Shot(String id, Key[] source, Curve defaultCurve, List<Overlay> overlays) {
        List<Overlay> cues = List.copyOf(overlays);
        cueTrack = time -> {
            if (cues.isEmpty()) return List.of();
            var frames = new ArrayList<Overlay.Frame>();
            for (Overlay cue : cues) {
                Overlay.Frame frame = cue.sample(time);
                if (frame!=null) frames.add(frame);
            }
            return List.copyOf(frames);
        };
        this.id = id;
        cuts = null;
        composition = null;
        keys = new Key[source.length];
        double[] headings = headings(source);
        double roll = 0.0;
        for (int i = 0; i < source.length; i++) {
            Key key = source[i];
            roll += wrap(key.roll - roll);
            double pitch = key.pitch;
            if (key.target != null) {
                Vec direction = key.target.minus(key.position);
                pitch = pitch(direction);
            }
            Curve curve = key.curve == null ? defaultCurve : key.curve;
            keys[i] = new Key(key.time, key.position, key.target, headings[i], pitch, roll, key.fov, curve);
        }
    }

    public static Shot parse(String json) {
        return parse(json,List.of());
    }

    public static Shot parse(String json,List<Overlay.Attachment> extras) {
        return ShotJson.parse(json,extras);
    }

    public List<Overlay.Frame> overlays(double time) {
        if (!Double.isFinite(time)) throw new IllegalArgumentException("invalid overlay time");
        return cueTrack.apply(Math.max(0,Math.min(duration(),time)));
    }

    /** Sample the edit at continuous output time. Never quantize cuts to a preview frame rate. */
    public static Shot composition(String id, double[] markers, DoubleFunction<Sample> sampler) {
        return composition(id,markers,sampler,t -> List.of());
    }

    public static Shot composition(String id, double[] markers, DoubleFunction<Sample> sampler,
                                   DoubleFunction<List<Overlay.Frame>> overlays) {
        return new Shot(id,markers,sampler,overlays);
    }

    private Shot(String name, double[] markers, DoubleFunction<Sample> sampler,
                 DoubleFunction<List<Overlay.Frame>> overlays) {
        cueTrack = java.util.Objects.requireNonNull(overlays);
        if (!name.matches("[a-z0-9_-]{1,64}")) throw new IllegalArgumentException("无效的合成镜头名");
        id = name;
        cuts = markers.clone();
        if (cuts.length < 2 || cuts[0] != 0) throw new IllegalArgumentException("缺少起止时间");
        for (int i = 1; i < cuts.length; i++)
            if (!Double.isFinite(cuts[i]) || cuts[i] <= cuts[i - 1]) throw new IllegalArgumentException("剪辑点无序");
        composition = java.util.Objects.requireNonNull(sampler);
        keys = null;
    }

    public String id() {
        return id;
    }

    public double duration() {
        return keyTime(keyCount() - 1);
    }

    public int keyCount() {
        return composition == null ? keys.length : cuts.length;
    }

    public double keyTime(int index) {
        return composition == null ? keys[index].time : cuts[index];
    }

    /** A temporal filter cannot assume continuous movement across two camera clips. */
    public boolean crossesCut(double before, double now) {
        if (now < before) return true;
        if (now == before) return false;
        int lo = 1, hi = keyCount();
        double tolerance = composition == null ? 0 : 1e-9;
        while (lo < hi) {
            int mid = (lo+hi) >>> 1;
            if (keyTime(mid) <= before + tolerance) lo = mid + 1;
            else hi = mid;
        }
        for (int i=lo;i<keyCount() && keyTime(i) <= now + tolerance;i++) {
            if (composition != null || keys[i-1].curve == Curve.HOLD) return true;
        }
        return false;
    }

    /** Samples an arbitrary finite time, clamped to the shot's endpoints. */
    public Sample sample(double seconds) {
        if (!Double.isFinite(seconds)) {
            throw new IllegalArgumentException("Sample time must be a finite number");
        }
        if (composition != null) return composition.apply(Math.max(0, Math.min(duration(), seconds)));
        int first = 0;
        int last = keys.length - 1;
        if (seconds <= 0) {
            return atKey(keys[first]);
        }
        if (seconds >= duration()) {
            return atKey(keys[last]);
        }
        while (last - first > 1) {
            int middle = (first + last) / 2;
            if (seconds < keys[middle].time) {
                last = middle;
            } else {
                first = middle;
            }
        }
        Key start = keys[first];
        Key end = keys[last];
        if (seconds == start.time || start.curve == Curve.HOLD) {
            return atKey(start);
        }

        Key previous = first > 0 ? keys[first - 1] : start;
        Key next = last + 1 < keys.length ? keys[last + 1] : end;
        Window window = new Window(previous, start, end, next, (seconds - start.time) / (end.time - start.time));
        Vec position = window.vector(previous.position, start.position, end.position, next.position);
        double yaw = window.value(previous.yaw, start.yaw, end.yaw, next.yaw);
        double pitch = window.value(previous.pitch, start.pitch, end.pitch, next.pitch);
        double roll = window.value(previous.roll, start.roll, end.roll, next.roll);
        double fov = window.value(previous.fov, start.fov, end.fov, next.fov);
        if (start.target == null) {
            return new Sample(position.x, position.y, position.z, wrap(yaw), pitch, wrap(roll), fov);
        }
        Vec target = window.vector(previous.target, start.target, end.target, next.target);
        double aimRadius = Math.min(start.target.minus(start.position).length(),
                end.target.minus(end.position).length()) * 0.001;
        return aimed(position, target, yaw, pitch, roll, fov, aimRadius);
    }

    private static Sample atKey(Key key) {
        Vec position = key.position;
        if (key.target == null) {
            return new Sample(position.x, position.y, position.z, wrap(key.yaw), key.pitch, wrap(key.roll), key.fov);
        }
        return aimed(position, key.target, key.yaw, key.pitch, key.roll, key.fov, 0);
    }

    private static Sample aimed(Vec position, Vec target, double referenceYaw, double referencePitch,
                                double roll, double fov, double aimRadius) {
        Vec offset = target.minus(position);
        double distance = offset.length();
        Vec direction = distance > 0 ? offset.unit(distance) : forward(referenceYaw, referencePitch);
        if (distance > 0 && distance < aimRadius) {
            // A direction is undefined at a crossing. Blend to the key-based orientation
            // in a small neighborhood so random access and sequential playback agree.
            direction = turnToward(referenceYaw, referencePitch, direction, ease(distance / aimRadius));
        }
        double horizontal = Math.hypot(direction.x, direction.z);
        double yaw = horizontal > 1e-12 ? yaw(direction) : referenceYaw;
        double pitch = pitch(direction);
        // Near a pole, compensate for changes in the azimuth with twist around the view axis.
        // The compensation fades out when the world horizon becomes well defined again.
        double poleWeight = 1 - ease(Math.min(1, horizontal / 0.05));
        double correction = Math.signum(pitch) * wrap(referenceYaw - yaw) * poleWeight;
        return new Sample(position.x, position.y, position.z, wrap(yaw), pitch, wrap(roll + correction), fov);
    }

    private static Vec turnToward(double yaw, double pitch, Vec direction, double amount) {
        Vec reference = forward(yaw, pitch);
        double cosine = Math.max(-1, Math.min(1, reference.dot(direction)));
        Vec tangent = direction.minus(reference.scale(cosine));
        double length = tangent.length();
        if (length < 1e-12 && cosine >= 0) {
            return reference;
        }
        double angle = Math.atan2(length, cosine) * amount;
        Vec side = length < 1e-12
                ? new Vec(Math.cos(Math.toRadians(yaw)), 0, Math.sin(Math.toRadians(yaw)))
                : tangent.unit(length);
        return reference.scale(Math.cos(angle)).plus(side.scale(Math.sin(angle)));
    }

    private static Vec forward(double yaw, double pitch) {
        double azimuth = Math.toRadians(yaw);
        double elevation = Math.toRadians(pitch);
        double horizontal = Math.cos(elevation);
        return new Vec(-Math.sin(azimuth) * horizontal, -Math.sin(elevation), Math.cos(azimuth) * horizontal);
    }

    private static double yaw(Vec direction) {
        return Math.toDegrees(Math.atan2(-direction.x, direction.z));
    }

    private static double pitch(Vec direction) {
        return -Math.toDegrees(Math.atan2(direction.y, Math.hypot(direction.x, direction.z)));
    }

    private static double[] headings(Key[] source) {
        double[] headings = new double[source.length];
        int previousDefined = -1;
        for (int i = 0; i < source.length; i++) {
            Key key = source[i];
            double heading = key.yaw;
            if (key.target != null) {
                Vec direction = key.target.minus(key.position);
                if (Math.hypot(direction.x, direction.z) <= direction.length() * 1e-12) {
                    continue;
                }
                heading = yaw(direction);
            }
            if (previousDefined < 0) {
                for (int j = 0; j < i; j++) {
                    headings[j] = heading;
                }
            } else {
                double previousYaw = headings[previousDefined];
                heading = previousYaw + wrap(heading - previousYaw);
                double previousTime = source[previousDefined].time;
                for (int j = previousDefined + 1; j < i; j++) {
                    double amount = (source[j].time - previousTime) / (key.time - previousTime);
                    headings[j] = mix(previousYaw, heading, amount);
                }
            }
            headings[i] = heading;
            previousDefined = i;
        }
        if (previousDefined >= 0) {
            for (int j = previousDefined + 1; j < source.length; j++) {
                headings[j] = headings[previousDefined];
            }
        }
        return headings;
    }

    static double wrap(double degrees) {
        double angle = degrees % 360;
        if (angle >= 180) {
            return angle - 360;
        }
        return angle < -180 ? angle + 360 : angle;
    }

    private static double ease(double amount) {
        return amount * amount * (3 - 2 * amount);
    }

    private static double mix(double a, double b, double amount) {
        double value = Math.fma(b - a, amount, a);
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), value));
    }

    private record Window(Key previous, Key start, Key end, Key next, double amount) {
        Vec vector(Vec a, Vec b, Vec c, Vec d) {
            return new Vec(value(a.x, b.x, c.x, d.x), value(a.y, b.y, c.y, d.y), value(a.z, b.z, c.z, d.z));
        }

        double value(double previousValue, double startValue, double endValue, double nextValue) {
            if (start.curve == Curve.LINEAR || startValue == endValue) {
                return mix(startValue, endValue, amount);
            }
            double span = end.time - start.time;
            double delta = endValue - startValue;
            double startSlope = previous.curve == Curve.HOLD ? 0
                    : tangent(delta, span, startValue - previousValue, start.time - previous.time);
            double endSlope = end.curve == Curve.HOLD ? 0
                    : tangent(delta, span, nextValue - endValue, next.time - end.time);

            // Evaluate the monotone Hermite segment as a cubic Bezier on each channel.
            double firstControl = startValue + startSlope / 3;
            double secondControl = endValue - endSlope / 3;
            double a = mix(startValue, firstControl, amount);
            double b = mix(firstControl, secondControl, amount);
            double c = mix(secondControl, endValue, amount);
            return Math.max(Math.min(startValue, endValue),
                    Math.min(Math.max(startValue, endValue), mix(mix(a, b, amount), mix(b, c, amount), amount)));
        }

        private static double tangent(double delta, double span, double neighborDelta, double neighborSpan) {
            if (neighborSpan == 0 || neighborDelta == 0 || Math.signum(delta) != Math.signum(neighborDelta)) {
                return 0;
            }
            // Fritsch–Butland weighted harmonic mean in segment units. Use the
            // rate ratio without dividing by a potentially subnormal time span.
            double weight = (1 + neighborSpan / (span + neighborSpan)) / 3;
            double ratio = Math.exp(Math.log(Math.abs(delta)) - Math.log(Math.abs(neighborDelta))
                    + Math.log(neighborSpan) - Math.log(span));
            return delta / (weight + (1 - weight) * ratio);
        }
    }
}
