package director.camera.mixin;

import director.camera.internal.CameraState;
import net.minecraft.client.CameraType;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Options.class, remap = false)
abstract class OptionsMixin {
    @Inject(method = {"getCameraType", "m_92176_"}, at = @At("HEAD"), cancellable = true, remap = false)
    private void director$useFirstPerson(CallbackInfoReturnable<CameraType> callback) {
        if (CameraState.active() != null) {
            callback.setReturnValue(CameraType.FIRST_PERSON);
        }
    }

    @Inject(method = {"setCameraType", "m_92157_"}, at = @At("HEAD"), cancellable = true, remap = false)
    private void director$protectPerspective(CameraType type, CallbackInfo callback) {
        if (CameraState.active() != null) {
            callback.cancel();
        }
    }
}
