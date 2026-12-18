package director.script;

import dev.latvian.mods.kubejs.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.BindingsEvent;
import dev.latvian.mods.kubejs.script.ScriptType;

public final class DirectorPlugin extends KubeJSPlugin {
    @Override
    public void registerBindings(BindingsEvent bindings) {
        if (bindings.getType() == ScriptType.CLIENT) {
            bindings.add("Director", ScriptBridge.binding());
        }
    }
}
