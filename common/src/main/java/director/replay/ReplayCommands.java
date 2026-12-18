package director.replay;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import static net.minecraft.commands.Commands.*;
import static com.mojang.brigadier.arguments.StringArgumentType.*;
import static com.mojang.brigadier.arguments.IntegerArgumentType.*;
import static com.mojang.brigadier.arguments.DoubleArgumentType.*;

public final class ReplayCommands {
    private ReplayCommands(){}
    private interface Action {void run()throws Exception;}
    private static int run(Action action){
        try{action.run();return 1;}
        catch(Exception e){ReplayEngine.message(String.valueOf(e.getMessage()));return 0;}
    }
    public static void register(LiteralArgumentBuilder<CommandSourceStack> root){
        var replay=literal("replay").executes(c->run(ReplayEngine::status));
        replay.then(literal("record").then(argument("name",word())
            .executes(c->run(()->ReplayEngine.record(getString(c,"name"),3)))
            .then(argument("radius",integer(1,8)).executes(c->run(()->ReplayEngine.record(getString(c,"name"),getInteger(c,"radius")))))));
        replay.then(literal("play").then(argument("name",word())
            .suggests((c,b)->SharedSuggestionProvider.suggest(ReplayEngine.names(),b))
            .executes(c->run(()->ReplayEngine.play(getString(c,"name"))))));
        replay.then(literal("pause").executes(c->run(()->ReplayEngine.active().paused=true)));
        replay.then(literal("resume").executes(c->run(()->ReplayEngine.active().paused=false)));
        replay.then(literal("seek").then(argument("seconds",doubleArg(0,Tape.MAX_TICKS/20))
            .executes(c->run(()->{
                var scene=ReplayEngine.active();
                try{scene.seek(getDouble(c,"seconds")*20);ReplayEngine.status();}
                catch(Exception e){ReplayEngine.fail(e);throw e;}
            }))));
        replay.then(literal("speed").then(argument("speed",doubleArg(.05,8))
            .executes(c->run(()->ReplayEngine.active().speed=getDouble(c,"speed")))));
        replay.then(literal("stop").executes(c->run(ReplayEngine::stop)));
        replay.then(literal("list").executes(c->run(()->ReplayEngine.message(String.join(", ",ReplayEngine.names())))));
        replay.then(literal("status").executes(c->run(ReplayEngine::status)));
        root.then(replay);
    }
}
