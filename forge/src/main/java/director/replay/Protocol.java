package director.replay;

import io.netty.buffer.ByteBuf;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.*;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;

final class Protocol {
    static java.util.List<String> mods(){
        return net.minecraftforge.fml.ModList.get().getMods().stream()
            .map(m->m.getModId()+"="+m.getVersion()).sorted().toList();
    }
    static Connection sink(){
        return new Connection(PacketFlow.CLIENTBOUND){
            @Override public void send(Packet<?> ignored){}
            @Override public void send(Packet<?> ignored,PacketSendListener reply){}
        };
    }
    static final String FORMAT="forge-1.20.1";
    static FriendlyByteBuf buffer(ByteBuf b,ClientLevel level){
        return new FriendlyByteBuf(b);
    }
    static void write(ByteBuf raw,ClientLevel level,Packet<?> packet) {
        var out=buffer(raw,level);
        if(packet instanceof ClientboundLevelChunkWithLightPacket p){out.writeByte(1);p.write(out);}
        else if(packet instanceof ClientboundBlockUpdatePacket p){out.writeByte(2);p.write(out);}
        else if(packet instanceof ClientboundSectionBlocksUpdatePacket p){out.writeByte(3);p.write(out);}
        else if(packet instanceof ClientboundBlockEntityDataPacket p){out.writeByte(4);p.write(out);}
        else if(packet instanceof ClientboundSetEntityDataPacket p){out.writeByte(5);p.write(out);}
        else if(packet instanceof ClientboundLightUpdatePacket p){out.writeByte(6);p.write(out);}
        else if(packet instanceof ClientboundSetEquipmentPacket p){out.writeByte(7);p.write(out);}
        else throw new IllegalArgumentException("Unsupported replay packet");
    }
    static Packet<?> read(ByteBuf raw,ClientLevel level) {
        var in=buffer(raw,level);
        return switch(in.readUnsignedByte()){
            case 1 -> new ClientboundLevelChunkWithLightPacket(in);
            case 2 -> new ClientboundBlockUpdatePacket(in);
            case 3 -> new ClientboundSectionBlocksUpdatePacket(in);
            case 4 -> new ClientboundBlockEntityDataPacket(in);
            case 5 -> new ClientboundSetEntityDataPacket(in);
            case 6 -> new ClientboundLightUpdatePacket(in);
            case 7 -> new ClientboundSetEquipmentPacket(in);
            default -> throw new IllegalArgumentException("Unsupported replay packet");
        };
    }
    static void drop(ClientLevel level,ChunkPos pos){
        level.getChunkSource().drop(pos.x,pos.z);
    }
    static void add(ClientLevel level,Entity entity){
        if(entity instanceof AbstractClientPlayer p)level.addPlayer(entity.getId(),p);
        else level.putNonPlayerEntity(entity.getId(),entity);
    }
    static void update(BlockEntity machine,ClientboundBlockEntityDataPacket packet,ClientLevel level,Connection blackhole){
        machine.onDataPacket(blackhole,packet);
    }
    static void unload(ClientLevel level){
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.level.LevelEvent.Unload(level));
    }
}
