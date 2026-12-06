package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.IslandGenerator;
import com.brooswit.personalendislands.IslandIds;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import com.brooswit.personalendislands.PlayerEventHandler;
import com.mojang.authlib.GameProfile;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.core.Direction;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.portal.DimensionTransition;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Drives the real production event handlers ({@link PlayerEventHandler}) with
 * {@link net.neoforged.neoforge.common.util.FakePlayer}s, which carry a real
 * (no-op) {@code Connection} -- so, unlike a bare mock, these exercise the
 * actual cross-dimension teleport path ({@code ServerPlayer#changeDimension})
 * end to end, not just this mod's own bookkeeping.
 *
 * <p>What this still cannot cover, and needs a real client/server pair
 * instead: genuine network login (this fires {@code PlayerLoggedInEvent}
 * directly, bypassing the connection handshake), anything rendered, sleeping
 * in a real bed, or a true process-level restart (only an in-process
 * unload/reload of the dynamic dimension is exercised here).
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class IslandGameTests {

    private IslandGameTests() {
    }

    private static ServerPlayer newFakePlayer(ServerLevel level, String name) {
        return newFakePlayer(level, name, UUID.randomUUID());
    }

    private static ServerPlayer newFakePlayer(ServerLevel level, String name, UUID id) {
        return FakePlayerFactory.get(level, new GameProfile(id, name));
    }

    /**
     * Doesn't need a {@link ServerPlayer} or any dimension crossing at all --
     * just a dynamic dimension and a real {@link FinalizeSpawnEvent} -- so,
     * unlike the other tests here, this one actually runs to completion in
     * this environment.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void hostileMobsSuppressedOnIslandButNotInRealEnd(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        ServerLevel vanillaEnd = server.getLevel(Level.END);

        var islandKey = IslandIds.dimensionKey(UUID.randomUUID());
        ServerLevel island = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (island == null) {
            throw new GameTestAssertException("Could not create a throwaway island dimension for this test");
        }

        FinalizeSpawnEvent hostileOnIsland = new FinalizeSpawnEvent(
                new EnderMan(EntityType.ENDERMAN, island), island, 0, 64, 0,
                island.getCurrentDifficultyAt(BlockPos.ZERO), MobSpawnType.NATURAL, null, null);
        NeoForge.EVENT_BUS.post(hostileOnIsland);
        if (!hostileOnIsland.isSpawnCancelled()) {
            throw new GameTestAssertException("A naturally-spawning Enderman on a personal island was not suppressed");
        }

        FinalizeSpawnEvent passiveOnIsland = new FinalizeSpawnEvent(
                new Cow(EntityType.COW, island), island, 0, 64, 0,
                island.getCurrentDifficultyAt(BlockPos.ZERO), MobSpawnType.NATURAL, null, null);
        NeoForge.EVENT_BUS.post(passiveOnIsland);
        if (passiveOnIsland.isSpawnCancelled()) {
            throw new GameTestAssertException("A passive mob (Cow) on a personal island was incorrectly suppressed");
        }

        // Negative control: the same hostile, same spawn type, in the real
        // minecraft:the_end, must NOT be suppressed -- vanilla End spawning
        // stays untouched.
        FinalizeSpawnEvent hostileInRealEnd = new FinalizeSpawnEvent(
                new EnderMan(EntityType.ENDERMAN, vanillaEnd), vanillaEnd, 0, 64, 0,
                vanillaEnd.getCurrentDifficultyAt(BlockPos.ZERO), MobSpawnType.NATURAL, null, null);
        NeoForge.EVENT_BUS.post(hostileInRealEnd);
        if (hostileInRealEnd.isSpawnCancelled()) {
            throw new GameTestAssertException("An Enderman spawning in the real minecraft:the_end was incorrectly suppressed");
        }

        // Slime is MobCategory.MONSTER (vanilla's hostile classification)
        // without extending the Monster class -- an instanceof Monster check
        // would miss it, so this is the regression case for that bug.
        FinalizeSpawnEvent nonMonsterClassHostileOnIsland = new FinalizeSpawnEvent(
                new Slime(EntityType.SLIME, island), island, 0, 64, 0,
                island.getCurrentDifficultyAt(BlockPos.ZERO), MobSpawnType.NATURAL, null, null);
        NeoForge.EVENT_BUS.post(nonMonsterClassHostileOnIsland);
        if (!nonMonsterClassHostileOnIsland.isSpawnCancelled()) {
            throw new GameTestAssertException("A Slime (MobCategory.MONSTER, but not an instanceof Monster) on a personal island was not suppressed");
        }

        // No spawn-type exemptions: a hostile reaching the island via a
        // spawn egg must be suppressed exactly like a natural spawn.
        FinalizeSpawnEvent spawnEggOnIsland = new FinalizeSpawnEvent(
                new EnderMan(EntityType.ENDERMAN, island), island, 0, 64, 0,
                island.getCurrentDifficultyAt(BlockPos.ZERO), MobSpawnType.SPAWN_EGG, null, null);
        NeoForge.EVENT_BUS.post(spawnEggOnIsland);
        if (!spawnEggOnIsland.isSpawnCancelled()) {
            throw new GameTestAssertException("A spawn-egg Enderman on a personal island was not suppressed (no spawn-type exemptions allowed)");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void twoPlayersGetSeparateIslands(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();

        ServerPlayer playerA = newFakePlayer(overworld, "IslandTestA");
        ServerPlayer playerB = newFakePlayer(overworld, "IslandTestB");

        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(playerA));
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(playerB));

        var islandA = playerA.level().dimension();
        var islandB = playerB.level().dimension();

        if (!IslandIds.isIslandDimension(islandA) || !IslandIds.isIslandDimension(islandB)) {
            throw new GameTestAssertException("First join did not land either player on an island dimension: A=" + islandA.location() + " B=" + islandB.location());
        }
        if (islandA.equals(islandB)) {
            throw new GameTestAssertException("Both players ended up on the same island dimension: " + islandA.location());
        }
        if (!IslandIds.ownerOf(islandA).equals(playerA.getUUID()) || !IslandIds.ownerOf(islandB).equals(playerB.getUUID())) {
            throw new GameTestAssertException("Island dimension id does not decode back to its owner's UUID");
        }
        if (server.getLevel(Level.END).getBlockState(IslandGenerator.ORIGIN).is(Blocks.END_STONE)) {
            throw new GameTestAssertException("Island platform leaked into the real minecraft:the_end");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, setupTicks = 1)
    public static void markerSurvivesUnloadAndReload(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        ServerPlayer player = newFakePlayer(overworld, "IslandTestRestart");

        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
        var islandKey = player.level().dimension();
        if (!IslandIds.isIslandDimension(islandKey)) {
            throw new GameTestAssertException("Player was not sent to an island on first join");
        }

        BlockPos markerPos = IslandGenerator.ORIGIN.offset(0, 5, 0);
        ServerLevel island = server.getLevel(islandKey);
        island.setBlockAndUpdate(markerPos, Blocks.GOLD_BLOCK.defaultBlockState());

        boolean unloaded = dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry.from(server)
                .unloadDynamicDimension(islandKey.location(), dev.galacticraft.dynamicdimensions.api.PlayerRemover.DEFAULT);
        if (!unloaded) {
            throw new GameTestAssertException("unloadDynamicDimension returned false for " + islandKey.location());
        }

        helper.startSequence()
                .thenExecuteAfter(2, () -> {
                    NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
                    var reloadedKey = player.level().dimension();
                    if (!reloadedKey.equals(islandKey)) {
                        throw new GameTestAssertException("Reload produced a different dimension id: " + reloadedKey.location() + " vs original " + islandKey.location());
                    }
                    ServerLevel reloadedIsland = server.getLevel(reloadedKey);
                    if (!reloadedIsland.getBlockState(markerPos).is(Blocks.GOLD_BLOCK)) {
                        throw new GameTestAssertException("Marker block did not survive unload/reload at " + markerPos);
                    }
                })
                .thenSucceed();
    }

    /**
     * Regression check for a since-removed {@code tickCount % 10 != 0}
     * throttle on {@code onPlayerTickPost}: a visitor placed directly on a
     * foreign island (no dimension crossing needed -- and so, unlike
     * {@link #visitorIsAdventureOnForeignIslandAndSurvivalOnLeaving}, not
     * subject to the FakePlayer/changeDimension limitation) must be forced
     * to Adventure on the very first tick checked, even when that tick
     * count isn't a multiple of ten. The throttled version of this method
     * would have skipped reconciliation entirely here and failed this
     * assertion.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void visitorModeReconciledOnNonThrottledTick(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();

        UUID ownerId = UUID.randomUUID();
        var islandKey = IslandIds.dimensionKey(ownerId);
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        ServerLevel island = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (island == null) {
            throw new GameTestAssertException("Could not pre-create the owner's island for the test");
        }

        ServerPlayer visitor = newFakePlayer(island, "IslandTestTickThrottleVisitor");
        visitor.setGameMode(GameType.SURVIVAL);
        // Not a multiple of 10 -- the removed throttle would have skipped
        // this tick entirely, leaving the visitor in Survival.
        visitor.tickCount = 3;

        NeoForge.EVENT_BUS.post(new PlayerTickEvent.Post(visitor));

        if (visitor.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
            throw new GameTestAssertException(
                    "Visitor on a foreign island was not forced to Adventure on a non-throttled tick (tickCount=3) -- the 10-tick throttle regressed");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void visitorIsAdventureOnForeignIslandAndSurvivalOnLeaving(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();

        ServerPlayer owner = newFakePlayer(overworld, "IslandTestOwner");
        ServerPlayer visitor = newFakePlayer(overworld, "IslandTestVisitor");

        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(owner));
        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(visitor));

        ServerLevel ownerIsland = (ServerLevel) owner.level();
        visitor.setGameMode(GameType.SURVIVAL);
        visitor.teleportTo(ownerIsland,
                IslandGenerator.ORIGIN.getX() + 0.5, IslandGenerator.ORIGIN.getY() + 1, IslandGenerator.ORIGIN.getZ() + 0.5,
                visitor.getYRot(), visitor.getXRot());

        if (visitor.level() != ownerIsland) {
            throw new GameTestAssertException("Visitor did not actually cross into the owner's island level");
        }

        PlayerEventHandler.onPlayerTickPost(new PlayerTickEvent.Post(visitor));
        if (visitor.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
            throw new GameTestAssertException("Visitor on a foreign island was not forced to Adventure");
        }

        visitor.teleportTo(overworld, 0.5, overworld.getSeaLevel() + 1, 0.5, visitor.getYRot(), visitor.getXRot());
        if (visitor.level() != overworld) {
            throw new GameTestAssertException("Visitor did not actually leave the owner's island level");
        }

        PlayerEventHandler.onPlayerTickPost(new PlayerTickEvent.Post(visitor));
        if (visitor.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) {
            throw new GameTestAssertException("Visitor did not revert to Survival on leaving the foreign island");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainEntryRedirectsButUnrelatedTransferDoesNot(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerPlayer player = newFakePlayer(overworld, "IslandTestFountain");

        NeoForge.EVENT_BUS.post(new PlayerEvent.PlayerLoggedInEvent(player));
        ServerLevel island = (ServerLevel) player.level();

        // Case 1: standing well away from the fountain -- an unrelated End-ward
        // transfer (e.g. a command) must travel normally, not be redirected.
        EntityTravelToDimensionEvent unrelated = new EntityTravelToDimensionEvent(player, Level.END);
        NeoForge.EVENT_BUS.post(unrelated);
        if (unrelated.isCanceled()) {
            throw new GameTestAssertException("An unrelated End-ward transfer away from the fountain was redirected home");
        }

        // Case 2: find an actual END_PORTAL block placed by the exit fountain
        // and stand exactly on it -- this must be redirected home, not sent
        // to the real End.
        BlockPos portalBlock = null;
        BlockPos center = IslandGenerator.EXIT_FOUNTAIN_LOCATION;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-3, -1, -3), center.offset(3, 1, 3))) {
            if (island.getBlockState(pos).is(Blocks.END_PORTAL)) {
                portalBlock = pos.immutable();
                break;
            }
        }
        if (portalBlock == null) {
            throw new GameTestAssertException("Could not find any END_PORTAL block near the generated exit fountain at " + center);
        }

        player.teleportTo(island, portalBlock.getX() + 0.5, portalBlock.getY(), portalBlock.getZ() + 0.5, player.getYRot(), player.getXRot());

        EntityTravelToDimensionEvent realEntry = new EntityTravelToDimensionEvent(player, Level.END);
        NeoForge.EVENT_BUS.post(realEntry);
        if (!realEntry.isCanceled()) {
            throw new GameTestAssertException("Standing on the fountain's END_PORTAL block was not intercepted");
        }
        if (player.level().dimension() != Level.OVERWORLD) {
            throw new GameTestAssertException("Fountain entry did not route the player to the Overworld, landed in " + player.level().dimension().location());
        }

        helper.succeed();
    }

    /**
     * Same FakePlayer/changeDimension limitation as the other cross-dimension
     * tests in this fixture (see the class doc) -- {@code onPlayerTickPre}
     * itself calls {@code changeDimension} to perform the redirect, which
     * still needs a real client connection. This drives the production
     * method directly (not via the event bus, since it's a tick listener,
     * not an event listener) with a real {@code PlayerTickEvent.Pre}.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void netherPortalInOverworldTargetsOwnIsland(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        if (overworld.dimension() != Level.OVERWORLD) {
            throw new GameTestAssertException("Diagnostic: helper.getLevel().dimension() is " + overworld.dimension().location() + ", not minecraft:overworld");
        }
        ServerPlayer player = newFakePlayer(overworld, "IslandTestNetherPortal");

        var islandKey = IslandIds.dimensionKey(player.getUUID());
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        ServerLevel island = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (island == null) {
            throw new GameTestAssertException("Could not pre-create this player's island for the test");
        }

        BlockPos portalPos = overworld.getSharedSpawnPos().above(5);
        overworld.setBlock(portalPos, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        // ServerPlayer#teleportTo's same-level branch delegates straight to
        // connection.teleport(...), which is a no-op on FakePlayer's fake
        // connection -- it never actually moves the entity. moveTo sets the
        // position fields directly, independent of any connection.
        player.moveTo(portalPos.getX() + 0.5, portalPos.getY(), portalPos.getZ() + 0.5, player.getYRot(), player.getXRot());
        if (player.level() != overworld) {
            throw new GameTestAssertException("Setup failed: player did not end up in the Overworld test level");
        }
        if (!PlayerEventHandler.isTouchingBlock(player, Blocks.NETHER_PORTAL)) {
            throw new GameTestAssertException("Setup failed: player is not actually positioned on the NETHER_PORTAL block");
        }

        // loadDynamicDimension's own contract: "the dimension may not be
        // loaded until the next tick" -- server.getLevel(islandKey) (what
        // ensureIslandLoaded uses to detect an existing island) can still
        // be null on the very same tick the island was created, which would
        // make ensureIslandLoaded attempt a second, conflicting
        // loadDynamicDimension call for the same id. Waiting a couple of
        // ticks lets the first creation actually commit first, matching how
        // a real, already-existing island behaves in production.
        //
        // runAfterDelay, not startSequence/thenExecuteAfter: GameTestSequence's
        // own tick processing only catches GameTestAssertException, not a
        // generic RuntimeException -- and unlike the other events posted in
        // this fixture, PlayerTickEvent dispatch does not itself catch a
        // listener's exception, so the known changeDimension NPE escaped a
        // sequence lambda uncaught and crashed the whole GameTestServer
        // process (confirmed -- it did). GameTestInfo's own runAtTickTime
        // path (which this calls into) catches any Exception, same as a
        // test's own un-sequenced body.
        helper.runAfterDelay(2, () -> {
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player));
            if (!player.level().dimension().equals(islandKey)) {
                throw new GameTestAssertException("Player was not redirected to their own island, landed in " + player.level().dimension().location());
            }
            helper.succeed();
        });
    }

    /**
     * Doesn't need a dimension crossing to succeed: checks the real
     * side effect of the redirect being attempted (the island dimension
     * getting created by {@code ensureIslandLoaded}, which runs before the
     * {@code changeDimension} call that needs a real client) rather than
     * the crossing itself, so this actually completes for both the Y &gt;= 0
     * case and the Y &lt; 0 case, including the frame-spanning-0 case where
     * only the player's own feet position (not the portal block's) decides
     * the outcome. The negative-Y case could technically be asserted with
     * no try/catch at all (the guard returns before touching anything), but
     * both branches are treated the same here for a uniform test.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void netherPortalYBoundaryDecidesRedirect(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        // X/Z unique to this test's own structure placement, so these don't
        // collide with another test's blocks elsewhere in the same shared
        // Overworld -- Y stays the real, literal world height, since that's
        // exactly what's under test here, not a structure-relative offset.
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        int x = origin.getX();
        int z = origin.getZ();

        YBoundaryCase negative = triggerYBoundary(overworld, "IslandTestYNegative", new BlockPos(x, -10, z), false);
        YBoundaryCase zero = triggerYBoundary(overworld, "IslandTestYZero", new BlockPos(x, 0, z + 10), true);
        YBoundaryCase positive = triggerYBoundary(overworld, "IslandTestYPositive", new BlockPos(x, 64, z + 20), true);

        // A single frame spanning Y=0 (blocks at -1 and 1, i.e. the frame's
        // interior straddles the boundary): the player's own feet position
        // is what decides this, not any property of the portal block.
        BlockPos frameLow = new BlockPos(x, -1, z + 30);
        BlockPos frameHigh = frameLow.above(2);
        overworld.setBlock(frameLow, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(frameHigh, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        YBoundaryCase below = triggerYBoundary(overworld, "IslandTestFrameBelow", frameLow, false);
        YBoundaryCase above = triggerYBoundary(overworld, "IslandTestFrameAbove", frameHigh, true);

        // loadDynamicDimension's own contract ("the dimension may not be
        // loaded until the next tick", also relied on by
        // netherPortalInOverworldTargetsOwnIsland below) means a successful
        // attempt's island is not guaranteed visible via server.getLevel()
        // on the very same tick it was triggered -- checking immediately
        // (as a prior version of this test did) is a timing-dependent flake,
        // not a real per-case difference. Triggering all five cases first,
        // then checking all five after a shared delay, gives every attempt
        // the same tick to commit before any assertion runs.
        helper.runAfterDelay(2, () -> {
            assertIslandCreated(server, negative);
            assertIslandCreated(server, zero);
            assertIslandCreated(server, positive);
            assertIslandCreated(server, below);
            assertIslandCreated(server, above);
            helper.succeed();
        });
    }

    private record YBoundaryCase(String name, ServerPlayer player, int portalY, boolean expectIslandCreated) {
    }

    private static YBoundaryCase triggerYBoundary(ServerLevel overworld, String name, BlockPos portalPos, boolean expectIslandCreated) {
        ServerPlayer player = newFakePlayer(overworld, name);
        if (!overworld.getBlockState(portalPos).is(Blocks.NETHER_PORTAL)) {
            overworld.setBlock(portalPos, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        }
        player.moveTo(portalPos.getX() + 0.5, portalPos.getY(), portalPos.getZ() + 0.5, player.getYRot(), player.getXRot());

        try {
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player));
        } catch (RuntimeException expectedForY0OrAboveOnly) {
            // changeDimension needs a real client connection (see class
            // doc) -- expected only when the Y guard actually let the
            // redirect attempt proceed, i.e. when expectIslandCreated.
        }
        return new YBoundaryCase(name, player, portalPos.getY(), expectIslandCreated);
    }

    private static void assertIslandCreated(MinecraftServer server, YBoundaryCase boundaryCase) {
        var islandKey = IslandIds.dimensionKey(boundaryCase.player().getUUID());
        boolean islandCreated = server.getLevel(islandKey) != null;
        if (islandCreated != boundaryCase.expectIslandCreated()) {
            throw new GameTestAssertException(
                    boundaryCase.name() + " at y=" + boundaryCase.portalY() + ": expected island-creation attempt="
                            + boundaryCase.expectIslandCreated() + " but got " + islandCreated);
        }
    }

    /**
     * No dimension crossing needed at all -- resolveFountainExit is a pure
     * decision function, so this exercises the real production method
     * directly against real block state and real persisted player data.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitPrefersLatestLitPortalOverBedAndArrivesOutsideIt(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestFountainPriority");

        BlockPos bedFoot = origin.offset(0, 0, 0);
        placeBed(overworld, bedFoot, Direction.NORTH);
        player.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);

        BlockPos earlierPortal = origin.offset(10, 0, 0);
        placePortalWithSafeFloorAllSides(overworld, earlierPortal);
        PlayerEventHandler.rememberLastPortal(player, earlierPortal);

        BlockPos latestPortal = origin.offset(20, 0, 0);
        placePortalWithSafeFloorAllSides(overworld, latestPortal);
        PlayerEventHandler.rememberLastPortal(player, latestPortal);

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(player);
        if (dt.newLevel() != overworld) {
            throw new GameTestAssertException("Fountain exit did not target the Overworld");
        }
        BlockPos landed = BlockPos.containing(dt.pos());
        if (overworld.getBlockState(landed).is(Blocks.NETHER_PORTAL)) {
            throw new GameTestAssertException("Fountain exit landed inside the portal block itself -- would bounce straight back");
        }
        if (landed.distManhattan(earlierPortal) < landed.distManhattan(latestPortal)) {
            throw new GameTestAssertException("Fountain exit used the earlier portal, not the latest one");
        }
        if (landed.distManhattan(latestPortal) > 2) {
            throw new GameTestAssertException("Fountain exit did not land near the latest portal at all, landed at " + landed);
        }

        // Per-player isolation: a second player's own, different latest
        // portal must resolve independently, unaffected by the first.
        ServerPlayer otherPlayer = newFakePlayer(overworld, "IslandTestFountainPriorityOther");
        BlockPos otherPortal = origin.offset(30, 0, 0);
        placePortalWithSafeFloorAllSides(overworld, otherPortal);
        PlayerEventHandler.rememberLastPortal(otherPlayer, otherPortal);
        BlockPos otherLanded = BlockPos.containing(PlayerEventHandler.resolveFountainExit(otherPlayer).pos());
        if (otherLanded.distManhattan(otherPortal) > 2) {
            throw new GameTestAssertException("Second player's fountain exit was not near their own portal, landed at " + otherLanded);
        }
        if (otherLanded.distManhattan(latestPortal) < otherLanded.distManhattan(otherPortal)) {
            throw new GameTestAssertException("Second player's fountain exit leaked the first player's portal");
        }

        helper.succeed();
    }

    /**
     * Solid ground under every horizontal neighbor, so any checked side is
     * a safe landing spot.
     *
     * <p>Review follow-up (Jira comment 57372, CI run
     * 47564700646/job/145813707538): "empty" GameTest templates run over
     * real underlying Overworld terrain, not a cleared box -- a caller
     * placing a portal far from a test's own origin (e.g. 30 blocks out)
     * can land its neighbor cells on top of whatever real terrain already
     * occupies that world position. The floor-only version of this helper
     * guaranteed solid ground below each neighbor but did not guarantee
     * the standing space itself was clear, so a real overhang/leaf/stone
     * block already present there could still make that side an invalid
     * landing spot depending on the test structure's actual absolute world
     * position that run -- a test-fixture gap, not a production routing
     * bug. Explicitly clearing two blocks of headroom at each neighbor
     * makes every checked side unconditionally safe regardless of
     * pre-existing real terrain.
     */
    private static void placePortalWithSafeFloorAllSides(ServerLevel level, BlockPos portalPos) {
        level.setBlock(portalPos, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = portalPos.relative(direction);
            level.setBlock(neighbor.below(), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(neighbor, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(neighbor.above(), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /**
     * Review finding (Jira 57297): a prior version of {@code
     * standingBoundingBox} was hardcoded as +0.3/+0.7 (0.4 blocks wide)
     * instead of the real player standing width (0.6). No single stock
     * block's collision shape can isolate that exact 0.1-wide margin to
     * exercise the bug through world collision (every shape thin enough to
     * sit in it, like an open trapdoor or a lever, is itself narrower than
     * the margin and falls short of it; anything wide enough to reach the
     * margin already overlaps the center too, and so would already have
     * been rejected by the old box as well) -- so this pins the box's
     * exact bounds directly instead.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitStandingBoxMatchesRealPlayerDimensions(GameTestHelper helper) {
        BlockPos feet = new BlockPos(5, 70, -3);
        AABB box = PlayerEventHandler.standingBoundingBox(feet);

        double width = Player.STANDING_DIMENSIONS.width();
        double height = Player.STANDING_DIMENSIONS.height();
        double halfWidth = width / 2.0;
        double expectedMinX = feet.getX() + 0.5 - halfWidth;
        double expectedMaxX = feet.getX() + 0.5 + halfWidth;
        double expectedMinZ = feet.getZ() + 0.5 - halfWidth;
        double expectedMaxZ = feet.getZ() + 0.5 + halfWidth;

        if (Math.abs(box.getXsize() - width) > 1.0E-6 || Math.abs(box.getZsize() - width) > 1.0E-6) {
            throw new GameTestAssertException(
                    "Fountain exit standing box is " + box.getXsize() + " x " + box.getZsize()
                            + " wide, not the real player width " + width + " -- box was " + box);
        }
        if (Math.abs(box.getYsize() - height) > 1.0E-6) {
            throw new GameTestAssertException("Fountain exit standing box height is " + box.getYsize() + ", not the real player height " + height);
        }
        if (Math.abs(box.minX - expectedMinX) > 1.0E-6 || Math.abs(box.maxX - expectedMaxX) > 1.0E-6
                || Math.abs(box.minZ - expectedMinZ) > 1.0E-6 || Math.abs(box.maxZ - expectedMaxZ) > 1.0E-6) {
            throw new GameTestAssertException("Fountain exit standing box is not centered on the candidate block: " + box);
        }
        if (Math.abs(box.minY - feet.getY()) > 1.0E-6) {
            throw new GameTestAssertException("Fountain exit standing box does not start at the candidate's feet Y: " + box);
        }

        helper.succeed();
    }

    /**
     * Review finding (Jira 57305): persistence across a restart was never
     * actually exercised -- every other fountain test reuses the same live
     * {@code ServerPlayer} object for the whole test. The class doc's own
     * reasoning for storing this under {@link Player#PERSISTED_NBT_TAG}
     * (survives a save/load cycle, unlike an in-memory map) is only true
     * if that NBT subtree actually round-trips onto a brand-new player
     * entity -- so this captures exactly that subtree from one player,
     * applies it to a second, unrelated player object with the same
     * UUID (standing in for the same player reconnecting after a real
     * restart), and checks the remembered portal is still there.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainLastPortalSurvivesSimulatedRestart(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        UUID playerId = UUID.randomUUID();

        ServerPlayer beforeRestart = newFakePlayer(overworld, "IslandTestRestartPortalBefore", playerId);
        BlockPos portal = origin.offset(0, 0, 100);
        placePortalWithSafeFloorAllSides(overworld, portal);
        PlayerEventHandler.rememberLastPortal(beforeRestart, portal);

        CompoundTag persistedAcrossRestart = beforeRestart.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).copy();

        ServerPlayer afterRestart = newFakePlayer(overworld, "IslandTestRestartPortalAfter", playerId);
        afterRestart.getPersistentData().put(Player.PERSISTED_NBT_TAG, persistedAcrossRestart);

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(afterRestart);
        BlockPos landed = BlockPos.containing(dt.pos());
        if (landed.distManhattan(portal) > 2) {
            throw new GameTestAssertException(
                    "Remembered portal did not survive a simulated restart (persisted NBT reapplied to a new player entity, same UUID), landed at " + landed);
        }

        helper.succeed();
    }

    /**
     * Review finding (Jira 57305): a Y&lt;0 entry or a failed (Y&gt;=0 but
     * exception-throwing, per the class doc's FakePlayer limitation) entry
     * attempt must leave the previously saved return portal exactly as it
     * was -- never asserted anywhere else in this fixture, which only
     * checks the NEW attempt's own effect, not that an OLDER saved value
     * survives an attempt that should not touch it.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainLastPortalNotOverwrittenByYBelowZeroOrFailedEntry(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestPortalNonOverwrite");

        BlockPos originalPortal = origin.offset(0, 0, 110);
        placePortalWithSafeFloorAllSides(overworld, originalPortal);
        PlayerEventHandler.rememberLastPortal(player, originalPortal);

        // Literal world Y (not origin-relative), same convention as
        // netherPortalYBoundaryDecidesRedirect -- below the real Y=0
        // boundary the guard returns before ever reaching
        // rememberLastPortal, so the ORIGINAL saved portal must be exactly
        // what is still used.
        BlockPos belowZeroPortal = new BlockPos(origin.getX(), -10, origin.getZ() + 200);
        overworld.setBlock(belowZeroPortal, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        player.moveTo(belowZeroPortal.getX() + 0.5, belowZeroPortal.getY(), belowZeroPortal.getZ() + 0.5, player.getYRot(), player.getXRot());
        try {
            NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player));
        } catch (RuntimeException unexpectedForYBelowZero) {
            throw new GameTestAssertException(
                    "A Y<0 portal entry should return before attempting a redirect at all: " + unexpectedForYBelowZero);
        }
        BlockPos landedAfterBelowZero = BlockPos.containing(PlayerEventHandler.resolveFountainExit(player).pos());
        if (landedAfterBelowZero.distManhattan(originalPortal) > 2) {
            throw new GameTestAssertException("A Y<0 portal entry overwrote the saved return portal, landed at " + landedAfterBelowZero);
        }

        // A Y>=0 attempt at a DIFFERENT portal that fails (the known
        // FakePlayer/changeDimension limitation) must also leave the
        // original saved portal alone: rememberLastPortal only runs after
        // changeDimension returns non-null, so the thrown exception here
        // means it never ran. Pre-create this player's own island and let
        // it commit for a tick first (loadDynamicDimension's own contract
        // -- see netherPortalInOverworldTargetsOwnIsland above) so the
        // redirect actually reaches changeDimension and hits that
        // documented limitation, instead of ensureIslandLoaded silently
        // returning null on a same-tick, not-yet-committed first-ever
        // island and short-circuiting before any redirect is attempted.
        var islandKey = IslandIds.dimensionKey(player.getUUID());
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        ServerLevel island = DynamicDimensionRegistry.from(server)
                .loadDynamicDimension(islandKey.location(), vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
        if (island == null) {
            throw new GameTestAssertException("Could not pre-create this player's island for the test");
        }

        // Literal world Y=0 (not origin-relative): origin.getY() here is
        // the GameTest structure's own placement height, which is NOT
        // guaranteed to be >= 0 (observed around -60 in this environment)
        // -- origin.offset(_, 0, _) would silently retrigger the SAME Y<0
        // guard as belowZeroPortal above instead of exercising this
        // sub-case at all, exactly as it did before this fix (the guard
        // returned early, no exception, and the "must throw" assertion
        // below caught that as a failure).
        BlockPos failedEntryPortal = new BlockPos(origin.getX() + 20, 0, origin.getZ() + 110);
        placePortalWithSafeFloorAllSides(overworld, failedEntryPortal);
        player.moveTo(failedEntryPortal.getX() + 0.5, failedEntryPortal.getY(), failedEntryPortal.getZ() + 0.5, player.getYRot(), player.getXRot());
        // Harness-independent proof this attempt actually reaches the real
        // redirect branch (past the Y guard and the touching-block check),
        // rather than relying on the FakePlayer/changeDimension exception
        // itself as that proof -- which is exactly what silently didn't
        // happen before this method's Y-coordinate fix above.
        if (!PlayerEventHandler.isTouchingBlock(player, Blocks.NETHER_PORTAL) || player.getY() < 0) {
            throw new GameTestAssertException("Setup failed: player is not actually touching a Y>=0 NETHER_PORTAL block");
        }

        helper.runAfterDelay(2, () -> {
            // Review finding (Jira 57312): accepting either outcome (as a
            // prior version of this test did) can pass without ever
            // exercising the failure path at all. Force a deterministic
            // failure instead of relying on the FakePlayer/changeDimension
            // transport limitation: ServerPlayer#changeDimension itself
            // fires a cancellable EntityTravelToDimensionEvent (via
            // NeoForge's own CommonHooks.onTravelToDimension) and returns
            // null immediately if cancelled -- BEFORE any of the
            // problematic network code runs. A temporary listener scoped
            // to this exact player+island cancels it and proves it
            // actually fired, so this can't pass by coincidentally taking
            // whichever branch the harness happens to support.
            boolean[] fired = {false};
            Consumer<EntityTravelToDimensionEvent> cancelThisEntry = event -> {
                if (event.getEntity() == player && event.getDimension().equals(islandKey)) {
                    fired[0] = true;
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(cancelThisEntry);
            try {
                NeoForge.EVENT_BUS.post(new PlayerTickEvent.Pre(player));
            } finally {
                NeoForge.EVENT_BUS.unregister(cancelThisEntry);
            }

            if (!fired[0]) {
                throw new GameTestAssertException(
                        "The cancellable EntityTravelToDimensionEvent ServerPlayer#changeDimension fires internally did not fire for this Y>=0 entry -- the redirect never actually reached changeDimension");
            }
            if (player.level().dimension() != Level.OVERWORLD) {
                throw new GameTestAssertException("Player left the Overworld despite this entry being cancelled");
            }
            BlockPos landed = BlockPos.containing(PlayerEventHandler.resolveFountainExit(player).pos());
            if (landed.distManhattan(originalPortal) > 2) {
                throw new GameTestAssertException("A cancelled (failed) Y>=0 portal entry overwrote the saved return portal, landed at " + landed);
            }
            helper.succeed();
        });
    }

    /**
     * Review finding (Jira 57290): the prior feet/head-occupancy-only check
     * would wrongly accept a side with no floor (a fall) or with lava/fire
     * at feet, head, or floor. Covers skipping past a hazardous first side
     * to a safe alternate, and falling back to the bed when every side is
     * unsafe.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitSkipsHazardousSideForSafeAlternateThenFallsBackWhenNoneSafe(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);

        // Direction.Plane.HORIZONTAL checks NORTH first, then EAST -- make
        // the NORTH side a lava-floored drop (no solid, non-hazardous
        // floor) and leave EAST as the only genuinely safe side.
        ServerPlayer hazardPlayer = newFakePlayer(overworld, "IslandTestFountainHazardSide");
        BlockPos hazardPortal = origin.offset(0, 0, 60);
        overworld.setBlock(hazardPortal, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(hazardPortal.north().below(), Blocks.LAVA.defaultBlockState(), 2);
        overworld.setBlock(hazardPortal.east().below(), Blocks.STONE.defaultBlockState(), 2);
        PlayerEventHandler.rememberLastPortal(hazardPlayer, hazardPortal);

        DimensionTransition withHazard = PlayerEventHandler.resolveFountainExit(hazardPlayer);
        BlockPos landedWithHazard = BlockPos.containing(withHazard.pos());
        if (!landedWithHazard.equals(hazardPortal.east())) {
            throw new GameTestAssertException(
                    "Fountain exit did not skip the hazardous (lava-floored) NORTH side for the safe EAST alternate, landed at " + landedWithHazard);
        }

        // No side has a floor at all -- must fall back to the bed, not an
        // unsafe side (and not stay stuck).
        ServerPlayer noSafeSidePlayer = newFakePlayer(overworld, "IslandTestFountainNoSafeSide");
        BlockPos bedFoot = origin.offset(0, 0, 70);
        placeBed(overworld, bedFoot, Direction.NORTH);
        noSafeSidePlayer.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);
        BlockPos noFloorPortal = origin.offset(10, 0, 70);
        overworld.setBlock(noFloorPortal, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        // The "empty" template's own floor is otherwise solid under every
        // position in its footprint (that ambient floor is exactly what
        // makes earlierPortal/latestPortal/otherPortal above safe without
        // any explicit floor placement) -- carve it away under all four
        // neighbors so none of them is actually safe here.
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            overworld.setBlock(noFloorPortal.relative(direction).below(), Blocks.AIR.defaultBlockState(), 2);
        }
        PlayerEventHandler.rememberLastPortal(noSafeSidePlayer, noFloorPortal);

        DimensionTransition withNoSafeSide = PlayerEventHandler.resolveFountainExit(noSafeSidePlayer);
        BlockPos landedWithNoSafeSide = BlockPos.containing(withNoSafeSide.pos());
        if (landedWithNoSafeSide.distManhattan(bedFoot) > 2) {
            throw new GameTestAssertException(
                    "Portal with no safe side did not fall back to the bed, landed at " + landedWithNoSafeSide);
        }

        // NORTH side's "floor" is a fence: its real collision shape is 1.5
        // blocks tall, protruding half a block above the block boundary
        // and into the candidate standing position itself -- a
        // floor.blocksMotion()-only check has no way to see that, since
        // the fence lives at the floor position, not at the candidate
        // (feet) position being tested. A real collision check against the
        // player's own box is what actually catches this.
        ServerPlayer fencePlayer = newFakePlayer(overworld, "IslandTestFountainFenceProtrudesIntoFeet");
        BlockPos fencePortal = origin.offset(0, 0, 80);
        overworld.setBlock(fencePortal, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(fencePortal.north().below(), Blocks.OAK_FENCE.defaultBlockState(), 2);
        overworld.setBlock(fencePortal.east().below(), Blocks.STONE.defaultBlockState(), 2);
        PlayerEventHandler.rememberLastPortal(fencePlayer, fencePortal);

        DimensionTransition withFence = PlayerEventHandler.resolveFountainExit(fencePlayer);
        BlockPos landedWithFence = BlockPos.containing(withFence.pos());
        if (!landedWithFence.equals(fencePortal.east())) {
            throw new GameTestAssertException(
                    "Fountain exit did not skip the fence-protruding NORTH side for the safe EAST alternate, landed at " + landedWithFence);
        }

        // NORTH side's feet position is clear, but its head position is a
        // second NETHER_PORTAL block (an irregular/taller frame) -- must
        // not be treated as "outside the portal" just because feet-level
        // occupancy alone looks clear.
        ServerPlayer tallPortalPlayer = newFakePlayer(overworld, "IslandTestFountainPortalAtHeadHeight");
        BlockPos tallPortal = origin.offset(0, 0, 90);
        overworld.setBlock(tallPortal, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(tallPortal.north().above(), Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(tallPortal.north().below(), Blocks.STONE.defaultBlockState(), 2);
        overworld.setBlock(tallPortal.east().below(), Blocks.STONE.defaultBlockState(), 2);
        PlayerEventHandler.rememberLastPortal(tallPortalPlayer, tallPortal);

        DimensionTransition withTallPortal = PlayerEventHandler.resolveFountainExit(tallPortalPlayer);
        BlockPos landedWithTallPortal = BlockPos.containing(withTallPortal.pos());
        if (!landedWithTallPortal.equals(tallPortal.east())) {
            throw new GameTestAssertException(
                    "Fountain exit did not skip the NORTH side whose head overlaps a portal block for the safe EAST alternate, landed at " + landedWithTallPortal);
        }

        helper.succeed();
    }

    /** FOOT at {@code footPos}, HEAD one block further in {@code facing} -- the shape a real bed needs to be valid. */
    private static void placeBed(ServerLevel level, BlockPos footPos, Direction facing) {
        level.setBlock(footPos, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, BedPart.FOOT), 2);
        level.setBlock(footPos.relative(facing), Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, BedPart.HEAD), 2);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitFallsBackToBedThenSpawnWhenPortalGone(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);

        // Case 1: a remembered portal position whose block is no longer
        // NETHER_PORTAL (extinguished/broken/never actually lit) -- with a
        // valid bed set, must fall back to the bed, not stay stuck.
        ServerPlayer playerWithBed = newFakePlayer(overworld, "IslandTestFountainBedFallback");
        BlockPos bedFoot = origin.offset(0, 0, 40);
        placeBed(overworld, bedFoot, Direction.NORTH);
        playerWithBed.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);
        BlockPos extinguishedPortal = origin.offset(10, 0, 40);
        PlayerEventHandler.rememberLastPortal(playerWithBed, extinguishedPortal);
        if (overworld.getBlockState(extinguishedPortal).is(Blocks.NETHER_PORTAL)) {
            throw new GameTestAssertException("Setup failed: extinguishedPortal should not actually be a portal block");
        }

        DimensionTransition withBed = PlayerEventHandler.resolveFountainExit(playerWithBed);
        BlockPos landedWithBed = BlockPos.containing(withBed.pos());
        if (landedWithBed.distManhattan(bedFoot) > 2) {
            throw new GameTestAssertException("Missing portal did not fall back to the valid bed, landed at " + landedWithBed);
        }

        // Case 2: no remembered portal and no valid respawn point at all --
        // must fall back to Overworld world spawn.
        ServerPlayer playerWithNeither = newFakePlayer(overworld, "IslandTestFountainSpawnFallback");
        DimensionTransition withNeither = PlayerEventHandler.resolveFountainExit(playerWithNeither);
        if (withNeither.newLevel() != overworld) {
            throw new GameTestAssertException("Spawn fallback did not target the Overworld");
        }
        // Horizontal position only: Entity#adjustSpawnLocation (what the
        // production fallback actually goes through) re-derives X/Z from
        // the level's own getSharedSpawnPos() but re-snaps Y to that
        // column's heightmap -- in this GameTest level there's no real
        // terrain under the spawn column, so Y legitimately lands near the
        // world's bottom instead of near getSharedSpawnPos()'s stored Y.
        // That's an artifact of the void test level, not a wrong fallback;
        // comparing all three axes would fail a correct result here.
        BlockPos landedWithNeither = BlockPos.containing(withNeither.pos());
        BlockPos spawnPos = overworld.getSharedSpawnPos();
        if (Math.abs(landedWithNeither.getX() - spawnPos.getX()) > 16 || Math.abs(landedWithNeither.getZ() - spawnPos.getZ()) > 16) {
            throw new GameTestAssertException("Missing portal and missing respawn point did not fall back to world spawn, landed at " + landedWithNeither);
        }

        helper.succeed();
    }

    /**
     * Review finding (Jira 57323): findSafeGroundOutsidePortal only checked
     * the Y of the TOUCHED portal block. A full-height lit portal entered
     * with feet in its upper row could therefore be skipped even when the
     * lower row has a perfectly safe landing -- rememberLastPortal always
     * records whichever row the player's own feet actually touched, not
     * necessarily the base.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitLandsAtPortalBaseAfterUpperRowEntry(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestUpperRowEntry");

        // A full-height (3-tall) lit portal column.
        BlockPos base = origin.offset(0, 0, 160);
        overworld.setBlock(base, Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(base.above(), Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        overworld.setBlock(base.above(2), Blocks.NETHER_PORTAL.defaultBlockState(), 2);
        // Safe floor only at the BASE row's neighbors -- a version that
        // searched beside the touched (upper) row instead of the base
        // would find nothing here and wrongly fall through to bed/spawn.
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            overworld.setBlock(base.relative(direction).below(), Blocks.STONE.defaultBlockState(), 2);
        }

        // Remember the UPPER row, exactly as entering with feet there
        // would (rememberLastPortal always records whichever row the
        // player's feet actually touched).
        PlayerEventHandler.rememberLastPortal(player, base.above(2));

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(player);
        if (dt.newLevel() != overworld) {
            throw new GameTestAssertException("Fountain exit after upper-row entry did not target the Overworld");
        }
        BlockPos landed = BlockPos.containing(dt.pos());
        if (overworld.getBlockState(landed).is(Blocks.NETHER_PORTAL)) {
            throw new GameTestAssertException("Fountain exit landed inside the portal block itself -- would bounce straight back");
        }
        if (landed.distManhattan(base) > 2) {
            throw new GameTestAssertException("Fountain exit after upper-row entry did not land beside the portal's base, landed at " + landed);
        }

        helper.succeed();
    }

    /**
     * Review finding (Jira 57323): the generic vanilla bed/spawn fallback
     * resolves off the player's own getRespawnDimension()/getRespawnPosition(),
     * which can be a charged Nether respawn anchor -- routing the fountain
     * exit into the Nether and spending the anchor's charge as a side
     * effect of what should only be a read-only exit-point lookup. With no
     * usable portal and no Overworld bed, the fountain must still go to
     * Overworld world spawn, and the player's own saved death-respawn
     * point (the anchor, its position, and its charge) must be completely
     * untouched.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainFallsBackToOverworldSpawnNotChargedNetherAnchor(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        MinecraftServer server = overworld.getServer();
        ServerLevel nether = server.getLevel(Level.NETHER);
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestAnchorNotUsed");

        // Literal valid Y: origin.getY() here is this GameTest structure's
        // own placement height (observed around -60), which is below the
        // Nether's valid build range (0..256, unlike the Overworld's
        // -64..320) -- setBlock there would silently no-op, leaving
        // void_air (confirmed: this exact mistake happened once already
        // in this file's Y=0 boundary test, and a second time here).
        BlockPos anchorPos = new BlockPos(origin.getX(), 64, origin.getZ() + 170);
        nether.setBlock(anchorPos, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE, 1), 2);
        player.setRespawnPosition(Level.NETHER, anchorPos, 0.0F, false, false);

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(player);
        if (dt.newLevel() != overworld) {
            throw new GameTestAssertException(
                    "Fallback with only a charged Nether anchor did not target the Overworld, targeted " + dt.newLevel().dimension().location());
        }
        BlockPos landed = BlockPos.containing(dt.pos());
        BlockPos spawnPos = overworld.getSharedSpawnPos();
        if (Math.abs(landed.getX() - spawnPos.getX()) > 16 || Math.abs(landed.getZ() - spawnPos.getZ()) > 16) {
            throw new GameTestAssertException("Fallback with only a charged Nether anchor did not land near Overworld world spawn, landed at " + landed);
        }

        if (player.getRespawnDimension() != Level.NETHER || !anchorPos.equals(player.getRespawnPosition())) {
            throw new GameTestAssertException("Fountain fallback altered the player's saved death-respawn point");
        }
        if (nether.getBlockState(anchorPos).getValue(RespawnAnchorBlock.CHARGE) != 1) {
            throw new GameTestAssertException("Fountain fallback discharged the respawn anchor's charge");
        }

        helper.succeed();
    }
}
