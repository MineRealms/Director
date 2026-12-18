package test;

import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.ScriptableObject;
import director.ShotBank;

final class Engine {
    static void evaluate(ShotBank bank, String script) {
        var cx = Context.enter();
        var scope = cx.initStandardObjects();
        var binding = Context.javaToJS(cx, bank.binding(), scope);
        ScriptableObject.putProperty(scope, "Director", binding, cx);
        cx.evaluateString(scope, script, "orbit.js", 1, null);
    }
}
