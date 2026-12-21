package director.actors;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.level.block.entity.SkullBlockEntity;

/** A client-only player whose pose and clock are controlled by the scene. */
public final class ActorPlayer extends RemotePlayer {
    // A replay seek can reconstruct the same actor many times before a lookup finishes.
    // Callbacks only update their own slot; clearing the cache detaches pending lookups.
    private static final Cache<String, Appearance> PROFILES = CacheBuilder.newBuilder()
            .maximumSize(64).expireAfterAccess(10, TimeUnit.MINUTES).build();

    private static final class Appearance {
        volatile PlayerInfo info;
        Appearance(PlayerInfo info) { this.info = info; }
    }

    public static void clearProfiles() { PROFILES.invalidateAll(); }

    private final Appearance appearance;
    private boolean cloakInitialized;

    public ActorPlayer(ClientLevel level, UUID actorId, String name) {
        super(level, new GameProfile(actorId, name));
        int layers = 0;
        for (PlayerModelPart part : PlayerModelPart.values()) layers |= part.getMask();
        getEntityData().set(DATA_PLAYER_MODE_CUSTOMISATION, (byte) layers);

        // Only borrow the appearance. Never add the actor to the connection's player list.
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            for (PlayerInfo info : connection.getOnlinePlayers()) {
                if (name.equalsIgnoreCase(info.getProfile().getName())) {
                    appearance = new Appearance(info);
                    return;
                }
            }
        }

        // Preserve the supplied case for providers that look up local skin files.
        appearance = PROFILES.asMap().computeIfAbsent(name, ActorPlayer::resolve);
    }

    private static Appearance resolve(String name) {
        // Resolve names through the same services as player heads. PlayerInfo handles
        // skin, model and cape loading, including any installed skin providers.
        var slot = new Appearance(new PlayerInfo(UUIDUtil.createOfflineProfile(name), false));
        SkullBlockEntity.fetchGameProfile(name).thenAcceptAsync(result -> {
            if (result.isEmpty()) return;
            var profile = result.get();
            // The profile cache lowercases unknown names; local skin files can be case-sensitive.
            if (profile.getProperties().isEmpty() && UUIDUtil.createOfflinePlayerUUID(profile.getName()).equals(profile.getId()))
                return;
            slot.info = new PlayerInfo(profile, false);
        }, Minecraft.getInstance());
        return slot;
    }

    @Override protected PlayerInfo getPlayerInfo() { return appearance == null ? null : appearance.info; }

    @Override public PlayerSkin getSkin() {
        try {
            return super.getSkin();
        } catch (CompletionException failedTexture) {
            return DefaultPlayerSkin.get(getUUID());
        }
    }

    // The skin owner's game mode must not hide the actor's body or change its behavior.
    @Override public boolean isSpectator() { return false; }
    @Override public boolean isCreative() { return false; }
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }

    // ClientLevel already advances tickCount. Do not run network interpolation or physics.
    @Override public void tick() {}

    /** Call once per scene tick after setting the previous and current positions. */
    public void animate() {
        oAttackAnim = attackAnim;
        updateSwingTime();

        double dx = getX() - xo, dy = getY() - yo, dz = getZ() - zo;
        boolean cut = Math.abs(dx) > 10 || Math.abs(dy) > 10 || Math.abs(dz) > 10;
        float stride = cut ? 0 : (float) Math.hypot(dx, dz);
        updateWalkAnimation(stride);
        walkDistO = walkDist;
        walkDist += stride * 0.6F;
        oBob = bob;
        bob += (Math.min(0.1F, stride) - bob) * 0.4F;

        // CapeLayer interpolates both endpoints relative to the player's position.
        // On a cut, reset both ends so the cape never trails across the scene.
        boolean reset = !cloakInitialized || cut || Math.abs(xo - xCloak) > 10
                || Math.abs(yo - yCloak) > 10 || Math.abs(zo - zCloak) > 10;
        xCloakO = reset ? xo : xCloak;
        yCloakO = reset ? yo : yCloak;
        zCloakO = reset ? zo : zCloak;
        double follow = cut ? 1 : 0.25;
        xCloak = xCloakO + (getX() - xCloakO) * follow;
        yCloak = yCloakO + (getY() - yCloakO) * follow;
        zCloak = zCloakO + (getZ() - zCloakO) * follow;
        cloakInitialized = true;
    }
}
