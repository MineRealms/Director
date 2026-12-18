package director.camera.mixin;

import director.replay.ReplayEngine;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only after main-thread dispatch, so packets are neither retained across threads nor counted twice. */
@Mixin(value=ClientPacketListener.class,remap=false)
abstract class ReplayPacketMixin {
    @Inject(method={"handleLevelChunkWithLight"},at=@At("RETURN"),remap=false)
    private void director$recordChunk(ClientboundLevelChunkWithLightPacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
    @Inject(method={"handleBlockUpdate"},at=@At("RETURN"),remap=false)
    private void director$recordBlock(ClientboundBlockUpdatePacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
    @Inject(method={"handleChunkBlocksUpdate"},at=@At("RETURN"),remap=false)
    private void director$recordBlocks(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
    @Inject(method={"handleBlockEntityData"},at=@At("RETURN"),remap=false)
    private void director$recordMachine(ClientboundBlockEntityDataPacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
    @Inject(method={"handleSetEntityData"},at=@At("RETURN"),remap=false)
    private void director$recordMetadata(ClientboundSetEntityDataPacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
    @Inject(method={"handleLightUpdatePacket"},at=@At("RETURN"),remap=false)
    private void director$recordLight(ClientboundLightUpdatePacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
    @Inject(method={"handleSetEquipment"},at=@At("RETURN"),remap=false)
    private void director$recordEquipment(ClientboundSetEquipmentPacket packet, CallbackInfo callback) {
        ReplayEngine.packet(packet);
    }
}
