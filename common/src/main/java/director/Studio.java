package director;

import director.camera.CameraRig;
import director.replay.ReplayEngine;
import director.script.ScriptBridge;
import director.script.ActorScript;
import director.actors.ActorStage;
import director.script.ScriptWatch;
import director.script.ScriptWatch.Source;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Studio {
    private static boolean kube;
    static final Playback player = new Playback();
    private static final Map<String, Vec3> anchors = new TreeMap<>();
    private static ClientLevel world;
    private static ShotFiles files;
    private static ScriptWatch watch;
    private static Vec3 origin;
    private static String anchor;
    private static boolean savedHud;
    private static List<String> scripts = List.of();
    static Map<String, ActorScript.Scene> scenes = Map.of();
    static final director.overlay.OverlayRenderer overlay = new director.overlay.OverlayRenderer();
    private static List<director.timeline.Overlay.Attachment> cues = List.of();
    private static List<String> data = List.of();
    private static boolean dirty;
    private static FrameSequence capture;
    private static boolean livePaused;
    private static String notice = "";
    private static long noticeUntil;

    private Studio() {}
    public static void init(boolean loaded) { kube = loaded; }
    static boolean hasKube() { return kube; }
    static boolean watchingData() { return watch != null && watch.source() == Source.JSON; }
    static String watchStatus() {
        return watch == null ? "未监听" : watchingData() ? "JSON 监听中" : "KubeJS 监听中";
    }
    public static boolean recording() { return capture != null; }
    public static boolean crossedEdit() { return player.crossedEdit(); }
    public static boolean capturePaused() { return recording() && (livePaused || player.paused()); }
    static void pause(boolean paused) {
        if(recording() && player.active()==null) livePaused=paused;
        else player.pause(paused,System.nanoTime());
    }
    static Set<String> anchorIds() { return anchors.keySet(); }
    static String anchorName() { return anchor == null ? "here" : anchor; }
    static int marks() { return files == null ? 0 : files.count(); }
    private static Minecraft mc() { return Minecraft.getInstance(); }

    static void notify(String text) {
        notice = text;
        noticeUntil = System.nanoTime() + 3_000_000_000L;
        if (mc().player != null) mc().player.displayClientMessage(Component.literal("§b导演  §r" + text), false);
    }
    static String notice() { return System.nanoTime() < noticeUntil ? notice : ""; }

    interface Action { void run() throws IOException; }
    static int attempt(Action action) {
        try {
            requireWorld();
            action.run();
            return 1;
        } catch (IOException | RuntimeException | LinkageError error) {
            notify("§c" + reason(error));
            return 0;
        }
    }

    private static String reason(Throwable error) {
        String text = error.getMessage();
        if (text == null || text.isBlank()) return error.getClass().getSimpleName();
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }

    private static void requireWorld() {
        if (mc().level == null || mc().player == null) throw new IllegalStateException("请先进入世界");
        if (mc().level != world) enter();
    }

    private static Path scriptDir() {
        return mc().gameDirectory.toPath().resolve("kubejs/client_scripts/director");
    }

    private static void enter() {
        disconnect();
        world = mc().level;
        files = new ShotFiles(mc().gameDirectory.toPath());
        if (attempt(() -> reload(false)) == 0) attempt(() -> {
            data = ShotFiles.builtins();
            player.publish(data, System.nanoTime());
        });
    }

    public static void disconnect() {
        ActorStage.stop();
        director.actors.ActorPlayer.clearProfiles();
        scenes=Map.of();
        cues=List.of();
        stop();
        overlay.reload(Map.of());
        overlay.clearGrabs();
        EntityTracking.clear();
        closeWatch();
        anchors.clear();
        anchor = null;
        world = null;
        files = null;
        data = scripts = List.of();
        player.clear();
        noticeUntil = 0;
        dirty = false;
        player.loop(false);
        player.speed(1);
    }

    static void reload(boolean withScripts) throws IOException {
        if (capture != null) throw new IllegalStateException("逐帧输出期间已锁定镜头");
        if (withScripts && !kube) throw new IllegalStateException("未安装 KubeJS，可使用 /director data 重读 JSON");
        try {
            var freshData = files.read();
            var published = withScripts ? ScriptBridge.reload() : null;
            var freshScripts = withScripts ? published.shots() : scripts;
            if (withScripts && freshScripts.isEmpty() && published.scenes().isEmpty()
                    && published.overlays().isEmpty() && published.guis().isEmpty())
                throw new IllegalStateException("未收到镜头、场景、标注或 GUI，保留旧版本");
            var all = new ArrayList<>(freshData);
            all.addAll(freshScripts);
            var nextCues = withScripts ? published.overlays() : cues;
            player.publish(all, System.nanoTime(),nextCues);
            cues = nextCues;
            if (withScripts) overlay.reload(published.guis());
            else overlay.release();
            data = freshData;
            scripts = freshScripts;
            if(withScripts) scenes=published.scenes();
        } finally {
            player.resetClock(System.nanoTime());
        }
    }

    static void refresh(boolean withScripts) throws IOException {
        reload(withScripts);
        notify("已加载 " + player.ids().size() + " 个镜头，"+scenes.size()+" 个场景  ·  v" + player.revision());
    }

    static void watch(Source source) throws IOException {
        closeWatch();
        if (source == Source.KUBEJS && !kube) throw new IllegalStateException("监听脚本需要安装 KubeJS");
        Path folder = source == Source.JSON ? files.folder() : scriptDir();
        Files.createDirectories(folder);
        watch = new ScriptWatch(folder, source);
        // Pick up edits made before enabling data watch. Script execution stays opt-in.
        dirty = source == Source.JSON;
        notify(watchingData() ? "正在监听 config/director/shots/ 下的 JSON 镜头"
                : "保存导演脚本将重跑全部 KubeJS 客户端脚本，退出世界后关闭。");
    }

    static void stopWatching() {
        closeWatch();
        notify("已停止监听");
    }

    private static void closeWatch() {
        dirty = false;
        if (watch == null) return;
        try { watch.close(); }
        catch (Exception ex) { notify("监听关闭异常  " + reason(ex)); }
        finally { watch = null; }
    }

    public static void tick() {
        if (mc().level == null || mc().player == null) {
            if (world != null) disconnect();
            return;
        }
        if (mc().level != world) enter();
        if (watch == null) return;
        try {
            if (watch.poll()) dirty = true;
        } catch (RuntimeException failure) {
            closeWatch();
            notify("§c监听已关闭  " + reason(failure));
            return;
        }
        if (dirty && capture == null && mc().getOverlay() == null) {
            dirty = false;
            boolean withScripts = watch.source() == Source.KUBEJS;
            attempt(() -> refresh(withScripts));
        }
    }

    static void setAnchor(String name, Vec3 point) {
        if (!name.matches("[a-zA-Z0-9_-]{1,48}")) throw new IllegalArgumentException("锚点名请用字母、数字、下划线或短横线");
        if (marks() > 0) throw new IllegalStateException("请先保存或清空已记录的关键帧");
        anchors.put(name, point);
        anchor = name;
        notify("锚点 " + name + "  " + BlockPos.containing(point).toShortString());
    }

    static void start(String id, String at) {
        if (at != null && !anchors.containsKey(at)) throw new IllegalArgumentException("未知锚点  " + at);
        if (at != null && !at.equals(anchor) && marks() > 0) throw new IllegalStateException("记录中不能切换锚点");
        if (player.find(id) == null) throw new IllegalArgumentException("未知镜头  " + id);
        stop();
        if (at != null) anchor = at;
        origin = anchor == null ? mc().player.position() : anchors.get(anchor);
        savedHud = mc().options.hideGui;
        player.start(id, System.nanoTime());
        mc().options.hideGui = true;
    }

    static void live(String mode) throws IOException {
        if(capture!=null) throw new IllegalStateException("已有录制任务");
        stop();
        capture=new FrameSequence(mc(),mode);
        notify("实况录制中 · F9 保存，/director pause 暂停");
    }

    /** Only explicit stop may publish a shorter live recording. */
    public static void userStop() {
        if(capture!=null) {
            try {
                if(capture.finishEarly()) {
                    completed();
                    return;
                }
            } catch(IOException | RuntimeException | LinkageError error) {
                stop();
                notify("§c保存实况失败  "+reason(error));
                return;
            }
        }
        stop();
    }

    private static void completed() {
        var done=capture;
        capture=null;
        stop();
        notify("输出完成  " + done.count + " 帧  ·  " + done.location());
    }

    public static void stop() {
        livePaused=false;
        if (capture != null) {
            var cancelled = capture;
            capture = null;
            try {
                cancelled.cancel();
                notify("已中断输出  " + cancelled.folder.getFileName());
            } catch (RuntimeException | LinkageError error) {
                notify("§c中止录制时出错  " + reason(error));
            }
        }
        if (player.active() != null) mc().options.hideGui = savedHud;
        player.stop();
        overlay.release();
        origin = null;
        CameraRig.clear();
    }

    public static void render() {
        if (player.active() == null && capture==null) return;
        // Fixed-step holds can produce many render frames without a client tick.
        if (capture != null && DirectorMod.Keys.STOP.consumeClick()) {
            userStop();
            return;
        }
        // With zero client ticks, vanilla's handleKeybinds cannot open the chat
        // where the user enters /director resume. F9 stays available above.
        if (capturePaused() && mc().screen == null && mc().getOverlay() == null) {
            if (mc().options.keyCommand.consumeClick()) mc().setScreen(new net.minecraft.client.gui.screens.ChatScreen("/"));
            else if (mc().options.keyChat.consumeClick()) mc().setScreen(new net.minecraft.client.gui.screens.ChatScreen(""));
        }
        if (mc().level != world || mc().player == null || !mc().player.isAlive()) {
            stop();
            return;
        }
        try {
            if (capture != null) {
                if(player.active()==null) {
                    capture.prepare(null,!livePaused && mc().screen==null && mc().getOverlay()==null && !mc().isPaused());
                    return;
                }
                mc().options.hideGui = true;
                capture.prepare(player, mc().screen == null && mc().getOverlay() == null && !mc().isPaused());
            } else if (!player.advance(System.nanoTime(), mc().isPaused() || mc().getOverlay() != null)) {
                stop();
                return;
            }
            var pose = EntityTracking.apply(player.active().sample(player.time()), origin);
            var point = new Vec3(pose.x(), pose.y(), pose.z());
            if (Math.abs(point.x) >= 30_000_000 || Math.abs(point.z) >= 30_000_000
                    || Math.abs(point.y) >= 20_000_000 || (!ReplayEngine.playing() && !world.hasChunkAt(BlockPos.containing(point)))) {
                stop();
                notify("§e镜头离开已加载的区块，已恢复玩家视角");
                return;
            }
            CameraRig.set(point.x, point.y, point.z, (float)pose.yaw(), (float)pose.pitch(),
                    (float)pose.roll(), Math.min(Math.nextDown(180f), (float)pose.fov()));
        } catch (RuntimeException | LinkageError problem) {
            stop();
            notify("§c预览已停止  " + reason(problem));
        }
    }

    static void export(String id, int fps) throws IOException {
        export(id,fps,"png");
    }

    static void export(String id,int fps,String mode) throws IOException {
        if (capture != null) throw new IllegalStateException("已有输出任务");
        var shot = player.find(id);
        if (shot == null) throw new IllegalArgumentException("未知镜头  " + id);
        var job = new FrameSequence(mc(), shot, fps,mode);
        try { start(id, null); } catch(RuntimeException | Error e){job.cancel(); throw e;}
        capture = job;
    }

    public static void openGui(String id) {
        mc().tell(() -> attempt(() -> {
            if (recording()) throw new IllegalStateException("录制中不能打开交互界面，请使用镜头 GUI 叠加层");
            if (mc().screen!=null) throw new IllegalStateException("请先关闭当前界面");
            mc().setScreen(overlay.create(mc(),id));
        }));
    }

    /** Draw below F8 controls so a paused playhead shows the actual composition. */
    static void panelPreview(net.minecraft.client.gui.GuiGraphics graphics) {
        if (player.active()==null || mc().getOverlay()!=null || director.overlay.OverlayRenderer.canvas()!=null) return;
        try {
            graphics.flush();
            overlay.render(mc(),player.active().overlays(player.time()),origin);
        } catch (RuntimeException | LinkageError failure) {
            stop();
            notify("§c"+reason(failure));
        }
    }

    public static void afterRender() {
        try {
            if (mc().player!=null && !recording() && !(mc().screen instanceof DirectorScreen)
                    && !(mc().screen instanceof EditScreen)) {
                String grab = overlay.grab(mc());
                if (grab!=null) notify("已抓取界面  "+grab);
            }
            if (player.active()!=null && mc().screen==null && mc().getOverlay()==null)
                overlay.render(mc(),player.active().overlays(player.time()),origin);
            if (capture!=null && capture.save(mc())) completed();
        } catch (RuntimeException | IOException | LinkageError failure) {
            stop();
            notify("§c" + reason(failure));
        }
    }

    static void mark(double seconds) {
        if (player.active() != null) throw new IllegalStateException("请先停止预览");
        var actor = mc().player;
        if (anchor == null) setAnchor("here", actor.position());
        Vec3 p = actor.getEyePosition().subtract(anchors.get(anchor));
        int count = files.mark(seconds < 0 ? files.count() == 0 ? 0 : files.last() + 2 : seconds,
                p.x, p.y, p.z, actor.getYRot(), actor.getXRot(), mc().options.fov().get());
        notify("关键帧 " + count + "  ·  " + files.last() + " s");
    }

    static void undo() { files.undo(); notify("剩余 " + marks() + " 个关键帧"); }
    static void reset() { files.reset(); notify("已清空未保存的关键帧"); }

    static void save(String id) throws IOException {
        if (player.find(id) != null) throw new IllegalArgumentException("已有同名镜头");
        if (marks() < 2) throw new IllegalStateException("至少记录两个关键帧");
        String json = files.save(id);
        var next = new ArrayList<>(data);
        next.add(json);
        var all = new ArrayList<>(next);
        all.addAll(scripts);
        player.publish(all, System.nanoTime(),cues);
        data = next;
        files.reset();
        notify("已保存到 config/director/shots/" + id + ".json");
    }

    static String saveTake() throws IOException {
        int i = 1;
        String id;
        do { id = "take_" + i++; } while (player.find(id) != null);
        save(id);
        return id;
    }

    public static void open() {
        if (mc().player == null || mc().level == null) return;
        if (capture != null) return;
        attempt(() -> mc().setScreen(new DirectorScreen()));
    }
}
