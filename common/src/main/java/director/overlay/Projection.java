package director.overlay;

import director.timeline.Overlay;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Map a unit quad to clip space. The GPU performs the divide (including near-plane clipping). */
public final class Projection {
    private Projection() {}

    public static Matrix4f matrix(Overlay.Frame frame, int width, int height,
                                  double cameraX, double cameraY, double cameraZ,
                                  float yaw, float pitch, float roll, float fov,
                                  double anchorX, double anchorY, double anchorZ) {
        var cue = frame.layer();
        var offset = frame.pose().offset();
        double x = cue.at().x()+offset.x(), y = cue.at().y()+offset.y(), z = cue.at().z()+offset.z();
        float aspect = (float)width/height;
        Matrix4f m = new Matrix4f();
        if (cue.space()==Overlay.Space.SCREEN) {
            // A 1920 x 1080 design area, centered with uniform scaling on every aspect ratio.
            float distance = (float)cue.perspective();
            float halfHeight = Math.max(540,960/aspect);
            m.setPerspective((float)(2*Math.atan(halfHeight/distance)),aspect,.05f,Float.POSITIVE_INFINITY);
            m.translate((float)(x-960),(float)(540-y),-distance);
        } else {
            if (cue.space()==Overlay.Space.ANCHOR) {
                x += anchorX;
                y += anchorY;
                z += anchorZ;
            }
            var view = new Matrix4f().rotateZ(rad(roll)).rotateX(rad(pitch)).rotateY(rad(yaw+180));
            // Subtract the camera before conversion to floats, even at the world border.
            Vector3f eye = view.transformPosition((float)(x-cameraX),(float)(y-cameraY),(float)(z-cameraZ),new Vector3f());
            m.setPerspective(rad(fov),aspect,.05f,Float.POSITIVE_INFINITY).translate(eye);
            if (!cue.billboard()) m.mul(view).rotateY((float)Math.PI);
        }
        var r = frame.pose().rotation();
        float span = (float)(cue.span()*frame.pose().scale());
        return m.rotateY(rad(r.x())).rotateX(rad(r.y())).rotateZ(rad(r.z()))
                .scale(span,span*cue.height()/cue.width(),1);
    }

    private static float rad(double degrees) { return (float)Math.toRadians(degrees); }
}
