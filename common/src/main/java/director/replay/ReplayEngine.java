package director.replay;

import director.DirectorAccess;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;

/** Single client-thread owner. The integrated server reads only the volatile gate. */
public final class ReplayEngine {
    private static Recording recording;
    private static volatile ReplayScene scene;
    private ReplayEngine(){}
    public static boolean playing(){return scene!=null;}
    public static float partial(){
        var r=scene;
        if(r==null)return 0;
        return r.time>=r.tape.count()-1 ? 1 : (float)(r.time-Math.floor(r.time));
    }
    public static float renderPartial(float vanilla){
        var r=scene;
        return r==null?vanilla:r.renderPartial(vanilla);
    }
    public static ClientLevel level(){var r=scene;return r==null?null:r.stage;}
    private static Minecraft mc(){return Minecraft.getInstance();}
    private static Path root(){return mc().gameDirectory.toPath().resolve("director/replays");}
    private static Path file(String id){
        if(!id.matches("[a-zA-Z0-9_-]{1,48}"))throw new IllegalArgumentException("使用字母、数字、下划线和短横线命名");
        return root().resolve(id+".drp");
    }
    static List<String> names(){
        try(var files=Files.list(root())){
            return files.map(p->p.getFileName().toString()).filter(n->n.endsWith(".drp"))
                .map(n->n.substring(0,n.length()-4)).sorted().limit(200).toList();
        }catch(IOException e){return List.of();}
    }
    static void message(String text){
        if(mc().player!=null)mc().player.displayClientMessage(Component.literal("[Director] "+text),false);
    }
    private static void ready(){
        DirectorAccess.requirePrivate();
        if(director.Studio.recording())throw new IllegalStateException("先结束画面导出");
        if(scene!=null||recording!=null)throw new IllegalStateException("先执行 /director replay stop");
        if(mc().level==null||mc().player==null||mc().getConnection()==null)throw new IllegalStateException("请先进入世界");
    }
    static void record(String name,int radius)throws IOException{
        ready();
        recording=new Recording(name,file(name),mc().level,radius);
        try{recording.tick();}catch(IOException|RuntimeException e){disconnect();throw e;}
        message("开始录制 "+name+"，区块半径 "+radius);
    }
    private static boolean offline(){
        return DirectorAccess.privateWorld(mc()) && mc().player.isSpectator();
    }
    static void play(String name)throws IOException{
        ready();
        if(director.actors.ActorStage.active()) throw new IOException("请先 /director actors stop 结束现场表演");
        if(!offline())throw new IOException("请在未对局域网开放的单人世界切换旁观模式后播放");
        scene=new ReplayScene(file(name),name);
        try{scene.seek(0);}catch(IOException|RuntimeException e){disconnect();throw e;}
        message("播放 "+name+"，共 "+scene.tape.count()+" 刻");
    }
    static ReplayScene active(){
        if(scene==null)throw new IllegalStateException("尚未播放回放");
        return scene;
    }
    static void status(){
        if(recording!=null)message(recording.name+" 已录 "+recording.tape.next()+" 刻，网络增量 "+recording.networkCount);
        else if(scene!=null)message(String.format(Locale.ROOT,"%s  %.2f / %.2f s  %.2fx  %s",scene.name,
                scene.time/20.0,scene.tape.count()/20.0,scene.speed,scene.paused?"暂停":"播放"));
        else message("回放列表  "+String.join(", ",names()));
    }
    public static void packet(Packet<?> packet){
        if(recording==null||!mc().isSameThread()||mc().level!=recording.live||!DirectorAccess.privateWorld(mc()))return;
        try{recording.packet(packet);}catch(RuntimeException e){fail(e);}
    }
    public static void tick(){
        try{
            if(scene!=null){
                if(!scene.ownsHost()||!offline()){stop();return;}
                scene.tick();
            }else if(recording!=null){
                if(mc().level!=recording.live||!DirectorAccess.privateWorld(mc())){stop();return;}
                if(!mc().isPaused())recording.tick();
            }
        }catch(IOException|RuntimeException e){fail(e);}
    }
    public static void sample(double seconds){
        if(scene==null)return;
        try{scene.sample(seconds);}catch(IOException|RuntimeException e){
            fail(e);throw new IllegalStateException("回放采样失败",e);
        }
    }
    public static void resumeClock(){if(scene!=null)scene.releaseClock();}
    public static void beforeRender(){if(scene!=null&&scene.stage!=null)scene.before();}
    public static void afterRender(){if(scene!=null)scene.after();}
    public static void disconnect(){
        try{close();}catch(IOException|RuntimeException e){System.err.println("[Director] "+e);}
    }
    static void stop()throws IOException{
        var rec=recording;
        close();
        message(rec==null?"已退出回放":"已保存 "+rec.name+"，共 "+rec.tape.next()+" 刻");
    }
    private static void close()throws IOException{
        var play=scene;var rec=recording;
        recording=null;
        try{
            if(rec!=null)rec.close();
            if(play!=null)play.close();
        }finally{scene=null;}
    }
    static void fail(Exception e){
        disconnect();
        String reason=Objects.toString(e.getMessage(),e.getClass().getSimpleName());
        message("回放已停止  "+reason.substring(0,Math.min(reason.length(),180)));
        e.printStackTrace();
    }
}
