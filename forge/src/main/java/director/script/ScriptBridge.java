package director.script;

import dev.latvian.mods.kubejs.client.KubeJSClient;
import dev.latvian.mods.kubejs.script.ScriptType;
import java.util.List;

public final class ScriptBridge {
    private static final ScriptSubmissions SUBMISSIONS = new ScriptSubmissions();

    private ScriptBridge() {}

    public static List<String> reload() {
        return SUBMISSIONS.reload(ScriptBridge::reloadClientScripts, () -> {
            var errors = ScriptType.CLIENT.console.errors.iterator();
            return errors.hasNext() ? errors.next().getText() : null;
        });
    }

    private static void reloadClientScripts() {
        var console = ScriptType.CLIENT.console;
        console.setCapturingErrors(true);
        try {
            KubeJSClient.reloadClientScripts();
        } finally {
            console.setCapturingErrors(false);
        }
    }

    static ScriptSubmissions.Binding binding() {
        return SUBMISSIONS.binding();
    }
}
