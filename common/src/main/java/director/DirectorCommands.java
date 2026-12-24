package director;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import director.script.ScriptWatch.Source;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.world.phys.HitResult;

import static net.minecraft.commands.Commands.*;
import static director.Studio.*;

final class DirectorCommands {
    private DirectorCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = literal("director").executes(c -> {
            Minecraft.getInstance().tell(Studio::open);
            return 1;
        });
        root.then(literal("gui")
                .then(literal("list").executes(c -> attempt(() ->
                        Studio.notify("GUI  "+String.join(", ",overlay.names())))))
                .then(literal("open").then(argument("id",StringArgumentType.word())
                        .suggests((c,b) -> SharedSuggestionProvider.suggest(
                                overlay.names().stream().filter(s -> !s.startsWith("grab:")),b))
                        .executes(c -> attempt(() -> openGui(StringArgumentType.getString(c,"id"))))))
                .then(literal("grab").then(argument("id",StringArgumentType.word()).executes(c -> attempt(() -> {
                    if (recording()) throw new IllegalStateException("请先停止录制");
                    overlay.arm(StringArgumentType.getString(c,"id"));
                    Studio.notify("请打开要抓取的界面，退出世界后抓取失效");
                }))))
                .then(literal("clear").executes(c -> attempt(() -> {
                    if (recording()) throw new IllegalStateException("请先停止录制");
                    overlay.clearGrabs();
                    Studio.notify("已取消抓取并清空界面缓存");
                }))));
        root.then(literal("help").executes(c -> {
            Studio.notify("F8 控制台   F9 停止   /director list   mode 环境   live [编码器] 实况\n"
                    + "anchor set|look <名称>  ·  preview <镜头> [锚点]\n"
                    + "gui list  ·  gui open <名称>  ·  gui grab <名称>  ·  gui clear\n"
                    + "mark [秒]  ·  undo  ·  save <编号>  ·  reset confirm\n"
                    + "pause  ·  resume  ·  seek <秒>  ·  speed <倍速>  ·  loop on|off  ·  stop\n"
                    + "data 重读 JSON  ·  export <镜头> <fps> PNG 序列\nmovie <镜头> <fps> [auto|gpu|metal|amf_gpu|hdr|preview|nvenc|cpu|qsv|amf|vaapi|videotoolbox] 直接输出视频"
                    + "\nclock 时间控制  ·  track 跟拍  ·  replay 回放  ·  actors 虚拟演员  ·  edit 剪辑台  ·  project 工程  ·  optics 画质"
                    + "\nwatch data 监听 JSON 镜头  ·  watch off 停止监听"
                    + (hasKube() ? "\nreload 重跑全部客户端脚本  ·  watch on 监听 KubeJS 镜头" : ""));
            return 1;
        }));
        root.then(literal("list").executes(c -> attempt(() -> Studio.notify(
                "镜头  " + String.join(", ", player.ids()) + "\n锚点  " + String.join(", ", anchorIds())))));
        for (String mode : new String[]{"set","look"}) {
            root.then(literal("anchor").then(literal(mode).then(argument("name", StringArgumentType.word())
                    .executes(c -> attempt(() -> {
                        var actor = Minecraft.getInstance().player;
                        var pos = actor.position();
                        if (mode.equals("look")) {
                            var hit = actor.pick(96, 1, false);
                            if (hit.getType() == HitResult.Type.MISS) throw new IllegalStateException("准星未指向方块");
                            pos = hit.getLocation();
                        }
                        setAnchor(StringArgumentType.getString(c,"name"), pos);
                    })))));
        }
        root.then(literal("preview").then(argument("shot", StringArgumentType.word())
                .suggests((c,b) -> SharedSuggestionProvider.suggest(player.ids(),b))
                .executes(c -> attempt(() -> start(StringArgumentType.getString(c,"shot"),null)))
                .then(argument("anchor", StringArgumentType.word())
                        .suggests((c,b) -> SharedSuggestionProvider.suggest(anchorIds(),b))
                        .executes(c -> attempt(() -> start(StringArgumentType.getString(c,"shot"),
                                StringArgumentType.getString(c,"anchor")))))));
        root.then(literal("mode").executes(c -> attempt(() -> Studio.notify(
                DirectorAccess.privateWorld(Minecraft.getInstance())?"私人单人 · 固定步长 / 回放 / 演员 / 实况"
                        :"多人或局域网 · 仅实时取景与录制，无世界时钟、回放或演员"))));
        root.then(literal("pause").executes(c -> attempt(() -> pause(true))));
        root.then(literal("resume").executes(c -> attempt(() -> pause(false))));
        root.then(literal("stop").executes(c -> attempt(Studio::userStop)));
        root.then(literal("seek").then(argument("seconds",DoubleArgumentType.doubleArg(0))
                .executes(c -> attempt(() -> player.seek(DoubleArgumentType.getDouble(c,"seconds"),System.nanoTime())))));
        root.then(literal("speed").then(argument("rate",DoubleArgumentType.doubleArg(0.05,8))
                .executes(c -> attempt(() -> player.speed(DoubleArgumentType.getDouble(c,"rate"))))));
        root.then(literal("mark").executes(c -> attempt(() -> mark(-1)))
                .then(argument("seconds", DoubleArgumentType.doubleArg(0))
                        .executes(c -> attempt(() -> mark(DoubleArgumentType.getDouble(c,"seconds"))))));
        root.then(literal("undo").executes(c -> attempt(Studio::undo)));
        root.then(literal("reset").then(literal("confirm").executes(c -> attempt(Studio::reset))));
        root.then(literal("save").then(argument("name", StringArgumentType.word())
                .executes(c -> attempt(() -> save(StringArgumentType.getString(c, "name"))))));
        root.then(literal("data").executes(c -> attempt(() -> refresh(false))));
        root.then(literal("export").then(argument("shot",StringArgumentType.word())
                .suggests((c,b) -> SharedSuggestionProvider.suggest(player.ids(),b))
                .then(argument("fps",com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,60))
                        .suggests((c,b) -> SharedSuggestionProvider.suggest(new String[]{"24","30","60"},b))
                        .executes(c -> attempt(() -> export(StringArgumentType.getString(c,"shot"),
                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"fps")))))));
        var rate=argument("fps",com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,60))
                .suggests((c,b) -> SharedSuggestionProvider.suggest(new String[]{"24","30","60"},b))
                .executes(c -> attempt(() -> export(StringArgumentType.getString(c,"shot"),
                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"fps"),"auto")));
        var liveCommand=literal("live").executes(c -> attempt(() -> live("auto")))
                .then(literal("png").executes(c -> attempt(() -> live("png"))));
        for(String mode:new String[]{"auto","gpu","metal","amf_gpu","hdr","preview","nvenc","qsv","amf","vaapi","cpu","videotoolbox"}) {
            rate.then(literal(mode).executes(c -> attempt(() -> export(StringArgumentType.getString(c,"shot"),
                    com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"fps"),mode))));
            liveCommand.then(literal(mode).executes(c -> attempt(() -> live(mode))));
        }
        root.then(liveCommand);
        root.then(literal("movie").then(argument("shot",StringArgumentType.word())
                .suggests((c,b) -> SharedSuggestionProvider.suggest(player.ids(),b)).then(rate)));
        ClockCommands.register(root);
        ActorCommands.register(root);
        ProjectCommands.register(root);
        director.replay.ReplayCommands.register(root);
        director.capture.CaptureSize.register(root);
        var watcher = literal("watch").executes(c -> attempt(() -> Studio.notify(watchStatus())))
                .then(literal("data").executes(c -> attempt(() -> watch(Source.JSON))))
                .then(literal("off").executes(c -> attempt(Studio::stopWatching)));
        if (hasKube()) {
            root.then(literal("reload").executes(c -> attempt(() -> refresh(true))));
            watcher.then(literal("on").executes(c -> attempt(() -> watch(Source.KUBEJS))));
        }
        root.then(watcher);
        for (boolean enabled : new boolean[]{true,false}) {
            String state = enabled ? "on" : "off";
            root.then(literal("loop").then(literal(state).executes(c -> attempt(() -> player.loop(enabled)))));
        }
        dispatcher.register(root);
    }
}
