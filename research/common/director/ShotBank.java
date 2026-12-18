package director;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Owner-thread prototype. No game, Rhino or KubeJS references survive a successful reload. */
public final class ShotBank {
    public record Vec(double x, double y, double z) {}
    public record Key(double t, Vec position, Vec target, double fov) {}
    public record Shot(String id, List<Key> keys) {
        public double duration() { return keys.get(keys.size() - 1).t(); }
    }
    public record Snapshot(long version, Map<String, Shot> shots) {}
    private Snapshot current = new Snapshot(0, Map.of());
    private Map<String, Shot> staging;
    private String playing;
    private double time;
    private boolean invalid;
    private long generation;

    public Snapshot snapshot() { return current; }
    public double time() { return time; }

    public void seek(String id, double seconds) {
        var shot = current.shots().get(id);
        if (shot == null || !Double.isFinite(seconds) || seconds < 0 || seconds > shot.duration()) {
            throw new IllegalArgumentException("Invalid shot or cursor");
        }
        playing = id;
        time = seconds;
    }

    // Only this tiny surface is exposed to the script.
    public final class Binding {
        private final long issued = generation;
        private Binding() {}

        public void submit(String json) {
            if (staging == null || issued != generation) return;
            try {
                var shot = parse(json);
                if (staging.putIfAbsent(shot.id(), shot) != null)
                    throw new IllegalArgumentException("Duplicate shot: " + shot.id());
            } catch (RuntimeException e) {
                invalid = true;
                throw e;
            }
        }
    }
    public Binding binding() { return new Binding(); }

    // Call synchronously at a safe client tick boundary. False includes errors caught by KubeJS itself.
    public void reload(BooleanSupplier loadAll) {
        if (staging != null) throw new IllegalStateException("Nested reload");
        generation++;
        staging = new LinkedHashMap<>();
        invalid = false;
        try {
            if (!loadAll.getAsBoolean() || invalid || staging.isEmpty())
                throw new IllegalArgumentException("Incomplete shot set or client script errors");
            if (playing != null && (!staging.containsKey(playing) || staging.get(playing).duration() < time))
                throw new IllegalArgumentException("Stop or rewind before removing or shortening the active shot");
            current = new Snapshot(current.version() + 1, Map.copyOf(staging));
        } finally {
            staging = null;
        }
    }

    private static Shot parse(String json) {
        if (json == null || json.length() > 1_048_576) throw new IllegalArgumentException("Invalid shot size");
        var root = JsonParser.parseString(json).getAsJsonObject();
        var name = root.get("id");
        if (!name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()
                || !name.getAsString().matches("[a-z0-9_-]{1,64}")) throw new IllegalArgumentException("Invalid id");
        var keys = root.getAsJsonArray("keys");
        if (keys.size() < 2 || keys.size() > 4096) throw new IllegalArgumentException("Expected 2–4096 keys");
        List<Key> result = new ArrayList<>();
        double previous = -1;
        for (var element : keys) {
            var key = element.getAsJsonObject();
            double t = number(key.get("t")), fov = number(key.get("fov"));
            var pos = vec(key.get("position"));
            var target = vec(key.get("target"));
            if ((result.isEmpty() && t != 0) || t <= previous || fov < 1 || fov >= 180
                    || (pos.x == target.x && pos.y == target.y && pos.z == target.z))
                throw new IllegalArgumentException("Invalid timestamp, lens or target at key " + result.size());
            result.add(new Key(t, pos, target, fov));
            previous = t;
        }
        return new Shot(name.getAsString(), List.copyOf(result));
    }

    private static double number(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !Double.isFinite(value.getAsDouble())) throw new IllegalArgumentException("Finite number required");
        return value.getAsDouble();
    }

    private static Vec vec(JsonElement value) {
        var v = value.getAsJsonArray();
        if (v.size() != 3) throw new IllegalArgumentException("Expected 3 components");
        return new Vec(number(v.get(0)), number(v.get(1)), number(v.get(2)));
    }
}
