package director.camera.mixin;

import director.clock.RecordingClock;
import net.minecraft.client.Timer;
import org.spongepowered.asm.mixin.Mixin;

import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Timer.class, remap = false)
abstract class ClockTimerMixin {

    @Inject(method={"advanceTime", "m_92525_"}, at=@At("RETURN"), cancellable=true, remap=false)
    private void director$advance(long time, CallbackInfoReturnable<Integer> result) {

        var step = RecordingClock.advance();
        if (step == null) return;
        Timer timer = (Timer)(Object)this;
        timer.partialTick = step.partial();
        timer.tickDelta = step.delta();
        result.setReturnValue(step.ticks());
    }
}
