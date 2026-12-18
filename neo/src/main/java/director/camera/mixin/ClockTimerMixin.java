package director.camera.mixin;

import director.clock.RecordingClock;
import net.minecraft.client.DeltaTracker.Timer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Timer.class, remap = false)
abstract class ClockTimerMixin {
    @Shadow(remap=false) private float deltaTicks;
    @Shadow(remap=false) private float deltaTickResidual;

    @Inject(method="advanceTime", at=@At("RETURN"), cancellable=true, remap=false)
    private void director$advance(long time, boolean renderLevel, CallbackInfoReturnable<Integer> result) {
        if (!renderLevel) return;
        var step = RecordingClock.advance();
        if (step == null) return;
        deltaTicks = step.delta();
        deltaTickResidual = step.partial();
        result.setReturnValue(step.ticks());
    }
}
