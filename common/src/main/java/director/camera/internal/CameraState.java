package director.camera.internal;

import director.replay.ReplayEngine;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** Shared render-thread state for the platform hooks. */
public final class CameraState {
    private static Sample current;

    private CameraState() {}

    public static void set(double x, double y, double z, float yaw, float pitch, float roll, float fov) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel target = ReplayEngine.playing() ? ReplayEngine.level() : client.level;
        current = target == null ? null
                : new Sample(target, new Vec3(x, y, z), yaw, pitch, roll, fov);
    }

    public static void clear() {
        current = null;
    }

    public static Sample active() {
        Sample sample = current;
        return sample != null && sample.level() == Minecraft.getInstance().level ? sample : null;
    }

    /** Capture post-processing runs after the detached replay level has been unbound.
     * Keep active() strict for all vanilla camera hooks. */
    public static Sample recorded() {
        if (!ReplayEngine.playing()) return active();
        Sample sample = current;
        return sample != null && sample.level() == ReplayEngine.level() ? sample : null;
    }

    public static Sample forCamera(Camera camera) {
        Sample sample = active();
        return sample != null && camera == Minecraft.getInstance().gameRenderer.getMainCamera() ? sample : null;
    }

    public record Sample(ClientLevel level, Vec3 position, float yaw, float pitch, float roll, float fov) {
        public double nearPlaneHalfHeight() {
            return Math.tan(Math.toRadians(fov) / 2.0) * 0.05F;
        }
    }
}
