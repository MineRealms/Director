package director;

import com.google.gson.*;
import director.timeline.Shot;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/** JSON shots are data only. No automatic creation or execution of scripts. */
final class ShotFiles {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path folder;
    private final JsonArray markers = new JsonArray();

    ShotFiles(Path game) { folder = game.resolve("config/director/shots"); }

    Path folder() { return folder; }

    static List<String> builtins() throws IOException {
        List<String> shots = new ArrayList<>();
        for (String id : List.of("reveal", "canopy", "overlay_demo")) {
            try (var in = ShotFiles.class.getResourceAsStream("/assets/director/shots/" + id + ".json")) {
                if (in == null) throw new IOException("内置镜头缺失  " + id);
                shots.add(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return List.copyOf(shots);
    }

    List<String> read() throws IOException {
        Files.createDirectories(folder);
        var documents = new ArrayList<String>();
        documents.addAll(builtins());
        try (Stream<Path> stream = Files.list(folder)) {
            long total = 0;
            for (Path path : stream.filter(p -> p.getFileName().toString().endsWith(".json")
                    && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                long bytes = Files.size(path);
                if (bytes > 1_048_576 || (total += bytes) > 16_777_216) throw new IOException("镜头文件过大  " + path);
                String json = Files.readString(path);
                try { Shot.parse(json); }
                catch (IllegalArgumentException bad) { throw new IOException(path.getFileName() + "  " + bad.getMessage(), bad); }
                documents.add(json);
            }
        }
        return documents;
    }

    int mark(double t, double x, double y, double z, float yaw, float pitch, int fov) {
        if (!Double.isFinite(t) || (markers.size() == 0 ? t != 0 : t <= last()))
            throw new IllegalArgumentException("首帧从 0 秒开始，后续时间必须递增");
        var k = new JsonObject();
        k.addProperty("t", t);
        k.add("position", GSON.toJsonTree(new double[]{x,y,z}));
        k.addProperty("yaw", yaw);
        k.addProperty("pitch", pitch);
        k.addProperty("fov", fov);
        markers.add(k);
        return markers.size();
    }

    int count() { return markers.size(); }
    double last() { return markers.get(markers.size()-1).getAsJsonObject().get("t").getAsDouble(); }
    void reset() { while (markers.size() > 0) undo(); }
    void undo() { if (markers.size() > 0) markers.remove(markers.size()-1); }

    String save(String id) throws IOException {
        if (!id.matches("[a-z0-9_-]{1,64}")) throw new IllegalArgumentException("编号请用小写字母、数字、下划线或短横线");
        var shot = new JsonObject();
        shot.addProperty("id", id);
        shot.add("keys", markers);
        String json = GSON.toJson(shot);
        Shot.parse(json);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(id + ".json"), json, StandardOpenOption.CREATE_NEW);
        return json;
    }
}
