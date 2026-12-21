package director.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

public final class ScriptSubmissions {
    public record Published(List<String> shots, Map<String,ActorScript.Scene> scenes) {}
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
            return new Published(List.copyOf(batch.submissions),Map.copyOf(scenes));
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
        private boolean invalid;
    }
}
