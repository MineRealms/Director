package director.camera.mixin;

import director.camera.internal.CameraState;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LevelRenderer.class, remap = false)
abstract class LevelRendererMixin {
    @Shadow(aliases = "f_109428_", remap = false)
    private double prevCamRotX;

    @Unique
    private boolean director$wasActive;

    @Inject(method = {"setupRender", "m_194338_"}, at = @At("HEAD"), remap = false)
    private void director$refreshFrustum(Camera camera, Frustum frustum, boolean hasCapturedFrustum,
                                         boolean spectator, CallbackInfo callback) {
        boolean active = CameraState.forCamera(camera) != null;
        if (active || director$wasActive) {
            // The vanilla culling cache only tracks coarse pitch and yaw changes.
            prevCamRotX = Double.NaN;
        }
        director$wasActive = active;
    }

    @ModifyVariable(method = {"setupRender", "m_194338_"}, at = @At("HEAD"), argsOnly = true,
            ordinal = 1, remap = false)
    private boolean director$allowInsideBlocks(boolean spectator) {
        return spectator || CameraState.active() != null;
    }
}
