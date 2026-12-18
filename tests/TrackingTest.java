package director;

import director.timeline.Shot;
import net.minecraft.world.phys.Vec3;

import static director.EntityTracking.Mode.*;

/** Run with the game's mapped client classpath. No world or graphics context required. */
public final class TrackingTest {
    private static void close(double a,double b) {
        if (!(Math.abs(a-b)<1e-6)) throw new AssertionError(a + " vs " + b);
    }
    public static void main(String[] args) throws Exception {
        var origin = new Vec3(5,3,1);
        var actor = new Vec3(5,2,9);
        var shot = new Shot.Sample(0,0,2,0,0,5,75);
        var look = EntityTracking.attached(shot,origin,LOOK,actor,2,0,0);
        close(look.z(),3); close(look.yaw(),0); close(look.pitch(),0);
        var follow = EntityTracking.attached(shot,origin,FOLLOW,actor,2,90,0);
        close(follow.z(),11); close(follow.yaw(),0); close(follow.pitch(),0);
        var lock = EntityTracking.attached(shot,origin,LOCK,actor,2,0,0);
        close(lock.z(),11); close(Math.abs(lock.yaw()),180); close(lock.pitch(),-Math.toDegrees(Math.atan(.5)));
        var ride = EntityTracking.attached(shot,origin,RIDE,actor,2,90,0);
        close(ride.x(),3); close(ride.z(),9); close(ride.yaw(),90);
        for(int yaw=-180;yaw<=180;yaw+=5) for(int pitch=-90;pitch<=90;pitch+=3) {
            var p = EntityTracking.attached(shot,origin,RIDE,actor,2,yaw,pitch);
            close(p.pitch(),pitch); close(Math.IEEEremainder(p.yaw()-yaw,360),0);
            close(p.roll(),5); close(p.fov(),75);
            close(actor.distanceTo(new Vec3(p.x(),p.y(),p.z())),2);
        }
        // A 90 degree vehicle roll must remain in the camera's up vector.
        var hull = EntityTracking.hull(shot, v -> new Vec3(30_000_000-v.y,100+v.x,-2400+v.z));
        close(hull.z(),-2398); close(hull.roll(),95); close(hull.pitch(),0); close(hull.yaw(),0);
        // Combined vessel yaw and local offset, with no extra rotation of the world origin.
        hull = EntityTracking.hull(shot, v -> new Vec3(36864-v.z,130+v.y,36864+v.x));
        close(hull.x(),36862); close(hull.yaw(),90); close(hull.roll(),5);
        System.out.println("Tracking: five modes, +/-90 degree pitch, heading wrap and hull roll passed");
    }
}
