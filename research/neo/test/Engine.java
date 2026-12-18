package test;

import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.ScriptableObject;
import director.ShotBank;

final class Engine {
    static void evaluate(ShotBank bank, String script) {
        var cx = new dev.latvian.mods.rhino.ContextFactory().enter();
        var scope = cx.initStandardObjects();
        var binding = cx.javaToJS(bank.binding(), scope);
        ScriptableObject.putProperty(scope, "Director", binding, cx);
        cx.evaluateString(scope, script, "orbit.js", 1, null);
    }
}
