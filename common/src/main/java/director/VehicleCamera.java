package director;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * A vehicle's render pose for {@code /director track hull}. Implement on the
 * entity, or register an adapter from client setup for an optional integration.
 */
@FunctionalInterface
public interface VehicleCamera {
    /**
     * Map a model-space point (blocks, +Y up, +Z forward) to absolute world
     * coordinates. Use the same rigid pose as the renderer at partialTick.
     * Called several times per sample on the client thread; do not mutate state.
     */
    Vec3 renderLocalToWorld(Vec3 local, float partialTick);

    @FunctionalInterface
    interface Adapter<T extends Entity> {
        Vec3 renderLocalToWorld(T vehicle, Vec3 local, float partialTick);
    }

    interface Registration extends AutoCloseable {
        @Override void close();
    }

    /**
     * Register once per class, without capturing a level or vehicle. A direct
     * implementation wins, then the nearest registered superclass, then IA.
     * Duplicate registrations throw. Closing affects future bindings only.
     */
    static <T extends Entity> Registration register(Class<T> type, Adapter<? super T> adapter) {
        return VehicleCameras.register(type, adapter);
    }
}
