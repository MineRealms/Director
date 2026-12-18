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
        return net.neoforged.fml.ModList.get().getMods().stream()
            .map(m->m.getModId()+"="+m.getVersion()).sorted().toList();
    }
    static Connection sink(){
        return new Connection(PacketFlow.CLIENTBOUND){
            @Override public void send(Packet<?> ignored){}
            @Override public void send(Packet<?> ignored,PacketSendListener reply){}
            @Override public void send(Packet<?> ignored,PacketSendListener reply,boolean flush){}
        };
    }
    static final String FORMAT="neo-1.21.1";
    static RegistryFriendlyByteBuf buffer(ByteBuf b,ClientLevel level){
        return new RegistryFriendlyByteBuf(b, level.registryAccess());
    }
    static void write(ByteBuf raw,ClientLevel level,Packet<?> packet) {
        var out=buffer(raw,level);
        if(packet instanceof ClientboundLevelChunkWithLightPacket p){out.writeByte(1);ClientboundLevelChunkWithLightPacket.STREAM_CODEC.encode(out,p);}
        else if(packet instanceof ClientboundBlockUpdatePacket p){out.writeByte(2);ClientboundBlockUpdatePacket.STREAM_CODEC.encode(out,p);}
        else if(packet instanceof ClientboundSectionBlocksUpdatePacket p){out.writeByte(3);ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.encode(out,p);}
        else if(packet instanceof ClientboundBlockEntityDataPacket p){out.writeByte(4);ClientboundBlockEntityDataPacket.STREAM_CODEC.encode(out,p);}
        else if(packet instanceof ClientboundSetEntityDataPacket p){out.writeByte(5);ClientboundSetEntityDataPacket.STREAM_CODEC.encode(out,p);}
        else if(packet instanceof ClientboundLightUpdatePacket p){out.writeByte(6);ClientboundLightUpdatePacket.STREAM_CODEC.encode(out,p);}
        else if(packet instanceof ClientboundSetEquipmentPacket p){out.writeByte(7);ClientboundSetEquipmentPacket.STREAM_CODEC.encode(out,p);}
        else throw new IllegalArgumentException("Unsupported replay packet");
    }
    static Packet<?> read(ByteBuf raw,ClientLevel level) {
        var in=buffer(raw,level);
        return switch(in.readUnsignedByte()){
            case 1 -> ClientboundLevelChunkWithLightPacket.STREAM_CODEC.decode(in);
            case 2 -> ClientboundBlockUpdatePacket.STREAM_CODEC.decode(in);
            case 3 -> ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.decode(in);
            case 4 -> ClientboundBlockEntityDataPacket.STREAM_CODEC.decode(in);
            case 5 -> ClientboundSetEntityDataPacket.STREAM_CODEC.decode(in);
            case 6 -> ClientboundLightUpdatePacket.STREAM_CODEC.decode(in);
            case 7 -> ClientboundSetEquipmentPacket.STREAM_CODEC.decode(in);
            default -> throw new IllegalArgumentException("Unsupported replay packet");
        };
    }
    static void drop(ClientLevel level,ChunkPos pos){
        level.getChunkSource().drop(pos);
    }
    static void add(ClientLevel level,Entity entity){
        level.addEntity(entity);
    }
    static void update(BlockEntity machine,ClientboundBlockEntityDataPacket packet,ClientLevel level,Connection blackhole){
        machine.onDataPacket(blackhole,packet,level.registryAccess());
    }
    static void unload(ClientLevel level){
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.level.LevelEvent.Unload(level));
    }
}
