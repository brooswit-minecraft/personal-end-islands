package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.IslandIds;
import com.brooswit.personalendislands.ModDataComponents;
import com.brooswit.personalendislands.ModItems;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import com.brooswit.personalendislands.PlayerEventHandler;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * MINECRAFT-616: coverage for {@code TombOfHomePortalItem} and
 * {@code ScrollOfHomePortalItem} that calls the real item {@code use}/
 * {@code onCraftedBy} methods directly (no network right-click packet
 * needed -- same reasoning {@code IslandGameTests} uses for calling
 * production event-handler methods directly).
 *
 * <p>Deliberately scoped to behavior that does NOT require an actually
 * completed cross-dimension hop: {@code ServerPlayer#changeDimension}
 * needs a real client {@code Connection}, which {@code FakePlayer} does
 * not have (the same documented limitation {@code IslandGameTests}' class
 * doc describes). Every test here either triggers a guard that returns
 * before any travel is attempted, or forces a deterministic travel
 * FAILURE by cancelling the internal {@link EntityTravelToDimensionEvent}
 * {@code changeDimension} fires -- never relying on the FakePlayer
 * limitation itself as the source of that failure, and never asserting an
 * actual successful hop (that needs the Zippy playtest's real client/
 * server pair instead).
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class HomePortalItemGameTests {

    private HomePortalItemGameTests() {
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void scrollOnCraftedByBindsCrafterUuidAndDisplayName(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerPlayer crafter = IslandGameTests.newFakePlayer(overworld, "IslandTestScrollCrafter");

        ItemStack stack = new ItemStack(ModItems.SCROLL_OF_HOME_PORTAL.get());
        ModItems.SCROLL_OF_HOME_PORTAL.get().onCraftedBy(stack, overworld, crafter);

        UUID boundCrafter = stack.get(ModDataComponents.HOME_PORTAL_SCROLL_CRAFTER.get());
        if (!crafter.getUUID().equals(boundCrafter)) {
            throw new GameTestAssertException("Crafted scroll was not bound to the crafter's UUID, bound=" + boundCrafter);
        }
        var customName = stack.get(DataComponents.CUSTOM_NAME);
        if (customName == null) {
            throw new GameTestAssertException("Crafted scroll has no custom display name component");
        }
        String expected = "Scroll of " + crafter.getName().getString() + "'s Home Portal";
        if (!expected.equals(customName.getString())) {
            throw new GameTestAssertException("Crafted scroll's display name is '" + customName.getString() + "', expected '" + expected + "'");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void scrollWithNoCrafterDataFailsWithoutConsumingOrTraveling(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerPlayer holder = IslandGameTests.newFakePlayer(overworld, "IslandTestScrollUnbound");

        ItemStack stack = new ItemStack(ModItems.SCROLL_OF_HOME_PORTAL.get());
        holder.setItemInHand(InteractionHand.MAIN_HAND, stack);

        InteractionResultHolder<ItemStack> result = ModItems.SCROLL_OF_HOME_PORTAL.get().use(overworld, holder, InteractionHand.MAIN_HAND);

        if (result.getResult().consumesAction()) {
            throw new GameTestAssertException("An un-crafted (no bound crafter) scroll reported success instead of failing");
        }
        if (result.getObject().getCount() != 1) {
            throw new GameTestAssertException("An un-crafted scroll was consumed despite failing, count=" + result.getObject().getCount());
        }
        if (holder.level() != overworld) {
            throw new GameTestAssertException("An un-crafted scroll attempted travel instead of failing immediately");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void scrollUseOnCraftersOwnIslandRefusesWithoutConsumingOrRetraveling(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        ServerPlayer crafter = IslandGameTests.newFakePlayer(overworld, "IslandTestScrollAlreadyThereCrafter");

        var islandKey = IslandIds.dimensionKey(crafter.getUUID());
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        ServerLevel crafterIsland = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (crafterIsland == null) {
            throw new GameTestAssertException("Could not pre-create the crafter's island for the test");
        }

        // Spawned directly inside the crafter's own island -- no travel
        // needed to set this up, so this guard check itself never touches
        // changeDimension at all.
        ServerPlayer holderAlreadyThere = IslandGameTests.newFakePlayer(crafterIsland, "IslandTestScrollHolderAlreadyThere");

        ItemStack stack = new ItemStack(ModItems.SCROLL_OF_HOME_PORTAL.get());
        ModItems.SCROLL_OF_HOME_PORTAL.get().onCraftedBy(stack, overworld, crafter);
        holderAlreadyThere.setItemInHand(InteractionHand.MAIN_HAND, stack);

        InteractionResultHolder<ItemStack> result = ModItems.SCROLL_OF_HOME_PORTAL.get().use(crafterIsland, holderAlreadyThere, InteractionHand.MAIN_HAND);

        if (result.getResult().consumesAction()) {
            throw new GameTestAssertException("Using the scroll while already on the crafter's island reported success");
        }
        if (result.getObject().getCount() != 1) {
            throw new GameTestAssertException("Scroll was consumed despite the already-there guard refusing it");
        }
        if (holderAlreadyThere.level() != crafterIsland) {
            throw new GameTestAssertException("Already-there guard still attempted a travel");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void tombUseFromOwnIslandWithNoReturnFailsWithoutTraveling(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        UUID ownerId = UUID.randomUUID();
        var islandKey = IslandIds.dimensionKey(ownerId);
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        ServerLevel island = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (island == null) {
            throw new GameTestAssertException("Could not pre-create this player's own island for the test");
        }

        ServerPlayer owner = IslandGameTests.newFakePlayer(island, "IslandTestTombNoReturn", ownerId);
        ItemStack stack = new ItemStack(ModItems.TOMB_OF_HOME_PORTAL.get());
        owner.setItemInHand(InteractionHand.MAIN_HAND, stack);

        InteractionResultHolder<ItemStack> result = ModItems.TOMB_OF_HOME_PORTAL.get().use(island, owner, InteractionHand.MAIN_HAND);

        if (result.getResult().consumesAction()) {
            throw new GameTestAssertException("Using the Tomb on your own island with no recorded return trip reported success");
        }
        if (owner.level() != island) {
            throw new GameTestAssertException("Tomb with no recorded return trip still attempted a travel");
        }

        helper.succeed();
    }

    /**
     * Review-style requirement from the ticket itself: a failed homeward
     * Tomb use must not overwrite a previously recorded return trip.
     * Forces the failure deterministically by cancelling the internal
     * {@code EntityTravelToDimensionEvent} {@code changeDimension} fires
     * for this exact player+island, the same technique the old Nether-
     * portal redirect tests used for the identical FakePlayer limitation.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void tombAwayUseDoesNotOverwriteReturnOnFailedSecondAttempt(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        ServerPlayer player = IslandGameTests.newFakePlayer(overworld, "IslandTestTombNoOverwrite");

        // Pre-create the player's own island and let it commit for a tick
        // first (loadDynamicDimension's own contract: "may not be loaded
        // until the next tick") so the first Tomb use below actually
        // reaches changeDimension instead of ensureIslandLoaded racing its
        // own creation.
        var islandKey = IslandIds.dimensionKey(player.getUUID());
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        ServerLevel island = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (island == null) {
            throw new GameTestAssertException("Could not pre-create this player's own island for the test");
        }

        ItemStack stack = new ItemStack(ModItems.TOMB_OF_HOME_PORTAL.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);

        helper.runAfterDelay(2, () -> {
            // First use: forced to fail via the same cancellation trick --
            // this is the ONLY deterministic way to fail a Tomb-away use in
            // this environment, and it's exactly the case under test
            // (failed travel must not record anything at all).
            boolean[] firstFired = {false};
            Consumer<EntityTravelToDimensionEvent> cancelFirst = event -> {
                if (event.getEntity() == player && event.getDimension().equals(islandKey)) {
                    firstFired[0] = true;
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(cancelFirst);
            InteractionResultHolder<ItemStack> firstResult;
            try {
                firstResult = ModItems.TOMB_OF_HOME_PORTAL.get().use(overworld, player, InteractionHand.MAIN_HAND);
            } finally {
                NeoForge.EVENT_BUS.unregister(cancelFirst);
            }
            if (!firstFired[0]) {
                throw new GameTestAssertException("The cancellable EntityTravelToDimensionEvent did not fire for the first Tomb-away use");
            }
            if (firstResult.getResult().consumesAction()) {
                throw new GameTestAssertException("A cancelled (failed) Tomb-away use reported success");
            }
            if (PlayerEventHandler.resolveTombReturn(player).isPresent()) {
                throw new GameTestAssertException("A failed Tomb-away use recorded a return trip anyway");
            }

            // Second attempt, this time allowed to actually reach
            // changeDimension and fire the SAME cancellable event again --
            // still forced to fail (same FakePlayer limitation would also
            // fail it for real), but from a verifiably DIFFERENT position,
            // so if this one were ever allowed to record a return trip it
            // would be observably different from "nothing recorded".
            player.moveTo(player.getX() + 37.0, player.getY(), player.getZ() + 41.0, player.getYRot(), player.getXRot());
            boolean[] secondFired = {false};
            Consumer<EntityTravelToDimensionEvent> cancelSecond = event -> {
                if (event.getEntity() == player && event.getDimension().equals(islandKey)) {
                    secondFired[0] = true;
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(cancelSecond);
            InteractionResultHolder<ItemStack> secondResult;
            try {
                secondResult = ModItems.TOMB_OF_HOME_PORTAL.get().use(overworld, player, InteractionHand.MAIN_HAND);
            } finally {
                NeoForge.EVENT_BUS.unregister(cancelSecond);
            }
            if (!secondFired[0]) {
                throw new GameTestAssertException("The cancellable EntityTravelToDimensionEvent did not fire for the second Tomb-away use");
            }
            if (secondResult.getResult().consumesAction()) {
                throw new GameTestAssertException("A second cancelled (failed) Tomb-away use reported success");
            }
            if (PlayerEventHandler.resolveTombReturn(player).isPresent()) {
                throw new GameTestAssertException("A second failed Tomb-away use recorded a return trip (there was never a successful one to overwrite, "
                        + "and a failed attempt must never create one either)");
            }

            helper.succeed();
        });
    }
}
