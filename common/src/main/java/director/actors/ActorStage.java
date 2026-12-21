package director.actors;

import director.DirectorAccess;
import director.Studio;
import director.replay.ReplayEngine;
import director.script.ActorScript;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Single integrated-server performance. Only detached pose samples cross thread boundaries. */
public final class ActorStage {
    private static volatile Run run;
    private static int nextId=-1000000;
    private ActorStage() {}

    static final class Run {
        final ActorScript.Scene scene;
        final MinecraftServer host;
        final ResourceKey<Level> dimension;
        final UUID owner;
        final ClientLevel world;
        final Map<String,ActorPlayer> players=new LinkedHashMap<>();
        final Map<String,Integer> swings=new HashMap<>();
        volatile Performance.Frame frame;
        volatile String error;
        volatile boolean paused;
        volatile boolean stopped;
        Performance performance; // Server only
        int lastServerTick=-1;
        int displayed=-1; // Client only

        Run(Minecraft client,ActorScript.Scene scene) {
            this.scene=scene;
            this.world=client.level;
            this.dimension=world.dimension();
            this.host=client.getSingleplayerServer();
            this.owner=client.player.getUUID();
        }

        void release() {
            if(performance!=null) {
                try { performance.close(); }
                finally { performance=null; }
            }
        }
    }

    public static boolean active() { return run!=null; }
    static boolean current(Run r){return r==run && !r.stopped && !ReplayEngine.playing();}

    public static void start(ActorScript.Scene scene) {
        DirectorAccess.requirePrivate();
        if(ReplayEngine.playing()) throw new IllegalStateException("回放期间不能开演");
        if(active()) throw new IllegalStateException("请先 /director actors stop 结束当前场景");
        run=new Run(Minecraft.getInstance(),scene);
    }

    public static void pause(boolean paused) {
        if(run==null) throw new IllegalStateException("尚未开演");
        run.paused=paused;
    }

    public static String status() {
        Run r=run;
        if(r==null) return "暂无表演";
        var frame=r.frame;
        StringBuilder text=new StringBuilder(r.scene.id()).append(r.scene.interactions()?" · 真实交互":" · 动作表演");
        if(frame==null) return text.append(" · 等待第一刻").toString();
        text.append(" · ").append(frame.tick()).append("t ").append(frame.done()?"已结束，保留机位":r.paused?"暂停":"播放中");
        r.players.forEach((key,player)->text.append("  ").append(key).append(" #").append(player.getId()));
        frame.mobs().forEach((key,id)->text.append("  ").append(key).append(" #").append(id));
        if(!frame.result().isEmpty()) text.append(" · ").append(frame.result());
        return text.toString();
    }

    public static int entityId(String role) {
        var r=run;
        if(r!=null) {
            if(r.players.containsKey(role)) return r.players.get(role).getId();
            if(r.frame!=null && r.frame.mobs().containsKey(role)) return r.frame.mobs().get(role);
        }
        throw new IllegalArgumentException("角色尚未入场 "+role);
    }

    public static void stop() {
        Run r=run;
        if(r==null) return;
        r.stopped=true;
        run=null;
        for(var player:r.players.values()) {
            int id=player.getId();
            if(r.world.getEntity(id)==player) r.world.removeEntity(id,Entity.RemovalReason.DISCARDED);
        }
        if(r.host.isRunning()) r.host.execute(r::release);
    }

    public static void serverTick(MinecraftServer server) {
        Run r=run;
        if(r==null || server!=r.host || r.error!=null || r.lastServerTick==server.getTickCount()) return;
        r.lastServerTick=server.getTickCount();
        try {
            var owner=server.getPlayerList().getPlayer(r.owner);
            if(!current(r) || !DirectorAccess.privateServer(server) || owner==null
                    || !owner.isAlive() || owner.level().dimension()!=r.dimension)
                throw new IllegalStateException("存档、主角或维度已改变");
            if(r.paused || r.frame!=null && r.frame.done()) return;
            if(r.performance==null) r.performance=new Performance(owner.serverLevel(),r);
            r.frame=r.performance.advance();
        } catch(RuntimeException | LinkageError error) {
            r.error=Objects.toString(error.getMessage(),error.getClass().getSimpleName());
        }
    }

    public static void clientTick() {
        var r=run;
        if(r==null) return;
        var mc=Minecraft.getInstance();
        try {
            if(!DirectorAccess.privateWorld(mc) || mc.level!=r.world || mc.getSingleplayerServer()!=r.host
                    || !mc.player.isAlive() || !current(r)) throw new IllegalStateException("已退出私人单人场景");
            if(r.error!=null) throw new IllegalStateException(r.error);
            var frame=r.frame;
            if(frame==null) return;
            for(var role:r.scene.roles()) {
                if(!role.player()) continue;
                var pose=frame.players().get(role.id());
                ActorPlayer player=r.players.get(role.id());
                boolean spawn=player==null;
                if(spawn) {
                    player=new ActorPlayer(r.world,pose.uuid(),role.name());
                    while(r.world.getEntity(nextId)!=null) nextId--;
                    player.setId(nextId--);
                    player.moveTo(pose.feet().x,pose.feet().y,pose.feet().z,pose.yaw(),pose.pitch());
                    ActorPlatform.add(r.world,player);
                    r.players.put(role.id(),player);
                }
                if(r.world.getEntity(player.getId())!=player || player.isRemoved())
                    throw new IllegalStateException("演员被卸载 "+role.id());
                player.setOldPosAndRot();
                player.yBodyRotO=spawn?pose.yaw():player.yBodyRot;
                player.yHeadRotO=spawn?pose.yaw():player.yHeadRot;
                player.setPos(pose.feet());
                player.setYRot(pose.yaw()); player.setXRot(pose.pitch());
                player.setYBodyRot(pose.yaw()); player.setYHeadRot(pose.yaw());
                player.setShiftKeyDown(pose.sneak());
                player.setPose(pose.sneak()?Pose.CROUCHING:Pose.STANDING);
                if(player.isSprinting()!=pose.sprint()) player.setSprinting(pose.sprint());
                player.setOnGround(true);
                player.getInventory().selected=pose.selected();
                for(int i=0;i<Performance.GEAR.length;i++) {
                    var slot=Performance.GEAR[i];
                    if(!ItemStack.matches(player.getItemBySlot(slot),pose.gear()[i]))
                        player.setItemSlot(slot,pose.gear()[i].copy());
                }
                if(r.swings.getOrDefault(role.id(),0)!=pose.swing()) {
                    player.swing(pose.arm());
                    r.swings.put(role.id(),pose.swing());
                }
                if(!r.paused) player.animate();
            }
            if(frame.done() && r.displayed!=frame.tick())
                mc.player.displayClientMessage(Component.literal("[Director] "+status()),false);
            r.displayed=frame.tick();
        } catch(RuntimeException | LinkageError failure) {
            stop();
            if(Studio.recording()) Studio.stop();
            if(mc.player!=null) mc.player.displayClientMessage(Component.literal("[Director] 表演停止："+failure.getMessage()),false);
        }
    }
}
