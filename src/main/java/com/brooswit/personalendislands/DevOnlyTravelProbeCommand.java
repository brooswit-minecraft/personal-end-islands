package com.brooswit.personalendislands;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * MINECRAFT-614, John's comment 57645/57646: a nonshipping diagnostic for
 * Tayne's loopback-only Zippy session. Confirms whether the real
 * {@code EntityTravelToDimensionEvent} hook actually fires (and is NOT
 * cancelled) for an unrelated End-ward transfer, by driving the player
 * through the exact same production entry point the fountain handler
 * itself uses -- {@code ServerPlayer#changeDimension(DimensionTransition)}
 * -- rather than hand-constructing the event the way the existing (and
 * currently non-passing under FakePlayer) GameTest does. An ordinary
 * {@code /tp} never calls this method and so can't prove the hook fired.
 *
 * <p>Only registered when the server is started with
 * {@code -Dpersonalendislands.devprobe=true}. A normal build, CI run, or
 * production server never sets that property, so this command does not
 * exist there. Never merge this file to {@code main} -- it lives on the
 * {@code minecraft-614-dev-loopback-probe} branch for this one diagnostic
 * session only.
 */
public final class DevOnlyTravelProbeCommand {

    private static final String ENABLE_PROPERTY = "personalendislands.devprobe";

    private DevOnlyTravelProbeCommand() {
    }

    public static void register(IEventBus modEventBus) {
        if (!Boolean.getBoolean(ENABLE_PROPERTY)) {
            return;
        }
        modEventBus.addListener(DevOnlyTravelProbeCommand::onRegisterCommands);
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("pei_devprobe_end_transfer")
                .requires(source -> source.hasPermission(2))
                .executes(DevOnlyTravelProbeCommand::run));
    }

    private static int run(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(net.minecraft.network.chat.Component.literal(
                    "pei_devprobe_end_transfer must be run by a real connected player, not the console."));
            return 0;
        }

        ServerLevel realEnd = player.serverLevel().getServer().getLevel(Level.END);
        if (realEnd == null) {
            source.sendFailure(net.minecraft.network.chat.Component.literal("Could not load the real End level."));
            return 0;
        }

        // Deliberately the vanilla real-End spawn platform, not any island
        // or fountain location -- the whole point is to be "clear of portal
        // blocks" per John's instruction, so this exercises the production
        // hook with nothing nearby that could legitimately intercept it.
        Vec3 endSpawn = new Vec3(100.5, 49.0, 0.5);
        DimensionTransition probe = new DimensionTransition(
                realEnd, endSpawn, Vec3.ZERO, player.getYRot(), player.getXRot(),
                DimensionTransition.PLAY_PORTAL_SOUND);

        source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                "[pei_devprobe] Calling the real changeDimension hook now (this performs an actual transfer if uncancelled)..."), false);

        net.minecraft.world.entity.Entity result = player.changeDimension(probe);

        if (result == null) {
            source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                    "[pei_devprobe] changeDimension returned null -- the travel event was CANCELLED. "
                            + "This would be a bug for an unrelated transfer with no portal block nearby."), false);
            return 1;
        }

        Level landedIn = result.level();
        boolean reachedRealEnd = landedIn.dimension() == Level.END;
        source.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                "[pei_devprobe] changeDimension returned non-null -- the travel event fired UNCANCELED. "
                        + "Landed in: " + landedIn.dimension().location()
                        + (reachedRealEnd ? " (the real End, as expected)" : " (NOT the real End -- unexpected, investigate)")), false);
        return 1;
    }
}
