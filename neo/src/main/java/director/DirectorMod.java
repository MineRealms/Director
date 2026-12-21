package director;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.*;

import org.lwjgl.glfw.GLFW;

@Mod("director")
public final class DirectorMod {
    @net.neoforged.fml.common.EventBusSubscriber(modid = "director", value = Dist.CLIENT)
    public static final class Keys {
        static final KeyMapping PANEL = key("panel", GLFW.GLFW_KEY_F8);
        static final KeyMapping STOP = key("stop", GLFW.GLFW_KEY_F9);
        static final KeyMapping MARK = key("mark", GLFW.GLFW_KEY_UNKNOWN);

        static KeyMapping key(String id, int key) {
            return new KeyMapping("key.director." + id, InputConstants.Type.KEYSYM, key, "key.categories.director");
        }
        @SubscribeEvent public static void register(RegisterKeyMappingsEvent event) {
            event.register(PANEL);
            event.register(STOP);
            event.register(MARK);
        }
    }

    @net.neoforged.fml.common.EventBusSubscriber(modid = "director", value = Dist.CLIENT)
    public static final class Events {
        @SubscribeEvent public static void commands(RegisterClientCommandsEvent event) {
            Studio.init(ModList.get().isLoaded("kubejs"));
            DirectorCommands.register(event.getDispatcher());
        }
        @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
            director.replay.ReplayEngine.disconnect();
            Studio.disconnect();
        }
        @SubscribeEvent public static void render(RenderFrameEvent.Pre event) {
            Studio.render();
        }
        @SubscribeEvent public static void capture(RenderFrameEvent.Post event) { Studio.afterRender(); }
        @SubscribeEvent public static void tick(ClientTickEvent.Post event) {

            director.actors.ActorStage.clientTick();
            director.replay.ReplayEngine.tick();
            Studio.tick();
            while (Keys.STOP.consumeClick()) Studio.userStop();
            while (Keys.PANEL.consumeClick()) if (Minecraft.getInstance().screen == null) Studio.open();
            while (Keys.MARK.consumeClick()) if (Minecraft.getInstance().screen == null) Studio.attempt(() -> Studio.mark(-1));
        }
    }
}
