package director.script;

import java.util.*;
import java.util.regex.Pattern;

/** Data-only KubeJS builders. A reload snapshots the data; no JS objects cross threads. */
public final class ActorScript {
    private static final Pattern ID=Pattern.compile("[a-z0-9_-]{1,48}");
    private static final Pattern RESOURCE=Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    public enum Op { WAIT, AT, WALK, NEAR, FACE, LOOK, TURN, TELEPORT, SNEAK, SPRINT, SLOT, SELECT,
        EQUIP, SWING, CLICK, USE, ENTITY, GESTURE }
    public record Point(double x,double y,double z) {
        public Point {
            check(Math.abs(x)<30_000_000 && Math.abs(z)<30_000_000 && Math.abs(y)<20_000_000,"坐标无效");
        }
    }
    public record Cue(Op op,Point point,String value,int number,double speed) {}
    public record Role(String id,String name,int entityId,String type,Point position,double radius,
                       List<Cue> cues,Map<Integer,Integer> switches) {
        public boolean player(){return name!=null;}
    }
    public record Scene(String id,boolean interactions,List<Role> roles) {}
    private final String id;
    private final Map<String,Track> tracks=new LinkedHashMap<>();
    private boolean interactions;

    ActorScript(String id) { this.id=identifier(id); }

    /** Explicit opt-in; declared scenes never run during reload. */
    public ActorScript enableInteractions() { interactions=true; return this; }

    public Track player(String role,String name,double x,double y,double z) {
        check(name!=null && name.matches("[a-zA-Z0-9_]{1,16}"),"玩家名应为 1–16 个字母、数字或下划线");
        return add(new Track(role,name,0,null,new Point(x,y,z),0));
    }
    public Track mob(String role,int entityId) {
        check(entityId>0,"请指定已加载生物的实体 ID");
        return add(new Track(role,null,entityId,null,null,0));
    }
    public Track nearestMob(String role,String type,double x,double y,double z,double radius) {
        check(radius>0 && radius<=32,"选取范围应在 0–32 格内");
        return add(new Track(role,null,0,resource(type),new Point(x,y,z),radius));
    }
    private Track add(Track track) {
        check(tracks.size()<16,"一个场景最多 16 名演员");
        check(tracks.putIfAbsent(track.id,track)==null,"重复角色名 "+track.id);
        return track;
    }
    Scene snapshot() {
        check(!tracks.isEmpty(),"场景中没有演员 "+id);
        List<Role> roles=new ArrayList<>();
        for(Track t:tracks.values()) {
            for(Cue c:t.cues) if(c.op==Op.FACE || c.op==Op.ENTITY)
                check(tracks.containsKey(c.value) && !t.id.equals(c.value),"无效的目标角色 "+c.value);
            roles.add(new Role(t.id,t.name,t.entityId,t.type,t.point,t.radius,List.copyOf(t.cues),Map.copyOf(t.switches)));
        }
        return new Scene(id,interactions,List.copyOf(roles));
    }

    private static void check(boolean value,String error) { if(!value) throw new IllegalArgumentException(error); }
    private static String identifier(String value) {
        check(value!=null && ID.matcher(value).matches(),"场景和角色名限 1–48 个小写字母、数字、短横线或下划线");
        return value;
    }
    private static String resource(String value) {
        check(value!=null && value.length()<=256 && RESOURCE.matcher(value).matches(),"无效的注册名 "+value);
        return value;
    }
    private static int ticks(int n) { check(n>=0 && n<=72000,"时间超出 0–72000 刻"); return n; }
    private static int slotIndex(int n) { check(n>=0 && n<9,"快捷栏序号为 0–8"); return n; }
    private static double speed(double n) { check(n>=.1 && n<=12,"走速应为 0.1–12 格/秒"); return n; }

    public static final class Track {
        private final String id,name,type;
        private final int entityId;
        private final Point point;
        private final double radius;
        private final List<Cue> cues=new ArrayList<>();
        private final Map<Integer,Integer> switches=new HashMap<>();
        private Track(String id,String name,int entityId,String type,Point point,double radius) {
            this.id=identifier(id); this.name=name; this.entityId=entityId; this.type=type;
            this.point=point; this.radius=radius;
        }
        private Track cue(Op op,Point p,String text,int number,double rate) {
            check(cues.size()<1024,"每个角色最多 1024 个动作");
            cues.add(new Cue(op,p,text,number,rate));
            return this;
        }
        private void playerOnly(){check(name!=null,"快捷栏和右键行为只适用于虚拟玩家");}
        public Track waitTicks(int n){return cue(Op.WAIT,null,null,ticks(n),0);}
        public Track at(int tick){return cue(Op.AT,null,null,ticks(tick),0);}
        public Track walkTo(double x,double y,double z,double rate){
            return cue(Op.WALK,new Point(x,y,z),null,0,speed(rate));
        }
        public Track walkNear(int x,int y,int z,double rate){
            return cue(Op.NEAR,new Point(x+.5,y+.5,z+.5),null,0,speed(rate));
        }
        public Track teleport(double x,double y,double z){
            return cue(Op.TELEPORT,new Point(x,y,z),null,0,0);
        }
        public Track lookAt(double x,double y,double z){return cue(Op.LOOK,new Point(x,y,z),null,0,0);}
        public Track face(String role){return cue(Op.FACE,null,identifier(role),0,0);}
        public Track turn(double yaw,double pitch){
            check(Double.isFinite(yaw) && Math.abs(pitch)<=90,"无效的朝向");
            return cue(Op.TURN,new Point(yaw%360,pitch,0),null,0,0);
        }
        public Track sneak(boolean on){return cue(Op.SNEAK,null,null,on?1:0,0);}
        public Track sprint(boolean on){return cue(Op.SPRINT,null,null,on?1:0,0);}
        public Track slot(int slot,String item,int count) {
            playerOnly();
            check(count>=1 && count<=99,"物品数量应为 1–99");
            return cue(Op.SLOT,null,resource(item),slotIndex(slot),count);
        }
        public Track select(int slot){playerOnly();return cue(Op.SELECT,null,null,slotIndex(slot),0);}
        /** Independent of the sequential movement queue. */
        public Track switchAt(int tick,int slot){
            playerOnly();
            check(switches.size()<1024 && switches.putIfAbsent(ticks(tick),slotIndex(slot))==null,
                    "同一刻只能切换一次，最多 1024 个切换");
            return this;
        }
        public Track hold(String item){return equip("mainhand",item);}
        public Track offhand(String item){return equip("offhand",item);}
        public Track equip(String slot,String item){
            List<String> names=List.of("mainhand","offhand","head","chest","legs","feet");
            int index=names.indexOf(slot);
            check(index>=0,"装备槽无效 "+slot);
            return cue(Op.EQUIP,null,resource(item),index,0);
        }
        public Track swing(){return cue(Op.SWING,null,null,0,0);}
        public Track swingOffhand(){return cue(Op.SWING,null,null,1,0);}
        public Track gesture(int x,int y,int z){return cue(Op.GESTURE,new Point(x+.5,y+.5,z+.5),null,0,0);}
        public Track rightClick(int x,int y,int z){return click(x,y,z,0);}
        public Track rightClickOffhand(int x,int y,int z){return click(x,y,z,1);}
        private Track click(int x,int y,int z,int hand){
            playerOnly();return cue(Op.CLICK,new Point(x+.5,y+.5,z+.5),null,hand,0);
        }
        public Track useItem(){playerOnly();return cue(Op.USE,null,null,0,0);}
        public Track interactWith(String role){playerOnly();return cue(Op.ENTITY,null,identifier(role),0,0);}
    }
}
