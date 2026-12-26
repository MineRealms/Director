package director;

import director.replay.ReplayEngine;
import director.timeline.Shot;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/** Store IDs rather than holding an unloaded entity or a detached replay level alive. */
final class EntityTracking {
    enum Mode { LOOK, FOLLOW, LOCK, RIDE, HULL }
    private record Binding(Mode mode, int id, UUID uuid, VehicleCameras.Source hull) {}
    private static Binding binding;
    private EntityTracking() {}

    static String description() {
        return binding == null ? "off" : binding.mode() + " " + binding.id() + " " + binding.uuid();
    }

    static void clear() { binding = null; }

    private static ClientLevel level() {
        return ReplayEngine.playing() ? ReplayEngine.level() : Minecraft.getInstance().level;
    }

    private static Entity find(ClientLevel world, Binding binding) {
        if (world == null) return null;
        Entity entity = world.getEntity(binding.id());
        if (entity != null && !entity.isRemoved() && entity.getUUID().equals(binding.uuid())) return entity;
        // A natural dimension transfer may recreate the entity with a new
        // numeric ID while preserving its UUID. Rebind to that live instance.
        return StreamSupport.stream(world.entitiesForRendering().spliterator(), false)
                .filter(candidate -> !candidate.isRemoved() && candidate.getUUID().equals(binding.uuid()))
                .findFirst().orElse(null);
    }

    /** Explicit query only. Do not search the live level while a tape is staged. */
    static void targets() {
        var mc = Minecraft.getInstance();
        ClientLevel world = level();
        if (world == null) throw new IllegalStateException("没有可用的拍摄场景");
        Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
        String names = StreamSupport.stream(world.entitiesForRendering().spliterator(),false)
                .filter(e -> !e.isRemoved() && e != mc.player && !e.isInvisibleTo(mc.player))
                .filter(e -> world != mc.level || mc.player.hasLineOfSight(e))
                .sorted(Comparator.comparingDouble(e -> e.distanceToSqr(eye)))
                .limit(10).map(e -> "#" + e.getId() + " " + e.getName().getString())
                .collect(Collectors.joining("  ·  "));
        Studio.notify(names.isEmpty() ? "附近没有可跟踪的目标" : names);
    }

    static void bind(Mode mode, Integer id) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel world = level();
        if (world == null) throw new IllegalStateException("没有可用的拍摄场景");
        if (id == null) {
            if (!(mc.hitResult instanceof EntityHitResult hit) || hit.getEntity().level() != world)
                throw new IllegalArgumentException("请将准星指向实体，或输入当前场景的实体 ID");
            id = hit.getEntity().getId();
        }
        Entity entity = world.getEntity(id);
        if (entity == null || entity.isRemoved()) throw new IllegalArgumentException("实体未加载  " + id);
        VehicleCameras.Source hull = mode == Mode.HULL ? VehicleCameras.resolve(entity.getClass()) : null;
        binding = new Binding(mode, id, entity.getUUID(), hull);
        Studio.notify("已绑定  " + entity.getName().getString() + "  #" + id + "  " + mode);
    }

    static Shot.Sample apply(Shot.Sample s, Vec3 origin) {
        Binding b = binding;
        if (b == null) return new Shot.Sample(origin.x+s.x(), origin.y+s.y(), origin.z+s.z(),
                s.yaw(), s.pitch(), s.roll(), s.fov());
        ClientLevel world = level();
        Entity entity = find(world, b);
        if (entity == null) {
            clear();
            throw new IllegalStateException("跟踪目标已卸载，已解除绑定");
        }
        if (entity.getId() != b.id()) {
            binding = b = new Binding(b.mode(), entity.getId(), b.uuid(), b.hull());
        }
        float partial = TrackingTime.partial(Minecraft.getInstance());
        if (b.mode() == Mode.HULL) {
            try {
                return hull(s, b.hull().frame(entity, partial));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                clear();
                throw new IllegalStateException("船体坐标变换失败，已解除绑定", error);
            }
        }
        if (b.mode() == Mode.RIDE) {
            double old = entity.getViewYRot(0);
            double heading = old + partial * Math.IEEEremainder(entity.getViewYRot(1)-old, 360);
            return attached(s, origin, b.mode(), entity.getEyePosition(partial), 0,
                    heading, entity.getViewXRot(partial));
        }
        return attached(s, origin, b.mode(), entity.getPosition(partial), entity.getBbHeight(), 0, 0);
    }

    interface LocalToWorld { Vec3 map(Vec3 local) throws ReflectiveOperationException; }

    static Shot.Sample hull(Shot.Sample shot, LocalToWorld transform) throws ReflectiveOperationException {
        Vec3 base = transform.map(Vec3.ZERO);
        Vec3 point = transform.map(new Vec3(shot.x(),shot.y(),shot.z()));
        Vec3 forward = transform.map(rotate(new Vec3(0,0,1),shot.yaw(),shot.pitch())).subtract(base).normalize();
        Vec3 up = transform.map(rotate(new Vec3(0,1,0),shot.yaw(),shot.pitch())).subtract(base).normalize();
        if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)
                || !(forward.cross(up).lengthSqr() > 1e-8))
            throw new IllegalArgumentException("船体坐标无效或方向退化");
        return oriented(shot, point, forward, up, shot.yaw());
    }

    private static Shot.Sample oriented(Shot.Sample s, Vec3 point, Vec3 forward, Vec3 up, double fallback) {
        double axis = forward.horizontalDistance() < 1e-6 ? Math.toRadians(fallback)
                : Math.atan2(-forward.x,forward.z);
        Vec3 left = new Vec3(Math.cos(axis),0,Math.sin(axis));
        Vec3 vertical = forward.cross(left).normalize();
        double roll = s.roll() - Math.toDegrees(Math.atan2(up.dot(left),up.dot(vertical)));
        double pitch = -Math.toDegrees(Math.atan2(forward.y,forward.horizontalDistance()));
        return new Shot.Sample(point.x,point.y,point.z,Math.toDegrees(axis),pitch,roll,s.fov());
    }

    static Shot.Sample attached(Shot.Sample s, Vec3 origin, Mode mode, Vec3 base,
                                double height, double heading, double tilt) {
        Vec3 point = new Vec3(s.x(), s.y(), s.z());
        double yaw = s.yaw(), pitch = s.pitch(), roll = s.roll();
        if (mode == Mode.RIDE) {
            point = base.add(rotate(point,heading,tilt));
            Vec3 forward = rotate(rotate(new Vec3(0,0,1),yaw,pitch),heading,tilt);
            Vec3 up = rotate(rotate(new Vec3(0,1,0),yaw,pitch),heading,tilt);
            return oriented(s, point, forward, up, yaw+heading);
        } else {
            point = (mode == Mode.LOOK ? origin : base).add(point);
            if (mode == Mode.LOCK || mode == Mode.LOOK) {
                Vec3 aim = base.add(0,height*.5,0).subtract(point);
                if (aim.horizontalDistance() > 1e-7) yaw = Math.toDegrees(Math.atan2(-aim.x,aim.z));
                if (aim.lengthSqr() > 1e-12) pitch = -Math.toDegrees(Math.atan2(aim.y,aim.horizontalDistance()));
            }
        }
        return new Shot.Sample(point.x, point.y, point.z, yaw, pitch, roll, s.fov());
    }

    private static Vec3 rotate(Vec3 local, double yaw, double pitch) {
        // Keep the full precision of a small camera offset at very large world coordinates.
        double a = Math.toRadians(yaw), b = Math.toRadians(pitch);
        double z = local.y * Math.sin(b) + local.z * Math.cos(b);
        return new Vec3(local.x * Math.cos(a) - z * Math.sin(a),
                local.y * Math.cos(b) - local.z * Math.sin(b),
                local.x * Math.sin(a) + z * Math.cos(a));
    }
}
