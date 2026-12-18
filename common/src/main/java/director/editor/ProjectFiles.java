package director.editor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import director.editor.EditProject.Clip;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Projects reference source shot IDs only. No absolute paths or executable content. */
public final class ProjectFiles {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_BYTES = 1024 * 1024;
    private final Path root;

    public ProjectFiles(Path game) { root=game.resolve("config/director/projects"); }

    public List<String> list() throws IOException {
        if (!Files.isDirectory(root)) return List.of();
        try (var files=Files.list(root)) {
            return files.filter(p -> Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString()).filter(s -> s.matches("[a-z0-9_-]{1,48}\\.json"))
                    .map(s -> s.substring(0,s.length()-5)).sorted().toList();
        }
    }

    public static String encode(EditProject project) {
        return GSON.toJson(project)+"\n";
    }

    public static EditProject parse(String text) throws IOException {
        if (text.length()>MAX_BYTES) throw new IOException("工程大小超过 1 MiB");
        try (var r = new JsonReader(new StringReader(text))) {
            try {
                String name=null;
                int mask=0;
                List<Clip> clips=null;
                var seen=new HashSet<String>();
                r.beginObject();
                while (r.hasNext()) {
                    switch (field(r,seen)) {
                        case "name" -> name=word(r);
                        case "muteMask" -> mask=integer(r);
                        case "clips" -> {
                            clips=new ArrayList<>();
                            r.beginArray();
                            while (r.hasNext()) {
                                if (clips.size()>=EditProject.MAX_CLIPS) throw new IOException("工程片段过多");
                                clips.add(clip(r));
                            }
                            r.endArray();
                        }
                        default -> throw new IOException("未知工程字段 " + r.getPath());
                    }
                }
                r.endObject();
                if (r.peek()!=JsonToken.END_DOCUMENT || name==null || clips==null) throw new IOException("工程需包含 name 和 clips");
                return new EditProject(name,clips,mask);
            } catch (IllegalArgumentException | IllegalStateException bad) {
                throw new IOException("工程错误 " + r.getPath() + "  " + bad.getMessage(),bad);
            }
        }
    }
    private static String field(JsonReader r, Set<String> seen) throws IOException {
        String key=r.nextName();
        if (!seen.add(key)) throw new IOException("重复字段 " + r.getPath());
        return key;
    }
    private static String word(JsonReader r) throws IOException {
        if (r.peek()!=JsonToken.STRING) throw new IOException("需要字符串 " + r.getPath());
        return r.nextString();
    }
    private static double number(JsonReader r) throws IOException {
        if (r.peek()!=JsonToken.NUMBER) throw new IOException("需要数字 " + r.getPath());
        return r.nextDouble();
    }
    private static int integer(JsonReader r) throws IOException {
        double value=number(r);
        if ((int)value!=value) throw new IOException("需要整数 " + r.getPath());
        return (int)value;
    }
    private static Clip clip(JsonReader r) throws IOException {
        String shot=null;
        int track=1;
        double at=Double.NaN,in=0,out=Double.NaN,length=Double.NaN,ramp=0,fadeIn=0,fadeOut=0;
        r.beginObject();
        var seen=new HashSet<String>();
        while (r.hasNext()) {
            switch (field(r,seen)) {
                case "shot" -> shot=word(r);
                case "track" -> track=integer(r);
                case "at" -> at=number(r);
                case "in" -> in=number(r);
                case "out" -> out=number(r);
                case "length" -> length=number(r);
                case "ramp" -> ramp=number(r);
                case "fadeIn" -> fadeIn=number(r);
                case "fadeOut" -> fadeOut=number(r);
                default -> throw new IOException("未知片段字段 " + r.getPath());
            }
        }
        r.endObject();
        return new Clip(shot,track,at,in,out,length,ramp,fadeIn,fadeOut);
    }

    private Path path(String name) {
        EditProject.validateName(name);
        return root.resolve(name+".json");
    }
    private static String read(Path file) throws IOException {
        try (InputStream in=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes=in.readNBytes(MAX_BYTES+1);
            if (bytes.length>MAX_BYTES) throw new IOException("工程大小超过 1 MiB");
            return new String(bytes,StandardCharsets.UTF_8);
        }
    }

    public record Saved(EditProject project,String content) {}
    public Saved open(String name) throws IOException {
        String text=read(path(name));
        EditProject project=parse(text);
        if (!project.name().equals(name)) throw new IOException("工程名与文件名不一致");
        return new Saved(project,text);
    }

    /** Avoid clobbering an existing project, including a changed external edit. */
    public Saved save(EditProject project, Saved baseline) throws IOException {
        Path target=path(project.name());
        String text=encode(project);
        Files.createDirectories(root);
        Path temp=Files.createTempFile(root,".edit-",".tmp");
        try {
            Files.writeString(temp,text);
            if (baseline==null || !baseline.project.name().equals(project.name())) {
                if (Files.exists(target,LinkOption.NOFOLLOW_LINKS)) throw new IOException("已有同名工程，请另存");
                Files.move(temp,target);
            } else {
                if (!read(target).equals(baseline.content)) throw new IOException("磁盘文件已变动，请另存后重新打开");
                try {
                    Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } finally { Files.deleteIfExists(temp); }
        return new Saved(project,text);
    }
}
