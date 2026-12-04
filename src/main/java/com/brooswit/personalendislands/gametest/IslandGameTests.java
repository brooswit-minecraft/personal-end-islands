package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.IslandGenerator;
import com.brooswit.personalendislands.IslandIds;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import com.brooswit.personalendislands.PlayerEventHandler;
import com.mojang.authlib.GameProfile;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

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
        return FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), name));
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
}
