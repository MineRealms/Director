package director.camera.mixin;

import director.camera.internal.CameraState;
import net.minecraft.client.Camera;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Camera.class, remap = false)
abstract class CameraMixin {
    @Shadow(aliases = "f_90552_", remap = false)
    private Vec3 position;

    @Shadow(aliases = "f_90553_", remap = false)
    @Final
    private BlockPos.MutableBlockPos blockPosition;

    @Inject(method = {"setup", "m_90575_"}, at = @At("TAIL"), remap = false)
    private void director$applyPose(BlockGetter level, Entity entity, boolean detached, boolean mirrored,
                                    float partialTick, CallbackInfo callback) {
        Camera camera = (Camera) (Object) this;
        CameraState.Sample sample = CameraState.forCamera(camera);
        if (sample == null || sample.level() != level) {
            return;
        }

        position = sample.position();
        blockPosition.set(position.x, position.y, position.z);
        camera.setAnglesInternal(sample.yaw(), sample.pitch());

        // Forge applies the event roll to its view matrix. Keep the camera basis in sync for
        // near-plane fog samples, billboards and any renderer that consumes Camera.rotation().
        Quaternionf rotation = camera.rotation().rotationYXZ(
                (float) Math.toRadians(-sample.yaw()),
                (float) Math.toRadians(sample.pitch()),
                (float) Math.toRadians(sample.roll()));
        camera.getLookVector().set(0, 0, 1).rotate(rotation);
        camera.getUpVector().set(0, 1, 0).rotate(rotation);
        camera.getLeftVector().set(1, 0, 0).rotate(rotation);
    }

    @ModifyVariable(method = {"getNearPlane", "m_167684_"}, at = @At("STORE"), ordinal = 1, remap = false)
    private double director$nearPlaneHeight(double height) {
        CameraState.Sample sample = CameraState.forCamera((Camera) (Object) this);
        return sample == null ? height : sample.nearPlaneHalfHeight();
    }
}
