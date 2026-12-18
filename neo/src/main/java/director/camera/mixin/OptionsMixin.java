package director.camera.mixin;

import director.camera.internal.CameraState;
import net.minecraft.client.CameraType;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Options.class)
abstract class OptionsMixin {
    @Inject(method = "getCameraType", at = @At("HEAD"), cancellable = true)
    private void director$useFirstPerson(CallbackInfoReturnable<CameraType> callback) {
        if (CameraState.active() != null) {
            callback.setReturnValue(CameraType.FIRST_PERSON);
        }
    }

    @Inject(method = "setCameraType", at = @At("HEAD"), cancellable = true)
    private void director$protectPerspective(CameraType type, CallbackInfo callback) {
        if (CameraState.active() != null) {
            callback.cancel();
        }
    }
}
