package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.IslandGenerator;
import com.brooswit.personalendislands.IslandIds;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import com.brooswit.personalendislands.PlayerEventHandler;
import com.mojang.authlib.GameProfile;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import dev.galacticraft.dynamicdimensions.api.PlayerRemover;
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
import net.minecraft.world.phys.Vec3;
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
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Optional;
import java.util.UUID;

/**
 * Drives the real production event handlers ({@link PlayerEventHandler}) in a
 * running server, with two kinds of player:
 *
 * <ul>
 * <li>{@link TestLogin}: a player who goes through the server's own login and
 * logout code. Every test that logs in or crosses dimensions uses it.</li>
 * <li>{@link net.neoforged.neoforge.common.util.FakePlayer}: enough for tests
 * that stay in one dimension. It has no network channel, so it cannot be sent
 * to another one.</li>
 * </ul>
 *
 * <p>A restart in two separate server processes is covered by
 * {@link RestartCheckGameTests}.
 *
 * <p>What still needs a real client: the login handshake, anything rendered,
 * sleeping in a real bed, or an actual completed cross-dimension hop via
 * {@code Tomb}/{@code Scroll} item use (see {@code HomePortalItemGameTests}
 * for why those stay at the deterministic-failure/attempt level instead).
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class IslandGameTests {

    private IslandGameTests() {
    }

    static ServerPlayer newFakePlayer(ServerLevel level, String name) {
        return newFakePlayer(level, name, UUID.randomUUID());
    }

    static ServerPlayer newFakePlayer(ServerLevel level, String name, UUID id) {
        return FakePlayerFactory.get(level, new GameProfile(id, name));
    }

    /**
     * Doesn't need a {@link ServerPlayer} or any dimension crossing at all --
     * just a dynamic dimension and a real {@link FinalizeSpawnEvent}.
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
        MinecraftServer server = helper.getLevel().getServer();
        // The real End has its own terrain here, so compare it with itself.
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        var endAtPlatform = vanillaEnd.getBlockState(IslandGenerator.ORIGIN);
        var endAtFountain = vanillaEnd.getBlockState(IslandGenerator.EXIT_FOUNTAIN_LOCATION);

        try (TestLogin loginA = TestLogin.logIn(server, "IslandTestA");
             TestLogin loginB = TestLogin.logIn(server, "IslandTestB")) {
            ServerPlayer playerA = loginA.player();
            ServerPlayer playerB = loginB.player();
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
            if (!playerA.level().getBlockState(IslandGenerator.ORIGIN).is(Blocks.END_STONE)) {
                throw new GameTestAssertException("First join did not build the island platform");
            }
            if (vanillaEnd.getBlockState(IslandGenerator.ORIGIN) != endAtPlatform
                    || vanillaEnd.getBlockState(IslandGenerator.EXIT_FOUNTAIN_LOCATION) != endAtFountain) {
                throw new GameTestAssertException("Building an island changed the real minecraft:the_end");
            }
        }

        helper.succeed();
    }

    /**
     * An island that was closed and opened again inside one server process
     * keeps its blocks. Each stage waits a few ticks: the library opens and
     * closes a dimension at the start of the next tick, and closing one while
     * a block change is still being written can hang the shutdown.
     */
    @GameTest(template = "empty", timeoutTicks = 400, setupTicks = 1)
    public static void markerSurvivesUnloadAndReload(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        UUID playerId = UUID.randomUUID();
        var islandKey = IslandIds.dimensionKey(playerId);
        BlockPos markerPos = IslandGenerator.ORIGIN.offset(0, 5, 0);

        try (TestLogin login = TestLogin.logIn(server, "IslandTestReload", playerId)) {
            if (!login.player().level().dimension().equals(islandKey)) {
                throw new GameTestAssertException("Player was not sent to their island on first join");
            }
            login.player().serverLevel().setBlockAndUpdate(markerPos, Blocks.GOLD_BLOCK.defaultBlockState());
        }

        helper.startSequence()
                .thenExecuteAfter(10, () -> {
                    if (!DynamicDimensionRegistry.from(server).unloadDynamicDimension(islandKey.location(), PlayerRemover.DEFAULT)) {
                        throw new GameTestAssertException("unloadDynamicDimension returned false for " + islandKey.location());
                    }
                })
                .thenExecuteAfter(5, () -> {
                    if (server.getLevel(islandKey) != null) {
                        throw new GameTestAssertException("The island was still open after it was unloaded: " + islandKey.location());
                    }
                    // Logging in opens the island again; it shows up on the server a tick later.
                    TestLogin.logIn(server, "IslandTestReload", playerId).close();
                })
                .thenExecuteAfter(5, () -> {
                    ServerLevel reloadedIsland = server.getLevel(islandKey);
                    if (reloadedIsland == null) {
                        throw new GameTestAssertException("Logging in again did not open the island: " + islandKey.location());
                    }
                    if (!reloadedIsland.getBlockState(markerPos).is(Blocks.GOLD_BLOCK)) {
                        throw new GameTestAssertException("Marker block did not survive unload/reload at " + markerPos);
                    }
                })
                .thenSucceed();
    }

    /**
     * Regression check for a since-removed {@code tickCount % 10 != 0}
     * throttle on {@code onPlayerTickPost}: a visitor placed directly on a
     * foreign island (no dimension crossing needed) must be forced to
     * Adventure on the very first tick checked, even when that tick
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

        try (TestLogin ownerLogin = TestLogin.logIn(overworld.getServer(), "IslandTestOwner");
             TestLogin visitorLogin = TestLogin.logIn(overworld.getServer(), "IslandTestGuest")) {
            ServerPlayer owner = ownerLogin.player();
            ServerPlayer visitor = visitorLogin.player();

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
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainEntryRedirectsButUnrelatedTransferDoesNot(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        try (TestLogin login = TestLogin.logIn(overworld.getServer(), "IslandFountain")) {
            ServerPlayer player = login.player();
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
        }

        helper.succeed();
    }

    /**
     * No dimension crossing needed at all -- {@code resolveFountainExit} is
     * a pure decision function over persisted NBT and block state, so this
     * exercises the real production methods directly, exactly the way
     * {@link TombOfHomePortalItem}/{@link ScrollOfHomePortalItem} record a
     * visit origin before (successfully) sending a player onto an island.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitReturnsToVisitOriginOverBed(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestVisitOriginPriority");

        BlockPos bedFoot = origin.offset(0, 0, 0);
        placeBed(overworld, bedFoot, Direction.NORTH);
        player.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);

        BlockPos visitOrigin = clearSafeGround(overworld, origin.offset(20, 0, 0));
        PlayerEventHandler.rememberVisitOrigin(player, Level.OVERWORLD, vec3Center(visitOrigin));

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(player);
        if (dt.newLevel() != overworld) {
            throw new GameTestAssertException("Fountain exit did not target the Overworld");
        }
        BlockPos landed = BlockPos.containing(dt.pos());
        if (landed.distManhattan(visitOrigin) > 1) {
            throw new GameTestAssertException(
                    "Fountain exit did not return to the recorded visit origin (even with a valid bed also available), landed at " + landed
                            + ", expected near " + visitOrigin);
        }

        // Per-player isolation: a second player's own, different visit
        // origin must resolve independently, unaffected by the first.
        ServerPlayer otherPlayer = newFakePlayer(overworld, "IslandTestVisitOriginPriorityOther");
        BlockPos otherOrigin = clearSafeGround(overworld, origin.offset(30, 0, 0));
        PlayerEventHandler.rememberVisitOrigin(otherPlayer, Level.OVERWORLD, vec3Center(otherOrigin));
        BlockPos otherLanded = BlockPos.containing(PlayerEventHandler.resolveFountainExit(otherPlayer).pos());
        if (otherLanded.distManhattan(otherOrigin) > 1) {
            throw new GameTestAssertException("Second player's fountain exit was not near their own visit origin, landed at " + otherLanded);
        }
        if (otherLanded.distManhattan(visitOrigin) < otherLanded.distManhattan(otherOrigin)) {
            throw new GameTestAssertException("Second player's fountain exit leaked the first player's visit origin");
        }

        helper.succeed();
    }

    /** Clears a 1x1 column to air and ensures solid, non-hazardous ground beneath it. */
    private static BlockPos clearSafeGround(ServerLevel level, BlockPos pos) {
        level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(pos.above(), Blocks.AIR.defaultBlockState(), 2);
        return pos;
    }

    private static Vec3 vec3Center(BlockPos pos) {
        return Vec3.atBottomCenterOf(pos);
    }

    /**
     * Review-style follow-up to the visit-origin-priority test above: no
     * recorded visit origin at all (e.g. first join or a death respawn,
     * which deliberately never call {@code rememberVisitOrigin}) must fall
     * straight through to the bed, and with no bed either, to world spawn
     * -- never stuck, never a stale value from some other mechanism.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitFallsBackToBedThenSpawnWhenNoVisitOriginRecorded(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);

        ServerPlayer playerWithBed = newFakePlayer(overworld, "IslandTestNoOriginBedFallback");
        BlockPos bedFoot = origin.offset(0, 0, 40);
        placeBed(overworld, bedFoot, Direction.NORTH);
        playerWithBed.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);

        DimensionTransition withBed = PlayerEventHandler.resolveFountainExit(playerWithBed);
        BlockPos landedWithBed = BlockPos.containing(withBed.pos());
        if (landedWithBed.distManhattan(bedFoot) > 2) {
            throw new GameTestAssertException("No recorded visit origin did not fall back to the valid bed, landed at " + landedWithBed);
        }

        ServerPlayer playerWithNeither = newFakePlayer(overworld, "IslandTestNoOriginSpawnFallback");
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
        BlockPos landedWithNeither = BlockPos.containing(withNeither.pos());
        BlockPos spawnPos = overworld.getSharedSpawnPos();
        if (Math.abs(landedWithNeither.getX() - spawnPos.getX()) > 16 || Math.abs(landedWithNeither.getZ() - spawnPos.getZ()) > 16) {
            throw new GameTestAssertException("No recorded visit origin and no respawn point did not fall back to world spawn, landed at " + landedWithNeither);
        }

        helper.succeed();
    }

    /**
     * A visit origin that WAS safe when recorded but has since become
     * hazardous (e.g. lava poured over it) must not be used -- falls back
     * to the bed exactly like a missing origin would.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainExitFallsBackWhenRecordedOriginBecomesUnsafe(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestOriginBecomesUnsafe");

        BlockPos bedFoot = origin.offset(0, 0, 50);
        placeBed(overworld, bedFoot, Direction.NORTH);
        player.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);

        BlockPos visitOrigin = clearSafeGround(overworld, origin.offset(10, 0, 50));
        PlayerEventHandler.rememberVisitOrigin(player, Level.OVERWORLD, vec3Center(visitOrigin));

        // The spot was safe when recorded; now make it hazardous.
        overworld.setBlock(visitOrigin, Blocks.LAVA.defaultBlockState(), 2);

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(player);
        BlockPos landed = BlockPos.containing(dt.pos());
        if (landed.distManhattan(bedFoot) > 2) {
            throw new GameTestAssertException("A visit origin that became unsafe was still used instead of falling back to the bed, landed at " + landed);
        }

        helper.succeed();
    }

    /**
     * Review finding (PR #17 comment 7522568784): a death respawn never
     * calls {@code rememberVisitOrigin} itself, but it also never used to
     * clear a visit origin left over from an EARLIER successful Tomb/
     * Scroll use -- so a death-started visit could silently reuse that
     * stale pre-death location instead of falling through to the bed/
     * world-spawn fallback the ticket requires. {@code onRespawnPosition}
     * now explicitly clears the visit origin on every non-end-fight death,
     * while leaving the Tomb's own separate round-trip target untouched.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void deathRespawnClearsVisitOriginButPreservesTombReturn(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ServerPlayer player = newFakePlayer(overworld, "IslandTestDeathClearsOrigin");

        BlockPos staleOrigin = clearSafeGround(overworld, origin.offset(0, 0, 200));
        PlayerEventHandler.rememberVisitOrigin(player, Level.OVERWORLD, vec3Center(staleOrigin));
        PlayerEventHandler.rememberTombReturn(player, Level.OVERWORLD, vec3Center(staleOrigin));

        BlockPos bedFoot = origin.offset(10, 0, 200);
        placeBed(overworld, bedFoot, Direction.NORTH);
        player.setRespawnPosition(Level.OVERWORLD, bedFoot, 0.0F, false, false);

        DimensionTransition original = new DimensionTransition(overworld, player, DimensionTransition.PLAY_PORTAL_SOUND);
        NeoForge.EVENT_BUS.post(new PlayerRespawnPositionEvent(player, original, false));

        DimensionTransition afterDeath = PlayerEventHandler.resolveFountainExit(player);
        BlockPos landed = BlockPos.containing(afterDeath.pos());
        if (landed.distManhattan(staleOrigin) <= 1) {
            throw new GameTestAssertException(
                    "Fountain exit after a death respawn reused the stale pre-death visit origin, landed at " + landed);
        }
        if (landed.distManhattan(bedFoot) > 2) {
            throw new GameTestAssertException("Fountain exit after a death respawn did not fall back to the valid bed, landed at " + landed);
        }

        Optional<DimensionTransition> tombReturn = PlayerEventHandler.resolveTombReturn(player);
        if (tombReturn.isEmpty()) {
            throw new GameTestAssertException("Death respawn cleared the Tomb's own round-trip target too, not just the visit origin");
        }
        BlockPos tombLanded = BlockPos.containing(tombReturn.get().pos());
        if (tombLanded.distManhattan(staleOrigin) > 1) {
            throw new GameTestAssertException("Death respawn changed the Tomb's own round-trip target, landed at " + tombLanded);
        }

        helper.succeed();
    }

    /** FOOT at {@code footPos}, HEAD one block further in {@code facing} -- the shape a real bed needs to be valid. */
    private static void placeBed(ServerLevel level, BlockPos footPos, Direction facing) {
        level.setBlock(footPos, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, BedPart.FOOT), 2);
        level.setBlock(footPos.relative(facing), Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, BedPart.HEAD), 2);
    }

    /**
     * Review follow-up carried over from the old last-portal mechanism:
     * persistence across a restart was never actually exercised -- every
     * other fountain test reuses the same live {@code ServerPlayer}
     * object for the whole test. The class doc's own reasoning for storing
     * this under {@link Player#PERSISTED_NBT_TAG} (survives a save/load
     * cycle, unlike an in-memory map) is only true if that NBT subtree
     * actually round-trips onto a brand-new player entity -- so this
     * captures exactly that subtree from one player, applies it to a
     * second, unrelated player object with the same UUID (standing in for
     * the same player reconnecting after a real restart), and checks the
     * remembered visit origin is still there.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fountainVisitOriginSurvivesSimulatedRestart(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        UUID playerId = UUID.randomUUID();

        ServerPlayer beforeRestart = newFakePlayer(overworld, "IslandTestRestartOriginBefore", playerId);
        BlockPos visitOrigin = clearSafeGround(overworld, origin.offset(0, 0, 100));
        PlayerEventHandler.rememberVisitOrigin(beforeRestart, Level.OVERWORLD, vec3Center(visitOrigin));

        CompoundTag persistedAcrossRestart = beforeRestart.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).copy();

        ServerPlayer afterRestart = newFakePlayer(overworld, "IslandTestRestartOriginAfter", playerId);
        afterRestart.getPersistentData().put(Player.PERSISTED_NBT_TAG, persistedAcrossRestart);

        DimensionTransition dt = PlayerEventHandler.resolveFountainExit(afterRestart);
        BlockPos landed = BlockPos.containing(dt.pos());
        if (landed.distManhattan(visitOrigin) > 1) {
            throw new GameTestAssertException(
                    "Remembered visit origin did not survive a simulated restart (persisted NBT reapplied to a new player entity, same UUID), landed at " + landed);
        }

        helper.succeed();
    }

    /**
     * Carried over unchanged: the generic vanilla bed/spawn fallback
     * resolves off the player's own getRespawnDimension()/getRespawnPosition(),
     * which can be a charged Nether respawn anchor -- routing the fountain
     * exit into the Nether and spending the anchor's charge as a side
     * effect of what should only be a read-only exit-point lookup. With no
     * recorded visit origin and no Overworld bed, the fountain must still
     * go to Overworld world spawn, and the player's own saved death-respawn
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
}
