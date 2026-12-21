package director.replay;

import com.mojang.datafixers.util.Pair;
import director.actors.ActorPlayer;
import io.netty.buffer.*;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;

/** Client-thread capture. Network messages are immediately serialized into the tick's bounded buffer. */
final class Recording implements AutoCloseable {
    final ClientLevel live;
    final String name;
    final int radius;
    final Tape.Writer tape;
    private final ByteBuf pending;
    private final String identity;
    private final Set<Long> chunks=new HashSet<>();
    private final Set<Long> replaced=new HashSet<>();
    private final Map<Integer,UUID> previous=new HashMap<>();
    private final Map<Integer,ItemStack[]> equipment=new HashMap<>();
    private int x,z,packets;
    long networkCount;
    private boolean closed;

    Recording(String name,Path path,ClientLevel level,int radius)throws IOException {
        this.name=name;this.radius=radius;live=level;
        identity=RegistryIdentity.of(level);
        tape=new Tape.Writer(path);
        pending=Unpooled.buffer(4096,16<<20);
    }
    private boolean near(int cx,int cz){
        return Math.abs(cx-x)<=radius && Math.abs(cz-z)<=radius;
    }
    void packet(Packet<?> packet){
        if(closed||tape.next()%Tape.PERIOD==0)return;
        if(packet instanceof ClientboundLevelChunkWithLightPacket p){
            if(!near(p.getX(),p.getZ()))return;
            replaced.add(ChunkPos.asLong(p.getX(),p.getZ()));
        }
        if(packet instanceof ClientboundLightUpdatePacket p && !near(p.getX(),p.getZ()))return;
        if(packet instanceof ClientboundBlockUpdatePacket p && !near(p.getPos().getX()>>4,p.getPos().getZ()>>4))return;
        if(packet instanceof ClientboundBlockEntityDataPacket p && !near(p.getPos().getX()>>4,p.getPos().getZ()>>4))return;
        Protocol.write(pending,live,packet);
        packets++;networkCount++;
    }
    void tick() throws IOException {
        int tick=tape.next();
        boolean full=tick%Tape.PERIOD==0;
        if(full){chunks.clear();previous.clear();equipment.clear();}
        var mc=Minecraft.getInstance();
        Entity camera=Objects.requireNonNullElse(mc.getCameraEntity(),mc.player);
        x=camera.blockPosition().getX()>>4;
        z=camera.blockPosition().getZ()>>4;
        var raw=Unpooled.buffer(8192,Tape.MAX_FRAME);
        try {
            var out=Protocol.buffer(raw,live);
            if(full){
                out.writeUtf(identity);out.writeUtf(live.dimension().location().toString());
                out.writeInt(radius);
            }
            out.writeInt(x);out.writeInt(z);
            out.writeLong(live.getGameTime());out.writeLong(live.getDayTime());
            out.writeFloat(live.getRainLevel(1));out.writeFloat(live.getThunderLevel(1));
            out.writeDouble(camera.getX());out.writeDouble(camera.getEyeY());out.writeDouble(camera.getZ());
            out.writeFloat(camera.getYRot());out.writeFloat(camera.getXRot());
            // Keep a moving square of loaded chunks; never request generation.
            Set<Long> active=new HashSet<>();
            int mark=out.writerIndex();out.writeInt(0);
            for(int cx=x-radius;cx<=x+radius;cx++)for(int cz=z-radius;cz<=z+radius;cz++){
                var chunk=live.getChunkSource().getChunkNow(cx,cz);
                if(chunk==null)continue;
                long key=ChunkPos.asLong(cx,cz);
                active.add(key);out.writeLong(key);
            }
            out.setInt(mark,active.size());
            mark=out.writerIndex();out.writeInt(0);
            int count=0;
            for(long key:active){
                if(chunks.contains(key)||replaced.contains(key))continue;
                var pos=new ChunkPos(key);
                var chunk=live.getChunkSource().getChunkNow(pos.x,pos.z);
                if(chunk!=null){
                    Protocol.write(raw,live,new ClientboundLevelChunkWithLightPacket(chunk,live.getLightEngine(),null,null));
                    count++;
                }
            }
            out.setInt(mark,count);
            chunks.clear();chunks.addAll(active);
            // Delta packets apply to existing entities. The absolute pose list follows for seeking and interpolation.
            out.writeInt(packets);out.writeBytes(pending);
            pending.clear();packets=0;replaced.clear();
            Set<Integer> ids=new HashSet<>();
            mark=out.writerIndex();out.writeInt(0);
            for(Entity e:live.entitiesForRendering()){
                if(e.isRemoved()||e==mc.player&&mc.player.isSpectator()||!near(e.blockPosition().getX()>>4,e.blockPosition().getZ()>>4))continue;
                if(!ids.add(e.getId()))continue;
                if(ids.size()>4096)throw new IOException("画面内实体超过 4096，请缩小半径");
                boolean spawn=!e.getUUID().equals(previous.put(e.getId(),e.getUUID()));
                out.writeInt(e.getId());out.writeBoolean(spawn);
                if(spawn)spawn(out,e);
                out.writeInt(e.tickCount);
                out.writeDouble(e.getX());out.writeDouble(e.getY());out.writeDouble(e.getZ());
                out.writeFloat(e.getYRot());out.writeFloat(e.getXRot());out.writeFloat(e.getYHeadRot());
                out.writeFloat(e instanceof LivingEntity l?l.yBodyRot:e.getYRot());
                var velocity=e.getDeltaMovement();
                out.writeFloat((float)velocity.x);out.writeFloat((float)velocity.y);out.writeFloat((float)velocity.z);
                if(e instanceof ActorPlayer actor)ActorVisuals.write(out,live,actor,spawn,equipment);
            }
            equipment.keySet().retainAll(ids);
            previous.keySet().retainAll(ids);out.setInt(mark,ids.size());
            tape.submit(ByteBufUtil.getBytes(raw),full);
        } finally {raw.release();}
    }
    private void spawn(FriendlyByteBuf out,Entity e){
        out.writeUUID(e.getUUID());
        if(e instanceof ActorPlayer actor){
            out.writeUtf(ActorVisuals.TYPE);
            out.writeUtf(actor.getGameProfile().getName(),16);
            return;
        }
        out.writeUtf(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
        if(e instanceof Player p)out.writeUtf(p.getGameProfile().getName());
        var metadata=e.getEntityData().getNonDefaultValues();
        out.writeBoolean(metadata!=null&&!metadata.isEmpty());
        if(metadata!=null&&!metadata.isEmpty())
            Protocol.write(out,live,new ClientboundSetEntityDataPacket(e.getId(),metadata));
        var slots=new ArrayList<Pair<EquipmentSlot,ItemStack>>();
        if(e instanceof LivingEntity living){
            for(EquipmentSlot slot:EquipmentSlot.values()){
                var stack=living.getItemBySlot(slot);
                if(!stack.isEmpty())slots.add(Pair.of(slot,stack));
            }
        }
        out.writeBoolean(!slots.isEmpty());
        if(!slots.isEmpty()) Protocol.write(out,live,new ClientboundSetEquipmentPacket(e.getId(),slots));
    }
    public void close()throws IOException{
        if(closed)return;
        closed=true;pending.release();tape.close();
    }
}
