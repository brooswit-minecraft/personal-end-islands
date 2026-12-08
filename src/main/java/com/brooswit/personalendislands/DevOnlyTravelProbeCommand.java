package com.brooswit.personalendislands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;

/**
 * MINECRAFT-614, John's comments 57645/57646/57649: a nonshipping
 * diagnostic for Tayne's loopback-only Zippy session. Confirms whether the
 * real {@code EntityTravelToDimensionEvent} hook actually fires (and is
 * NOT cancelled) for an unrelated End-ward transfer, by driving the player
 * through the exact same production entry point the fountain handler
 * itself uses -- {@code ServerPlayer#changeDimension(DimensionTransition)}
 * -- rather than hand-constructing the event the way the existing (and
 * currently non-passing under FakePlayer) GameTest does. An ordinary
 * {@code /tp} never calls this method and so can't prove the hook fired.
 *
 * <p>Comment 57649's corrections from John's source review of the first
 * version of this file:
 * <ul>
 *   <li>{@code RegisterCommandsEvent} fires on the NeoForge game event bus
 *   ({@code NeoForge.EVENT_BUS}), not the mod-loading bus passed into the
 *   mod constructor -- the first version wired it to the wrong bus
 *   entirely, so the command would never have actually registered.</li>
 *   <li>Cancellation must be read directly off the real captured
 *   {@code EntityTravelToDimensionEvent} instance, not inferred from
 *   {@code changeDimension}'s return value. A {@code LOWEST}-priority
 *   capture listener on the same bus records the live event object (after
 *   every other handler, including this mod's own, has already had its
 *   chance to cancel it) so the command reports the event's own
 *   {@link EntityTravelToDimensionEvent#isCanceled()} and
 *   {@link EntityTravelToDimensionEvent#getDimension()} directly.</li>
 * </ul>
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

    /**
     * Set by {@link #captureTravelEvent} just before {@code changeDimension}
     * returns, so {@link #run} can read the event's own final state rather
     * than guessing from the return value. Single-threaded on the server
     * tick thread, so a plain field (no synchronization) is fine here.
     */
    private static EntityTravelToDimensionEvent lastCapturedEvent;

    /**
     * The entity's own dimension at the moment the event fired, captured
     * alongside it -- John's comment 57652: evidence must confirm the
     * source was actually the player's own island clear of an End Portal,
     * not just that the destination happened to be the real End.
     */
    private static ResourceKey<Level> capturedSourceDimension;

    private DevOnlyTravelProbeCommand() {
    }

    public static void register() {
        if (!Boolean.getBoolean(ENABLE_PROPERTY)) {
            return;
        }
        NeoForge.EVENT_BUS.addListener(DevOnlyTravelProbeCommand::onRegisterCommands);
        NeoForge.EVENT_BUS.register(DevOnlyTravelProbeCommand.class);
    }

    /**
     * {@code LOWEST} so this always observes the event strictly after this
     * mod's own {@code PlayerEventHandler#onTravelToDimension} (default/
     * {@code NORMAL} priority) has already run and made its cancellation
     * decision -- this must reflect the real, final state, not a snapshot
     * taken before the mod's own handler even saw the event.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void captureTravelEvent(EntityTravelToDimensionEvent event) {
        lastCapturedEvent = event;
        capturedSourceDimension = event.getEntity().level().dimension();
    }

    /**
     * Same bounding-box-overlap scan {@code PlayerEventHandler} itself uses
     * to detect the fountain's End Portal block (see its {@code
     * isTouchingBlock}/{@code checkInsideBlocks} doc) -- duplicated here
     * rather than exposed from that class, since this file is dev-only and
     * never merged.
     */
    private static boolean isTouchingEndPortal(ServerPlayer player) {
        AABB aabb = player.getBoundingBox();
        BlockPos min = BlockPos.containing(aabb.minX + 1.0E-7, aabb.minY + 1.0E-7, aabb.minZ + 1.0E-7);
        BlockPos max = BlockPos.containing(aabb.maxX - 1.0E-7, aabb.maxY - 1.0E-7, aabb.maxZ - 1.0E-7);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (player.level().getBlockState(pos).is(Blocks.END_PORTAL)) {
                return true;
            }
        }
        return false;
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("pei_devprobe_end_transfer")
                .requires(source -> source.hasPermission(2))
                .executes(DevOnlyTravelProbeCommand::run));
    }

    private static int run(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal(
                    "pei_devprobe_end_transfer must be run by a real connected player, not the console."));
            return 0;
        }

        ResourceKey<Level> sourceDimension = player.level().dimension();
        if (!IslandIds.isIslandDimension(sourceDimension)) {
            source.sendFailure(Component.literal(
                    "[pei_devprobe] Refusing to run: you are not on any island dimension (currently "
                            + sourceDimension.location() + "). This probe must be run from the player's own "
                            + "island -- that's the production precondition for the fountain handler's "
                            + "cancellation logic to apply at all, so running it elsewhere would trivially "
                            + "report uncanceled without actually testing anything."));
            return 0;
        }
        if (!IslandIds.ownerOf(sourceDimension).equals(player.getUUID())) {
            source.sendFailure(Component.literal(
                    "[pei_devprobe] Refusing to run: you are on an island, but not your OWN island. "
                            + "Run this as the island's owner."));
            return 0;
        }
        if (isTouchingEndPortal(player)) {
            source.sendFailure(Component.literal(
                    "[pei_devprobe] Refusing to run: you are standing on/touching an END_PORTAL block right now. "
                            + "Move away from the fountain's portal block first -- this probe is for the "
                            + "UNRELATED-transfer case, which must be tested clear of any portal block."));
            return 0;
        }

        ServerLevel realEnd = player.serverLevel().getServer().getLevel(Level.END);
        if (realEnd == null) {
            source.sendFailure(Component.literal("Could not load the real End level."));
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

        source.sendSuccess(() -> Component.literal(
                "[pei_devprobe] Calling the real changeDimension hook now (this performs an actual transfer if uncancelled)..."), false);

        lastCapturedEvent = null;
        capturedSourceDimension = null;
        Entity result = player.changeDimension(probe);
        EntityTravelToDimensionEvent captured = lastCapturedEvent;
        ResourceKey<Level> recordedSource = capturedSourceDimension;

        if (captured == null) {
            source.sendFailure(Component.literal(
                    "[pei_devprobe] No EntityTravelToDimensionEvent was observed at all -- "
                            + "the capture listener never fired. This itself is unexpected and needs investigation "
                            + "before trusting any other result here."));
            return 0;
        }

        boolean canceled = captured.isCanceled();
        var eventDimension = captured.getDimension();
        boolean sourceMatchesIsland = sourceDimension.equals(recordedSource);
        source.sendSuccess(() -> Component.literal(
                "[pei_devprobe] Real EntityTravelToDimensionEvent captured: isCanceled()="
                        + canceled + ", event target dimension=" + eventDimension.location()
                        + ", recorded source dimension=" + (recordedSource == null ? "null" : recordedSource.location())
                        + (sourceMatchesIsland ? " (matches your own island, as required)"
                                : " (DOES NOT MATCH your own island at precondition-check time -- investigate)")), false);

        if (canceled) {
            source.sendSuccess(() -> Component.literal(
                    "[pei_devprobe] CANCELED -- changeDimension returned "
                            + (result == null ? "null" : "non-null") + ". This would be a bug for an "
                            + "unrelated transfer with no portal block nearby."), false);
            return 1;
        }

        if (result == null) {
            source.sendFailure(Component.literal(
                    "[pei_devprobe] Event reported isCanceled()=false but changeDimension still returned null -- "
                            + "inconsistent, investigate."));
            return 0;
        }

        Level landedIn = result.level();
        boolean reachedRealEnd = landedIn.dimension() == Level.END;
        source.sendSuccess(() -> Component.literal(
                "[pei_devprobe] UNCANCELED, as expected. Landed in: " + landedIn.dimension().location()
                        + (reachedRealEnd ? " (the real End, as expected)" : " (NOT the real End -- unexpected, investigate)")), false);
        return 1;
    }
}
