package director.actors;

import com.mojang.authlib.GameProfile;
import director.DirectorAccess;
import director.script.ActorScript.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** Owned exclusively by the integrated server. The renderer receives detached snapshots only. */
final class Performance implements AutoCloseable {
    static final EquipmentSlot[] GEAR={EquipmentSlot.MAINHAND,EquipmentSlot.OFFHAND,EquipmentSlot.HEAD,
            EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    record PoseFrame(UUID uuid,Vec3 feet,float yaw,float pitch,boolean sneak,boolean sprint,int swing,
                     InteractionHand arm,int selected,ItemStack[] gear) {}
    record Frame(int tick,Map<String,PoseFrame> players,Map<String,Integer> mobs,boolean done,String result) {}

    private final ServerLevel level;
    private final ActorStage.Run run;
    private final Map<String,Performer> cast=new LinkedHashMap<>();
    private int tick;
    private String result="";

    Performance(ServerLevel level,ActorStage.Run run) {
        this.level=level;
        this.run=run;
        Set<UUID> identities=new HashSet<>();
        for(Role role:run.scene.roles()) {
            LivingEntity actor;
            if(role.player()) {
                Vec3 pos=vec(role.position());
                loaded(pos);
                actor=ActorPlatform.performer(level,new GameProfile(UUID.randomUUID(),role.name()));
                actor.moveTo(pos.x,pos.y,pos.z,0,0);
                actor.setOnGround(true);
            } else {
                Mob mob;
                if(role.type()==null) {
                    if(!(level.getEntity(role.entityId()) instanceof Mob target))
                        throw new IllegalArgumentException("目标不是已加载的生物 #"+role.entityId());
                    mob=target;
                } else {
                    Vec3 center=vec(role.position());
                    loaded(center);
                    var type=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse(role.type()))
                            .orElseThrow(()->new IllegalArgumentException("未知生物 "+role.type()));
                    mob=level.getEntitiesOfClass(Mob.class,new AABB(center,center).inflate(role.radius()),
                            e->e.getType()==type && e.isAlive() && e.distanceToSqr(center)<=role.radius()*role.radius())
                            .stream().min(Comparator.comparingDouble(e->e.distanceToSqr(center)))
                            .orElseThrow(()->new IllegalArgumentException("附近没有 "+role.type()));
                }
                actor=mob;
            }
            if(!identities.add(actor.getUUID())) throw new IllegalArgumentException("不能重复绑定同一实体");
            // Validate every named item before the first action can affect the world.
            for(Cue cue:role.cues()) if(cue.op()==Op.SLOT || cue.op()==Op.EQUIP)
                item(cue.value(),cue.op()==Op.SLOT?(int)cue.speed():1);
            cast.put(role.id(),new Performer(role,actor));
        }
    }

    private void loaded(Vec3 pos) {
        var block=BlockPos.containing(pos);
        if(level.isOutsideBuildHeight(block) || !level.getWorldBorder().isWithinBounds(block)
                || level.getChunkSource().getChunkNow(block.getX()>>4,block.getZ()>>4)==null)
            throw new IllegalArgumentException("坐标超出已加载区域 "+block.toShortString());
    }

    private static Vec3 vec(Point p) { return new Vec3(p.x(),p.y(),p.z()); }

    private static ItemStack item(String id,int count) {
        var item=BuiltInRegistries.ITEM.getOptional(ResourceLocation.tryParse(id))
                .orElseThrow(()->new IllegalArgumentException("未知物品 "+id));
        if(item==Items.AIR) return ItemStack.EMPTY;
        var stack=new ItemStack(item,count);
        if(count>stack.getMaxStackSize()) throw new IllegalArgumentException("物品堆叠过大 "+id);
        return stack;
    }

    Frame advance() {
        if(tick>72000) throw new IllegalStateException("表演已超过 72000 刻");
        Map<String,PoseFrame> players=new LinkedHashMap<>();
        Map<String,Integer> mobs=new LinkedHashMap<>();
        boolean done=true;
        for(var entry:cast.entrySet()) {
            var p=entry.getValue();
            if(!p.entity.isAlive() || p.entity.level()!=level)
                throw new IllegalStateException("角色已离场 "+entry.getKey());
            if(!p.advance()) done=false;
            if(p.entity instanceof ServerPlayer player) {
                ItemStack[] gear=new ItemStack[GEAR.length];
                for(int i=0;i<GEAR.length;i++) gear[i]=player.getItemBySlot(GEAR[i]).copy();
                players.put(entry.getKey(),new PoseFrame(player.getUUID(),player.position(),player.getYRot(),
                        player.getXRot(),player.isShiftKeyDown(),player.isSprinting(),p.swings,p.arm,
                        player.getInventory().selected,gear));
            } else mobs.put(entry.getKey(),p.entity.getId());
        }
        return new Frame(tick++,players,mobs,done,result);
    }

    @Override public void close() {
        for(Performer p:cast.values()) {
            if(p.entity instanceof ServerPlayer player && player.containerMenu!=player.inventoryMenu)
                player.closeContainer();
        }
    }

    private final class Performer {
        final Role role;
        final LivingEntity entity;
        int cursor,until,swings,remaining;
        InteractionHand arm=InteractionHand.MAIN_HAND;
        final Deque<Vec3> route=new ArrayDeque<>();
        double step;

        Performer(Role role,LivingEntity entity) {
            this.role=role;
            this.entity=entity;
            remaining=role.switches().size();
        }

        boolean advance() {
            Integer change=role.switches().get(tick);
            if(change!=null) {
                ((ServerPlayer)entity).getInventory().selected=change;
                remaining--;
            }
            if(tick<until) return false;
            if(!route.isEmpty()) { move(); return false; }
            int budget=64;
            while(cursor<role.cues().size()) {
                if(--budget<0) throw new IllegalStateException("单角色每刻最多 64 个连续动作");
                Cue c=role.cues().get(cursor++);
                Vec3 point=c.point()==null ? null : vec(c.point());
                switch(c.op()) {
                    case WAIT -> until=tick+c.number();
                    case AT -> until=c.number();
                    case WALK,NEAR -> {
                        route.addAll(WalkPath.plan(level,entity,point,c.op()==Op.NEAR));
                        step=c.speed()/20;
                        if(!route.isEmpty()) { move(); return false; }
                    }
                    case TELEPORT -> { loaded(point); place(point); }
                    case LOOK -> look(point);
                    case FACE -> look(cast.get(c.value()).entity.getEyePosition());
                    case TURN -> turn((float)point.x,(float)point.y);
                    case SNEAK -> {
                        entity.setShiftKeyDown(c.number()!=0);
                        if(role.player()) entity.setPose(c.number()!=0?Pose.CROUCHING:Pose.STANDING);
                    }
                    case SPRINT -> entity.setSprinting(c.number()!=0);
                    case SLOT -> ((ServerPlayer)entity).getInventory().setItem(c.number(),item(c.value(),(int)c.speed()));
                    case SELECT -> ((ServerPlayer)entity).getInventory().selected=c.number();
                    case EQUIP -> entity.setItemSlot(GEAR[c.number()],item(c.value(),1));
                    case GESTURE,SWING,CLICK,USE,ENTITY -> {
                        arm=c.number()==0 ? InteractionHand.MAIN_HAND:InteractionHand.OFF_HAND;
                        if(point!=null) look(point);
                        if(c.op()==Op.ENTITY) look(cast.get(c.value()).entity.getEyePosition());
                        if(run.scene.interactions() && (c.op()==Op.CLICK || c.op()==Op.USE || c.op()==Op.ENTITY))
                            interact(c,point);
                        if(role.player()) swings++;
                        else entity.swing(arm);
                    }
                }
                if(tick<until) return false;
            }
            return remaining==0;
        }

        void place(Vec3 p) {
            if(entity instanceof Mob mob) mob.getNavigation().stop();
            entity.setDeltaMovement(Vec3.ZERO);
            entity.setPos(p);
        }

        void move() {
            double left=step;
            while(left>1e-8 && !route.isEmpty()) {
                Vec3 delta=route.peek().subtract(entity.position());
                double distance=delta.length();
                if(distance<1e-8) { route.remove(); continue; }
                double length=Math.min(left,distance);
                Vec3 next=entity.position().add(delta.scale(length/distance));
                loaded(next);
                if(level.getBlockCollisions(entity,entity.getBoundingBox().move(next.subtract(entity.position()))
                        .deflate(1e-6)).iterator().hasNext()) throw new IllegalStateException("行走路径被阻挡 "+role.id());
                if(delta.horizontalDistanceSqr()>1e-8) turn((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)),0);
                place(next);
                if(length==distance) route.remove();
                left-=length;
            }
        }

        void look(Vec3 target) {
            Vec3 delta=target.subtract(entity.getEyePosition());
            turn((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)),
                    (float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalDistance())));
        }
        void turn(float yaw,float pitch) {
            entity.setYRot(yaw);
            entity.setXRot(pitch);
            entity.setYHeadRot(yaw);
            entity.setYBodyRot(yaw);
        }

        void interact(Cue cue,Vec3 target) {
            if(!ActorStage.current(run) || !DirectorAccess.privateServer(level.getServer()))
                throw new IllegalStateException("已退出私人单人场景");
            ServerPlayer player=(ServerPlayer)entity;
            var stack=player.getItemInHand(arm);
            var outcome=switch(cue.op()) {
                case CLICK -> {
                    var pos=BlockPos.containing(target);
                    loaded(target);
                    if(!level.mayInteract(player,pos) || player.getEyePosition().distanceToSqr(target)>25)
                        throw new IllegalStateException("无法触及目标 "+pos.toShortString());
                    var shape=level.getBlockState(pos).getShape(level,pos);
                    if(shape.isEmpty()) throw new IllegalStateException("没有可点击的方块 "+pos.toShortString());
                    var hitPoint=shape.bounds().getCenter().add(pos.getX(),pos.getY(),pos.getZ());
                    var hit=level.clip(new ClipContext(player.getEyePosition(),hitPoint,
                            ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
                    if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)
                            || hit.getLocation().distanceToSqr(player.getEyePosition())>4.5*4.5)
                        throw new IllegalStateException("目标被遮挡或太远 "+pos.toShortString());
                    look(hit.getLocation());
                    yield player.gameMode.useItemOn(player,level,stack,arm,hit);
                }
                case ENTITY -> {
                    var other=cast.get(cue.value()).entity;
                    if(!(other instanceof Mob) || !other.isAlive() || !player.hasLineOfSight(other)
                            || player.distanceToSqr(other)>9)
                        throw new IllegalStateException("只能与可见且距离 3 格以内的生物交互");
                    yield player.interactOn(other,arm);
                }
                case USE -> player.gameMode.useItem(player,level,stack,arm);
                default -> throw new IllegalArgumentException("动作不属于交互");
            };
            result=role.id()+" "+cue.op()+" "+outcome;
            if(player.containerMenu!=player.inventoryMenu) player.closeContainer();
        }
    }
}
