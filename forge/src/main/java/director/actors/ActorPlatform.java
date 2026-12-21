package director.actors;

import com.mojang.authlib.GameProfile;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

final class ActorPlatform {
    static ServerPlayer performer(ServerLevel level,GameProfile profile) { return new FakePlayer(level,profile); }
    static void add(ClientLevel level,ActorPlayer actor) { level.addPlayer(actor.getId(),actor); }
}
