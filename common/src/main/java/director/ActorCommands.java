package director;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import director.actors.ActorStage;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import static net.minecraft.commands.Commands.*;

final class ActorCommands {
    static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var actors=literal("actors").executes(c->Studio.attempt(()->Studio.notify(ActorStage.status())));
        actors.then(literal("list").executes(c->Studio.attempt(()->Studio.notify("可用场景 · "+
                (Studio.scenes.isEmpty()?"在 KubeJS 声明 Director.scene 并执行 /director reload":
                    String.join(", ",Studio.scenes.keySet()))))));
        actors.then(literal("play").then(argument("scene",StringArgumentType.word())
                .suggests((c,b)->SharedSuggestionProvider.suggest(Studio.scenes.keySet(),b))
                .executes(c->Studio.attempt(()->{
                    DirectorAccess.requirePrivate();
                    String id=StringArgumentType.getString(c,"scene");
                    var scene=Studio.scenes.get(id);
                    if(scene==null) throw new IllegalArgumentException("未知场景 "+id);
                    ActorStage.start(scene);
                    Studio.notify("开演 "+id+(scene.interactions()?" · 将执行真实交互":" · 仅表演右键"));
                }))));
        actors.then(literal("pause").executes(c->Studio.attempt(()->ActorStage.pause(true))));
        actors.then(literal("resume").executes(c->Studio.attempt(()->ActorStage.pause(false))));
        actors.then(literal("stop").executes(c->Studio.attempt(ActorStage::stop)));
        actors.then(literal("track").then(argument("role",StringArgumentType.word())
                .executes(c->Studio.attempt(()->{
                    if(Studio.recording()) throw new IllegalStateException("请先结束录制");
                    EntityTracking.bind(EntityTracking.Mode.LOCK,ActorStage.entityId(StringArgumentType.getString(c,"role")));
                }))));
        root.then(actors);
    }
}
