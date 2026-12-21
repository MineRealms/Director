package director;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Resolve once per binding. Only the short-lived frame may refer to a vehicle. */
final class VehicleCameras {
    interface Source {
        EntityTracking.LocalToWorld frame(Entity entity, float partial) throws ReflectiveOperationException;
    }

    private static final ConcurrentHashMap<Class<?>, Source> adapters = new ConcurrentHashMap<>();
    private VehicleCameras() {}

    static <T extends Entity> VehicleCamera.Registration register(Class<T> type, VehicleCamera.Adapter<? super T> adapter) {
        Objects.requireNonNull(adapter);
        Source source = (entity, partial) -> local -> adapter.renderLocalToWorld(type.cast(entity), local, partial);
        if (adapters.putIfAbsent(type, source) != null)
            throw new IllegalStateException("Vehicle camera already registered for " + type.getName());
        return () -> adapters.remove(type, source);
    }

    static Source resolve(Class<? extends Entity> vehicle) {
        if (VehicleCamera.class.isAssignableFrom(vehicle))
            return (entity, partial) -> local -> ((VehicleCamera) entity).renderLocalToWorld(local, partial);
        for (Class<?> type = vehicle; type != null; type = type.getSuperclass()) {
            Source source = adapters.get(type);
            if (source != null) return source;
        }
        return immersiveAstra(vehicle);
    }

    private static Source immersiveAstra(Class<?> vehicle) {
        for (Class<?> type = vehicle; type != null; type = type.getSuperclass()) {
            boolean rocket = type.getName().equals("cn.minerealms.ImmersiveAstra.rocket.RocketEntity");
            if (!rocket && !type.getName().equals("cn.minerealms.ImmersiveAstra.hv.HvRocketEntity")) continue;
            try {
                Method transform = type.getMethod("renderLocalToWorld", Vec3.class, float.class);
                if (transform.getReturnType() == Vec3.class)
                    return (entity, partial) -> local -> (Vec3) transform.invoke(entity, local, partial);
            } catch (NoSuchMethodException ignored) {
                // NeoForge RocketRenderer applies attitude() directly to the dispatcher pose.
            }
            if (rocket) {
                try {
                    Method attitude = type.getMethod("attitude");
                    if (attitude.getReturnType() == Quaternionf.class)
                        return (entity, partial) -> rotated(renderOrigin(entity, partial), (Quaternionf) attitude.invoke(entity));
                } catch (NoSuchMethodException ignored) { }
            }
            break;
        }
        throw new IllegalArgumentException("该实体没有船体坐标适配器，可改用 ride");
    }

    // LevelRenderer uses xOld/yOld/zOld, not the xo/yo/zo of Entity.getPosition.
    private static Vec3 renderOrigin(Entity entity, float partial) {
        if (entity.tickCount == 0) return entity.position();
        return new Vec3(entity.xOld, entity.yOld, entity.zOld).lerp(entity.position(), partial);
    }

    static EntityTracking.LocalToWorld rotated(Vec3 origin, Quaternionf rotation) {
        return local -> {
            var v = rotation.transform(new Vector3f((float) local.x, (float) local.y, (float) local.z));
            return origin.add(v.x, v.y, v.z);
        };
    }
}
