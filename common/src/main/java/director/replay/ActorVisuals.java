package director.replay;

import com.mojang.datafixers.util.Pair;
import director.actors.ActorPlayer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;

/** Visual samples for client-only actors. No game actions, entity ticks or packet handlers. */
final class ActorVisuals {
    // Not a legal registry id. Older negative-id entities still use their original type.
    static final String TYPE = "@director:actor/1";
    private static final EquipmentSlot[] SLOTS = { EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD };

    private ActorVisuals() {}

    static void write(FriendlyByteBuf out, ClientLevel level, ActorPlayer player, boolean spawn,
                      Map<Integer, ItemStack[]> equipment) {
        int flags = (player.isShiftKeyDown() ? 1 : 0) | (player.isSprinting() ? 2 : 0)
                | (player.swinging ? 4 : 0) | (player.swingingArm == InteractionHand.OFF_HAND ? 8 : 0)
                | (player.getMainArm() == HumanoidArm.LEFT ? 16 : 0) | (player.onGround() ? 32 : 0);
        out.writeByte(flags);
        out.writeEnum(player.getPose());
        out.writeVarInt(player.swingTime);
        out.writeFloat(player.oAttackAnim).writeFloat(player.attackAnim);

        // A cut can reset the previous pose in the live scene. Do not interpolate a teleport
        // just because the previous tape frame happened to contain the same actor.
        out.writeDouble(player.xOld).writeDouble(player.yOld).writeDouble(player.zOld);
        out.writeFloat(player.yRotO).writeFloat(player.xRotO);
        out.writeFloat(player.yHeadRotO).writeFloat(player.yBodyRotO);
        out.writeFloat(player.walkAnimation.position()).writeFloat(player.walkAnimation.speed(0))
                .writeFloat(player.walkAnimation.speed());
        out.writeFloat(player.walkDistO).writeFloat(player.walkDist);
        out.writeFloat(player.oBob).writeFloat(player.bob);
        out.writeDouble(player.xCloakO).writeDouble(player.yCloakO).writeDouble(player.zCloakO);
        out.writeDouble(player.xCloak).writeDouble(player.yCloak).writeDouble(player.zCloak);

        // Snapshot all six visible slots, including empties. Delta frames include removals
        // and in-place stack edits; never serialize a player's private inventory.
        var saved = equipment.computeIfAbsent(player.getId(), ignored -> new ItemStack[SLOTS.length]);
        var changed = new ArrayList<Pair<EquipmentSlot, ItemStack>>();
        for (int i = 0; i < SLOTS.length; i++) {
            var stack = player.getItemBySlot(SLOTS[i]);
            if (!spawn && saved[i] != null && ItemStack.matches(saved[i], stack)) continue;
            saved[i] = stack.copy();
            changed.add(Pair.of(SLOTS[i], saved[i]));
        }
        out.writeBoolean(!changed.isEmpty());
        if (!changed.isEmpty()) Protocol.write(out, level, new ClientboundSetEquipmentPacket(player.getId(), changed));
    }

    static void read(FriendlyByteBuf in, ClientLevel stage, ActorPlayer player) throws IOException {
        int flags = in.readUnsignedByte();
        player.setShiftKeyDown((flags & 1) != 0);
        if (player.isSprinting() != ((flags & 2) != 0)) player.setSprinting((flags & 2) != 0);
        player.swinging = (flags & 4) != 0;
        player.swingingArm = (flags & 8) != 0 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        player.setMainArm((flags & 16) != 0 ? HumanoidArm.LEFT : HumanoidArm.RIGHT);
        player.setOnGround((flags & 32) != 0);
        player.setPose(in.readEnum(Pose.class));
        player.swingTime = in.readVarInt();
        player.oAttackAnim = in.readFloat(); player.attackAnim = in.readFloat();
        player.xOld = player.xo = in.readDouble();
        player.yOld = player.yo = in.readDouble();
        player.zOld = player.zo = in.readDouble();
        player.yRotO = in.readFloat(); player.xRotO = in.readFloat();
        player.yHeadRotO = in.readFloat(); player.yBodyRotO = in.readFloat();

        // WalkAnimationState.update advances phase by the resulting speed, retaining the old
        // speed for interpolation. Restore the absolute phase even when seeking mid-stride.
        var walk = player.walkAnimation;
        float phase = in.readFloat(), previous = in.readFloat(), current = in.readFloat();
        walk.setSpeed(previous);
        walk.update(phase - walk.position(), 1);
        walk.setSpeed(current);
        player.walkDistO = in.readFloat(); player.walkDist = in.readFloat();
        player.oBob = in.readFloat(); player.bob = in.readFloat();
        player.xCloakO = in.readDouble(); player.yCloakO = in.readDouble(); player.zCloakO = in.readDouble();
        player.xCloak = in.readDouble(); player.yCloak = in.readDouble(); player.zCloak = in.readDouble();

        if (!in.readBoolean()) return;
        if (!(Protocol.read(in, stage) instanceof ClientboundSetEquipmentPacket packet)
                || packet.getEntity() != player.getId() || packet.getSlots().size() > SLOTS.length)
            throw new IOException("演员装备记录无效");
        // Use the packet only as an item codec. Assign visual slots without onEquipItem events.
        var inventory = player.getInventory();
        for (var entry : packet.getSlots()) {
            var stack = entry.getSecond();
            switch (entry.getFirst()) {
                case MAINHAND -> inventory.items.set(inventory.selected, stack);
                case OFFHAND -> inventory.offhand.set(0, stack);
                case FEET, LEGS, CHEST, HEAD -> inventory.armor.set(entry.getFirst().getIndex(), stack);
                default -> throw new IOException("演员装备槽无效");
            }
        }
    }
}
