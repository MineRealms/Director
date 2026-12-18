package director.camera.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import director.camera.internal.CameraState;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = GameRenderer.class, remap = false)
abstract class GameRendererMixin {
    @ModifyVariable(method={"renderLevel","m_109089_"}, at=@At("HEAD"), argsOnly=true, ordinal=0, remap=false)
    private float director$replayFraction(float partial) {
        return director.replay.ReplayEngine.renderPartial(partial);
    }

    @Inject(method = {"getFov", "m_109141_"}, at = @At("HEAD"), cancellable = true, remap = false)
    private void director$useShotFov(Camera camera, float partialTick, boolean useFovSetting,
                                     CallbackInfoReturnable<Double> callback) {
        CameraState.Sample sample = CameraState.forCamera(camera);
        if (useFovSetting && sample != null) {
            callback.setReturnValue((double) sample.fov());
        }
    }

    @Inject(method = {"bobHurt", "m_109117_", "bobView", "m_109138_"}, at = @At("HEAD"),
            cancellable = true, require = 2, remap = false)
    private void director$keepShotSteady(PoseStack poseStack, float partialTick, CallbackInfo callback) {
        if (CameraState.active() != null) {
            callback.cancel();
        }
    }

    @Inject(method = {"shouldRenderBlockOutline", "m_109158_"}, at = @At("HEAD"),
            cancellable = true, remap = false)
    private void director$hidePlayerTarget(CallbackInfoReturnable<Boolean> callback) {
        if (CameraState.active() != null) {
            callback.setReturnValue(false);
        }
    }
}
