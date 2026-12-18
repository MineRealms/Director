package director.camera.mixin;

import director.camera.internal.CameraState;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow
    protected abstract void setPosition(Vec3 position);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch, float roll);

    @Inject(method = "setup", at = @At("TAIL"))
    private void director$applyPose(BlockGetter level, Entity entity, boolean detached, boolean mirrored,
                                    float partialTick, CallbackInfo callback) {
        CameraState.Sample sample = CameraState.forCamera((Camera) (Object) this);
        if (sample != null && sample.level() == level) {
            setPosition(sample.position());
            setRotation(sample.yaw(), sample.pitch(), sample.roll());
        }
    }

    @ModifyVariable(method = "getNearPlane", at = @At("STORE"), ordinal = 1)
    private double director$nearPlaneHeight(double height) {
        CameraState.Sample sample = CameraState.forCamera((Camera) (Object) this);
        return sample == null ? height : sample.nearPlaneHalfHeight();
    }
}
