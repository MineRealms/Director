package director.camera.mixin;

import director.clock.RecordingClock;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MinecraftServer.class, remap = false)
abstract class ClockServerMixin {
    @Inject(method={"tickServer", "m_5705_"}, at=@At("HEAD"), cancellable=true, remap=false)
    private void director$gate(BooleanSupplier budget, CallbackInfo ci) {
        if (!RecordingClock.permit((MinecraftServer)(Object)this)) ci.cancel();
    }

    @Inject(method={"tickServer", "m_5705_"}, at=@At("RETURN"), remap=false)
    private void director$ack(BooleanSupplier budget, CallbackInfo ci) {
        director.actors.ActorStage.serverTick((MinecraftServer)(Object)this);
        RecordingClock.completed((MinecraftServer)(Object)this);
    }
}
