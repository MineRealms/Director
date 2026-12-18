package director.camera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import director.camera.internal.CameraState;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @ModifyVariable(method="renderLevel", at=@At("HEAD"), argsOnly=true, ordinal=0)
    private DeltaTracker director$replayFraction(DeltaTracker timer) {
        return director.TrackingTime.render(timer);
    }

    @Inject(method = "getFov", at = @At("HEAD"), cancellable = true)
    private void director$useShotFov(Camera camera, float partialTick, boolean useFovSetting,
                                     CallbackInfoReturnable<Double> callback) {
        CameraState.Sample sample = CameraState.forCamera(camera);
        if (useFovSetting && sample != null) {
            callback.setReturnValue((double) sample.fov());
        }
    }

    @Inject(method = {"bobHurt", "bobView"}, at = @At("HEAD"), cancellable = true, require = 2)
    private void director$keepShotSteady(PoseStack poseStack, float partialTick, CallbackInfo callback) {
        if (CameraState.active() != null) {
            callback.cancel();
        }
    }

    @Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void director$hidePlayerTarget(CallbackInfoReturnable<Boolean> callback) {
        if (CameraState.active() != null) {
            callback.setReturnValue(false);
        }
    }
}
