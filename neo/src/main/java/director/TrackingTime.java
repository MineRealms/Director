package director;

import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import director.replay.ReplayEngine;

public final class TrackingTime {
    private TrackingTime() {}
    static float partial(Minecraft mc) {
        return ReplayEngine.renderPartial(mc.getTimer().getGameTimeDeltaPartialTick(true));
    }
    public static DeltaTracker render(DeltaTracker original) {
        return ReplayEngine.playing() ? new ReplayDelta(original) : original;
    }
    private record ReplayDelta(DeltaTracker original) implements DeltaTracker {
        public float getGameTimeDeltaPartialTick(boolean normal) {
            return ReplayEngine.renderPartial(original.getGameTimeDeltaPartialTick(normal));
        }
        public float getGameTimeDeltaTicks() { return original.getGameTimeDeltaTicks(); }
        public float getRealtimeDeltaTicks() { return original.getRealtimeDeltaTicks(); }
    }
}
