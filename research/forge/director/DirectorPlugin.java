package director;

import dev.latvian.mods.kubejs.KubeJSPlugin;
import dev.latvian.mods.kubejs.client.KubeJSClient;
import dev.latvian.mods.kubejs.script.BindingsEvent;
import dev.latvian.mods.kubejs.script.ScriptType;

/** Research adapter. A future client command invokes reloadFromClientThread(). */
public final class DirectorPlugin extends KubeJSPlugin {
    private static final ShotBank BANK = new ShotBank();

    @Override
    public void registerBindings(BindingsEvent bindings) {
        if (bindings.getType() == ScriptType.CLIENT) bindings.add("Director", BANK.binding());
    }

    public static ShotBank.Snapshot reloadFromClientThread() {
        BANK.reload(() -> {
            KubeJSClient.reloadClientScripts();
            return ScriptType.CLIENT.console.errors.isEmpty();
        });
        return BANK.snapshot();
    }
}
