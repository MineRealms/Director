package director;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import director.editor.EditProject;
import director.editor.EditProject.Clip;
import director.editor.ProjectFiles;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;

import java.io.IOException;
import java.util.Locale;
import java.util.function.UnaryOperator;

import static director.Studio.player;
import static net.minecraft.commands.Commands.*;

/** Client commands operate on the same draft and undo history as the edit panel. */
final class ProjectCommands {
    private ProjectCommands() {}

    static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(literal("edit").executes(c -> run(() -> Minecraft.getInstance().tell(ProjectCommands::panel))));
        var p=literal("project").executes(c -> run(ProjectCommands::info));
        p.then(literal("list").executes(c -> run(() -> Studio.notify("工程  "+String.join(", ",files().list())))));
        p.then(literal("new").then(word("name").executes(c -> run(() -> create(str(c,"name"))))));
        p.then(literal("open").then(word("name").suggests((c,b) -> {
            try { return SharedSuggestionProvider.suggest(files().list(),b); }
            catch (IOException ignored) { return b.buildFuture(); }
        }).executes(c -> run(() -> open(str(c,"name"))))));
        p.then(literal("save").executes(c -> run(() -> save(draft().name())))
                .then(word("name").executes(c -> run(() -> save(str(c,"name"))))));
        p.then(literal("close").executes(c -> run(() -> close(false)))
                .then(literal("discard").executes(c -> run(() -> close(true)))));
        p.then(literal("play").executes(c -> run(() -> Studio.start(draft().id(),null))));
        p.then(literal("undo").executes(c -> run(() -> player.history(false))));
        p.then(literal("redo").executes(c -> run(() -> player.history(true))));
        p.then(literal("mute").then(track().executes(c -> run(() -> mute(num(c,"track"))))));
        p.then(literal("add").then(source()
                .executes(c -> run(() -> append(str(c,"shot"),1)))
                .then(track().executes(c -> run(() -> append(str(c,"shot"),num(c,"track")))))));
        var length=seconds("length").executes(c -> insert(c,0))
                .then(ramp().executes(c -> insert(c,real(c,"ramp"))));
        p.then(literal("clip").then(source().then(track().then(seconds("at")
                .then(seconds("in").then(seconds("out").then(length)))))));
        p.then(literal("move").then(index().then(track().then(seconds("at")
                .executes(c -> update(c,clip -> clip.move(num(c,"track"),real(c,"at"))))))));
        p.then(literal("trim").then(index().then(seconds("from").then(seconds("to")
                .executes(c -> update(c,clip -> clip.crop(real(c,"from"),real(c,"to"))))))));
        p.then(literal("speed").then(index().then(seconds("length").then(ramp()
                .executes(c -> update(c,clip -> clip.speed(real(c,"length"),real(c,"ramp"))))))));
        p.then(literal("blend").then(index().then(seconds("enter").then(seconds("exit")
                .executes(c -> update(c,clip -> clip.blend(real(c,"enter"),real(c,"exit"))))))));
        p.then(literal("split").then(index().then(seconds("at")
                .executes(c -> run(() -> change(draft().split(selected(c),real(c,"at"))))))));
        p.then(literal("reverse").then(index().executes(c -> update(c,Clip::reverse))));
        p.then(literal("remove").then(index().executes(c -> update(c,clip -> null))));
        root.then(p);
    }

    static int run(Studio.Action action) {
        return Studio.attempt(() -> {
            if (Studio.recording()) throw new IllegalStateException("输出期间不能编辑");
            action.run();
        });
    }
    static ProjectFiles files() { return new ProjectFiles(Minecraft.getInstance().gameDirectory.toPath()); }
    static EditProject draft() {
        var d=player.project();
        if (d==null) throw new IllegalStateException("请先 /director project new <工程名> 或 open <工程名>");
        return d;
    }
    static void panel() {
        run(() -> {
            if (player.project()==null) {
                var list=files().list();
                int i=1;
                while (list.contains("cut_"+i) || player.find("edit_cut_"+i)!=null) i++;
                create("cut_"+i);
            }
            Minecraft.getInstance().setScreen(new EditScreen());
        });
    }
    private static void guard() {
        if (player.dirtyProject())
            throw new IllegalStateException("工程未保存，请先执行 /director project save 或 close discard");
    }
    static void create(String name) throws IOException {
        guard();
        EditProject next=EditProject.empty(name);
        if (files().list().contains(name)) throw new IOException("已有工程，请用 open 打开");
        Studio.stop();
        player.openEdit(next,null);
        Studio.notify("新工程  " + name);
    }
    static void open(String name) throws IOException {
        guard();
        var f=files().open(name);
        Studio.stop();
        player.openEdit(f.project(),f);
        Studio.notify("已打开  " + name);
    }
    static void save(String name) throws IOException {
        player.saveProject(files(),name);
        Studio.notify("已保存  config/director/projects/" + name + ".json");
    }
    private static void close(boolean discard) {
        if (!discard) guard();
        Studio.stop();
        player.openEdit(null,null);
        Studio.notify("已关闭工程");
    }

    static void append(String shot,int track) {
        double end=draft().clips().stream().filter(c -> c.track()==track).mapToDouble(Clip::end).max().orElse(0);
        if (!player.sources().contains(shot)) throw new IllegalArgumentException("未知素材  "+shot);
        double length=player.find(shot).duration();
        change(draft().add(new Clip(shot,track,end,0,length,length,0,0,0)));
    }
    static void change(EditProject next) {
        if (player.active()!=null && player.active().id().equals(next.id()) &&
                next.clips().stream().allMatch(c -> next.muted(c.track()))) Studio.stop();
        player.edit(next);
    }
    static void mute(int track) { change(draft().toggle(track)); }

    private static int insert(CommandContext<CommandSourceStack> c,double ramp) {
        return run(() -> change(draft().add(new Clip(str(c,"shot"),num(c,"track"),real(c,"at"),
                real(c,"in"),real(c,"out"),real(c,"length"),ramp,0,0))));
    }
    private static int update(CommandContext<CommandSourceStack> c, UnaryOperator<Clip> edit) {
        return run(() -> change(draft().change(selected(c),edit)));
    }
    private static int selected(CommandContext<CommandSourceStack> c) {
        int index=num(c,"index")-1;
        if (index>=draft().clips().size()) throw new IllegalArgumentException("片段编号不存在");
        return index;
    }

    private static void info() {
        if (player.project()==null) {
            Studio.notify("/director edit 打开剪辑台，或 /director project new <工程名>");
            return;
        }
        EditProject p=draft();
        StringBuilder s=new StringBuilder(p.id()).append(player.dirtyProject()?" *":"").append("  ")
                .append(p.clips().size()).append(" 段。/director edit 查看完整时间轴");
        for (int i=0;i<Math.min(p.clips().size(),8);i++) {
            Clip clip=p.clips().get(i);
            s.append(String.format(Locale.ROOT,"\n#%d  V%d  %.2f–%.2f  %s",i+1,clip.track(),clip.at(),clip.end(),clip.shot()));
        }
        Studio.notify(s.toString());
    }

    private static RequiredArgumentBuilder<CommandSourceStack,String> word(String id) {
        return argument(id,StringArgumentType.word());
    }
    private static RequiredArgumentBuilder<CommandSourceStack,String> source() {
        return word("shot").suggests((c,b) -> SharedSuggestionProvider.suggest(player.sources(),b));
    }
    private static RequiredArgumentBuilder<CommandSourceStack,Integer> track() {
        return argument("track",IntegerArgumentType.integer(1,EditProject.TRACKS));
    }
    private static RequiredArgumentBuilder<CommandSourceStack,Integer> index() {
        return argument("index",IntegerArgumentType.integer(1,EditProject.MAX_CLIPS));
    }
    private static RequiredArgumentBuilder<CommandSourceStack,Double> seconds(String id) {
        return argument(id,DoubleArgumentType.doubleArg(0,EditProject.LIMIT));
    }
    private static RequiredArgumentBuilder<CommandSourceStack,Double> ramp() {
        return argument("ramp",DoubleArgumentType.doubleArg(-1,1));
    }
    private static int num(CommandContext<CommandSourceStack> c,String id) { return IntegerArgumentType.getInteger(c,id); }
    private static String str(CommandContext<CommandSourceStack> c,String id) { return StringArgumentType.getString(c,id); }
    private static double real(CommandContext<CommandSourceStack> c,String id) { return DoubleArgumentType.getDouble(c,id); }
}
