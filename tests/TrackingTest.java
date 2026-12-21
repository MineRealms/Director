package director;

import director.timeline.Shot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import static director.EntityTracking.Mode.*;

/** Run with the game's mapped client classpath. No world or graphics context required. */
public final class TrackingTest {
    private static void close(double a,double b) {
        if (!(Math.abs(a-b)<1e-6)) throw new AssertionError(a + " vs " + b);
    }

    private static void vehicles(Shot.Sample shot) throws Exception {
        // The test adapters only use the sample time, so no client level or entity is needed.
        try (var base = VehicleCamera.register(Entity.class, (entity, local, partial) -> local.add(0, partial, 0))) {
            var inherited = VehicleCameras.resolve(Minecart.class);
            close(EntityTracking.hull(shot, inherited.frame(null, .25f)).y(), .25);
            var exact = VehicleCamera.register(Minecart.class, (cart, local, partial) -> local.add(0, 10, 0));
            var bound = VehicleCameras.resolve(Minecart.class);
            try {
                VehicleCamera.register(Minecart.class, (cart, local, partial) -> local);
                throw new AssertionError("duplicate adapter accepted");
            } catch (IllegalStateException expected) { }
            exact.close();
            close(EntityTracking.hull(shot, bound.frame(null, .75f)).y(), 10);
            close(EntityTracking.hull(shot, VehicleCameras.resolve(Minecart.class).frame(null, .75f)).y(), .75);
            try (var next = VehicleCamera.register(Minecart.class, (cart, local, partial) -> local.add(0, 20, 0))) {
                exact.close();
                close(EntityTracking.hull(shot, VehicleCameras.resolve(Minecart.class).frame(null, 0)).y(), 20);
            }
        }
        try {
            VehicleCameras.resolve(Minecart.class);
            throw new AssertionError("unsupported vehicle accepted");
        } catch (IllegalArgumentException expected) { }
        // NeoForge IA rotates a local point before adding the double-precision world origin.
        var rotation = new Quaternionf(0, 0, 1, 0);
        var pose = EntityTracking.hull(shot, VehicleCameras.rotated(new Vec3(29999999.25, 122, 7), rotation));
        close(pose.x(), 29999999.25); close(pose.z(), 9); close(Math.abs(pose.roll()-5), 180);
        try {
            EntityTracking.hull(shot, v -> Vec3.ZERO);
            throw new AssertionError("collapsed vehicle axes accepted");
        } catch (IllegalArgumentException expected) { }
        try {
            EntityTracking.hull(shot, v -> v.z == 2 ? new Vec3(Double.NaN, 0, 0) : v);
            throw new AssertionError("nonfinite camera position accepted");
        } catch (IllegalArgumentException expected) { }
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
        vehicles(shot);
        System.out.println("Tracking: five modes, pitch, heading wrap, vehicle adapters, hull rotation and validation passed");
    }
}
