package director;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import director.clock.RecordingClock;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class ClockCommands {
    private ClockCommands() {}

    private static int configure(Studio.Action action) {
        return Studio.attempt(() -> {
            if (Studio.recording()) throw new IllegalStateException("请先结束录制");
            action.run();
        });
    }

    static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        var clock = literal("clock").executes(c -> Studio.attempt(() ->
                Studio.notify("录制时间  " + RecordingClock.mode() + "  ·  auto / fixed / camera")));
        for (var mode : RecordingClock.Mode.values()) {
            clock.then(literal(mode.name().toLowerCase(Locale.ROOT)).executes(c -> configure(() -> {
                RecordingClock.mode(mode);
                Studio.notify("录制时间  " + mode);
            })));
        }
        root.then(clock);
        var track = literal("track").executes(c -> Studio.attempt(() ->
                Studio.notify("实体绑定  " + EntityTracking.description())));
        track.then(literal("targets").executes(c -> Studio.attempt(EntityTracking::targets)));
        track.then(literal("off").executes(c -> configure(() -> {
            EntityTracking.clear();
            Studio.notify("已解除实体绑定");
        })));
        for (var mode : EntityTracking.Mode.values()) {
            track.then(literal(mode.name().toLowerCase(Locale.ROOT))
                    .executes(c -> configure(() -> EntityTracking.bind(mode, null)))
                    .then(literal("self").executes(c -> configure(() ->
                            EntityTracking.bind(mode, Minecraft.getInstance().player.getId()))))
                    .then(argument("id", IntegerArgumentType.integer()).executes(c -> configure(() ->
                            EntityTracking.bind(mode, IntegerArgumentType.getInteger(c,"id"))))));
        }
        root.then(track);
    }
}
