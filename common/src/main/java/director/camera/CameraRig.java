package director.camera;

import director.camera.internal.CameraState;

/** The camera pose submitted by the client preview on each render frame. */
public final class CameraRig {
    private CameraRig() {}

    public static void set(double x, double y, double z, float yaw, float pitch, float roll, float fov) {
        CameraState.set(x, y, z, yaw, pitch, roll, fov);
    }

    public static void clear() {
        CameraState.clear();
    }
}
