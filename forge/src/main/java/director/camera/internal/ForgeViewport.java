package director.camera.internal;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = "director", value = Dist.CLIENT)
public final class ForgeViewport {
    private ForgeViewport() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void applyCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        CameraState.Sample sample = CameraState.forCamera(event.getCamera());
        if (sample != null) {
            event.setYaw(sample.yaw());
            event.setPitch(sample.pitch());
            event.setRoll(sample.roll());
        }
    }
}
