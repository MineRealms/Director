package director.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Supplier;
import java.util.function.Consumer;
import director.timeline.Overlay;

public final class ScriptSubmissions {
    public record Published(List<String> shots, Map<String,ActorScript.Scene> scenes,
                            List<Overlay.Attachment> overlays, Map<String,Supplier<?>> guis) {}
    private final Consumer<String> opener;

    public ScriptSubmissions() { this(id -> { throw new IllegalStateException("No GUI host"); }); }
    public ScriptSubmissions(Consumer<String> opener) { this.opener = opener; }
    private final ThreadLocal<Batch> active = new ThreadLocal<>();

    List<String> reload(Runnable reloadClientScripts, Supplier<String> firstScriptError) {
        return collect(reloadClientScripts,firstScriptError).shots();
    }

    Published collect(Runnable reloadClientScripts, Supplier<String> firstScriptError) {
        if (active.get() != null) {
            throw new IllegalStateException("A Director script reload is already running");
        }

        var batch = new Batch();
        active.set(batch);
        try {
            reloadClientScripts.run();
            String error = firstScriptError.get();
            if (error != null) {
                throw new IllegalStateException("KubeJS client script error: " + error);
            }
            if (batch.invalid) {
                throw new IllegalArgumentException("Director.submit requires a JSON string");
            }
            var scenes=new LinkedHashMap<String,ActorScript.Scene>();
            for(var scene:batch.scenes) {
                var frozen=scene.snapshot();
                if(scenes.putIfAbsent(frozen.id(),frozen)!=null)
                    throw new IllegalArgumentException("场景编号重复 "+frozen.id());
            }
            return new Published(List.copyOf(batch.submissions),Map.copyOf(scenes),
                    List.copyOf(batch.overlays),Map.copyOf(batch.guis));
        } finally {
            active.remove();
        }
    }

    Binding binding() {
        var batch = active.get();
        return new Binding(batch == null ? null : batch.token);
    }

    public final class Binding {
        private final Object token;

        private Binding(Object token) {
            this.token = token;
        }

        /** Ordinary client script initialization can build data, but cannot publish or run it. */
        public ActorScript scene(String id) {
            var scene=new ActorScript(id);
            var batch=active.get();
            if(batch!=null && batch.token==token) {
                if(batch.scenes.size()>=128) throw new IllegalArgumentException("场景最多 128 个");
                batch.scenes.add(scene);
            }
            return scene;
        }

        /** Attach to an existing JSON or script shot. Key numbers are zero-based. */
        public void overlay(String shot, int key, String json) {
            Batch batch = active.get();
            if (batch==null || token!=batch.token) return;
            if (batch.overlays.size()>=1024 || shot==null || json==null || json.isBlank()
                    || key<0 || json.length()>262144)
                throw new IllegalArgumentException("无效标注，请检查镜头、关键帧编号和 JSON");
            batch.overlays.add(new Overlay.Attachment(shot,key,json));
        }

        /** Factories are evaluated on the client thread, never during a reload. */
        public void registerGui(String id, Supplier<?> factory) {
            Batch batch = active.get();
            if (batch==null || token!=batch.token) return;
            if (batch.guis.size()>=64 || factory==null || id==null || id.equals("inventory")
                    || !id.matches("[a-z0-9_-]{1,64}") || batch.guis.putIfAbsent(id,factory)!=null)
                throw new IllegalArgumentException("GUI 名称无效、保留或重复  "+id);
        }

        /** For client event callbacks only. Opening an actual screen is separate from filming it. */
        public void openGui(String id) {
            if (active.get()!=null) throw new IllegalStateException("请从客户端事件打开 GUI，不能在重载时打开");
            opener.accept(id);
        }

        public void submit(String json) {
            var batch = active.get();
            if (batch == null || token != batch.token) {
                return;
            }
            if (json == null || json.isBlank()) {
                batch.invalid = true;
                throw new IllegalArgumentException("Director.submit requires a JSON string");
            }
            batch.submissions.add(json);
        }
    }

    private static final class Batch {
        private final Object token = new Object();
        private final List<String> submissions = new ArrayList<>();
        private final List<ActorScript> scenes = new ArrayList<>();
        private final List<Overlay.Attachment> overlays = new ArrayList<>();
        private final Map<String,Supplier<?>> guis = new LinkedHashMap<>();
        private boolean invalid;
    }
}
