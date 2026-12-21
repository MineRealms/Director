package director;

import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.client.server.IntegratedServer;

/** Rechecked at the point of use: a local host can publish to LAN mid-shot. */
public final class DirectorAccess {
    private DirectorAccess() {}

    public static boolean privateServer(MinecraftServer server) {
        return server instanceof IntegratedServer && server.isRunning() && !server.isPublished()
                && server.getPlayerCount()==1;
    }

    public static boolean privateWorld(Minecraft client) {
        return privateServer(client.getSingleplayerServer()) && client.level!=null && client.player!=null
                && client.getConnection()!=null && client.getConnection().getConnection().isMemoryConnection();
    }

    public static void requirePrivate() {
        if(!privateWorld(Minecraft.getInstance()))
            throw new IllegalStateException("仅限未开放局域网的私人单人存档。多人请用 /director live");
    }
}
