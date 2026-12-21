package director.replay;

import java.lang.reflect.Method;
import net.minecraft.client.multiplayer.ClientLevel;

/** Embeddium normally observes light readiness in ClientPacketListener, which replay bypasses.
 * Notify only the replay level's own tracker. Never forward a tape to the live connection. */
final class ReplayChunks {
    private final Object tracker;
    private final Method added,removed;
    private final int light,all;
    private ReplayChunks(Object tracker,Method added,Method removed,int light,int all) {
        this.tracker=tracker;
        this.added=added;
        this.removed=removed;
        this.light=light;
        this.all=all;
    }

    static ReplayChunks attach(ClientLevel stage) {
        String pkg="me.jellysquid.mods.sodium.client.render.chunk.map.";
        try {
            Class<?> holder=Class.forName(pkg+"ChunkTrackerHolder");
            if(!holder.isInstance(stage)) return null;
            Object tracker=holder.getMethod("get",ClientLevel.class).invoke(null,stage);
            Class<?> status=Class.forName(pkg+"ChunkStatus");
            Class<?> type=tracker.getClass();
            return new ReplayChunks(tracker,type.getMethod("onChunkStatusAdded",int.class,int.class,int.class),
                    type.getMethod("onChunkStatusRemoved",int.class,int.class,int.class),
                    status.getField("FLAG_HAS_LIGHT_DATA").getInt(null),status.getField("FLAG_ALL").getInt(null));
        } catch(ClassNotFoundException absent) { return null; }
        catch(ReflectiveOperationException | LinkageError incompatible) {
            System.err.println("[Director] Cannot attach replay chunk tracker: "+incompatible);
            return null;
        }
    }

    void update(int x,int z,boolean loaded) {
        try {
            (loaded?added:removed).invoke(tracker,x,z,loaded?light:all);
        } catch(ReflectiveOperationException failure) {
            throw new IllegalStateException("回放渲染区块状态更新失败",failure);
        }
    }
}
