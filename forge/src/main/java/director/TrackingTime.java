package director;

import net.minecraft.client.Minecraft;

final class TrackingTime {
    private TrackingTime() {}
    static float partial(Minecraft mc) {
        return director.replay.ReplayEngine.renderPartial(mc.getFrameTime());
    }
}
