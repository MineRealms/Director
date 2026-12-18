package director.script;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public final class ScriptSubmissions {
    private final ThreadLocal<Batch> active = new ThreadLocal<>();

    List<String> reload(Runnable reloadClientScripts, Supplier<String> firstScriptError) {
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
            return List.copyOf(batch.submissions);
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
        private boolean invalid;
    }
}
