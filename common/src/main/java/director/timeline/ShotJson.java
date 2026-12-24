package director.timeline;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import director.timeline.Shot.Curve;
import director.timeline.Shot.Key;
import director.timeline.Shot.Vec;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

final class ShotJson {
    private static final int MAX_JSON_CHARS = 1_048_576;
    private static final int MAX_KEYS = 4096;
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,64}");
    // Maintain headroom for vector differences, distances and spline control points.
    private static final double MAX_COMPONENT = Double.MAX_VALUE / 32;

    private ShotJson() {}

    static Shot parse(String json,List<Overlay.Attachment> extras) {
        if (json == null || json.isBlank() || json.length() > MAX_JSON_CHARS) {
            throw new IllegalArgumentException("Shot JSON must contain 1 to " + MAX_JSON_CHARS + " characters");
        }
        JsonReader reader = new JsonReader(new StringReader(json));
        try {
            expect(reader, JsonToken.BEGIN_OBJECT, "an object");
            reader.beginObject();
            Set<String> fields = new HashSet<>();
            String id = null;
            List<Key> keys = null;
            List<Overlay> root = new ArrayList<>(), cues = new ArrayList<>();
            Curve curve = Curve.SMOOTH;
            while (reader.hasNext()) {
                switch (field(reader, fields)) {
                    case "id" -> {
                        id = string(reader);
                        if (!ID.matcher(id).matches()) {
                            throw error("$.id", "expected 1–64 lowercase letters, digits, underscores or hyphens");
                        }
                    }
                    case "keys" -> keys = keys(reader,cues);
                    case "overlays" -> OverlayJson.read(reader,root);
                    case "curve" -> curve = curve(reader);
                    default -> throw error(reader.getPath(), "unknown shot field");
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw error("$", "expected a single shot object");
            }
            if (id == null) {
                throw error("$.id", "required");
            }
            if (keys == null) {
                throw error("$.keys", "required");
            }
            root.addAll(cues);
            for (var extra : extras) {
                if (!id.equals(extra.shot())) continue;
                if (extra.key()<0 || extra.key()>=keys.size())
                    throw error(id,"overlay key index out of range: "+extra.key());
                root.add(OverlayJson.parse(extra.json()).shifted(keys.get(extra.key()).time()));
            }
            if (root.size()>OverlayJson.MAX) throw error(id,"too many overlays");
            return new Shot(id, keys.toArray(Key[]::new), curve,root);
        } catch (IOException | IllegalStateException ex) {
            throw new IllegalArgumentException("Invalid shot JSON at " + reader.getPath() + ": " + ex.getMessage(), ex);
        }
    }

    private static List<Key> keys(JsonReader reader,List<Overlay> cues) throws IOException {
        expect(reader, JsonToken.BEGIN_ARRAY, "an array of keyframes");
        reader.beginArray();
        List<Key> keys = new ArrayList<>();
        while (reader.hasNext()) {
            if (keys.size() >= MAX_KEYS) {
                throw error("$.keys", "at most " + MAX_KEYS + " keyframes are supported");
            }
            String path = reader.getPath();
            int before = cues.size();
            Key key = key(reader,cues);
            for (int j=before;j<cues.size();j++) cues.set(j,cues.get(j).shifted(key.time()));
            if (keys.isEmpty()) {
                if (key.time() != 0) {
                    throw error(path + ".t", "the first keyframe must start at 0 seconds");
                }
            } else {
                if (key.time() <= keys.get(keys.size() - 1).time()) {
                    throw error(path + ".t", "keyframe times must be strictly increasing");
                }
                if ((key.target() == null) != (keys.get(0).target() == null)) {
                    throw error(path, "use target at every keyframe or yaw and pitch at every keyframe");
                }
            }
            keys.add(key);
        }
        reader.endArray();
        if (keys.size() < 2) {
            throw error("$.keys", "at least two keyframes are required");
        }
        return keys;
    }

    private static Key key(JsonReader reader,List<Overlay> cues) throws IOException {
        String path = reader.getPath();
        expect(reader, JsonToken.BEGIN_OBJECT, "a keyframe object");
        reader.beginObject();
        Set<String> fields = new HashSet<>();
        double time = Double.NaN;
        double yaw = Double.NaN;
        double pitch = Double.NaN;
        double roll = 0;
        double fov = Double.NaN;
        Vec position = null;
        Vec target = null;
        Curve curve = null;
        while (reader.hasNext()) {
            switch (field(reader, fields)) {
                case "t" -> time = number(reader);
                case "position" -> position = vector(reader);
                case "overlays" -> OverlayJson.read(reader,cues);
                case "target" -> target = vector(reader);
                case "yaw" -> yaw = Shot.wrap(number(reader));
                case "pitch" -> pitch = number(reader);
                case "roll" -> roll = Shot.wrap(number(reader));
                case "fov" -> fov = number(reader);
                case "curve" -> curve = curve(reader);
                default -> throw error(reader.getPath(), "unknown keyframe field");
            }
        }
        reader.endObject();
        if (Double.isNaN(time)) {
            throw error(path + ".t", "required");
        }
        if (position == null) {
            throw error(path + ".position", "required");
        }
        if (!(fov >= 1 && fov < 180)) {
            throw error(path + ".fov", "expected degrees in the range [1, 180)");
        }
        if (target == null) {
            if (Double.isNaN(yaw) || Double.isNaN(pitch)) {
                throw error(path, "provide a target or both yaw and pitch");
            }
            if (pitch < -90 || pitch > 90) {
                throw error(path + ".pitch", "expected degrees in the range [-90, 90]");
            }
        } else {
            if (!Double.isNaN(yaw) || !Double.isNaN(pitch)) {
                throw error(path, "provide either target or yaw and pitch");
            }
            if (target.x() == position.x() && target.y() == position.y() && target.z() == position.z()) {
                throw error(path + ".target", "target and camera position must differ");
            }
        }
        return new Key(time, position, target, yaw, pitch, roll, fov, curve);
    }

    private static Vec vector(JsonReader reader) throws IOException {
        String path = reader.getPath();
        expect(reader, JsonToken.BEGIN_ARRAY, "an array of three coordinates");
        reader.beginArray();
        double[] values = new double[3];
        for (int i = 0; i < values.length; i++) {
            if (!reader.hasNext()) {
                throw error(path, "expected three coordinates");
            }
            String component = reader.getPath();
            values[i] = number(reader);
            if (Math.abs(values[i]) > MAX_COMPONENT) {
                throw error(component, "coordinate magnitude exceeds " + MAX_COMPONENT);
            }
        }
        if (reader.hasNext()) {
            throw error(path, "expected three coordinates");
        }
        reader.endArray();
        return new Vec(values[0], values[1], values[2]);
    }

    private static Curve curve(JsonReader reader) throws IOException {
        String path = reader.getPath();
        return switch (string(reader)) {
            case "linear" -> Curve.LINEAR;
            case "smooth" -> Curve.SMOOTH;
            case "hold" -> Curve.HOLD;
            default -> throw error(path, "expected linear, smooth or hold");
        };
    }

    private static double number(JsonReader reader) throws IOException {
        expect(reader, JsonToken.NUMBER, "a finite number");
        String path = reader.getPath();
        double value = Double.parseDouble(reader.nextString());
        if (!Double.isFinite(value)) {
            throw error(path, "expected a finite number");
        }
        return value;
    }

    private static String string(JsonReader reader) throws IOException {
        expect(reader, JsonToken.STRING, "a string");
        return reader.nextString();
    }

    private static String field(JsonReader reader, Set<String> fields) throws IOException {
        String name = reader.nextName();
        if (!fields.add(name)) {
            throw error(reader.getPath(), "duplicate field");
        }
        return name;
    }

    private static void expect(JsonReader reader, JsonToken token, String expected) throws IOException {
        if (reader.peek() != token) {
            throw error(reader.getPath(), "expected " + expected);
        }
    }

    private static IllegalArgumentException error(String path, String message) {
        return new IllegalArgumentException("Invalid shot at " + path + ": " + message);
    }
}
