package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.ModAttachments;
import com.brooswit.personalendislands.NetherFloorOverworldPreset;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import com.mojang.authlib.GameProfile;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.phys.AABB;
import net.minecraft.util.random.WeightedRandomList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/**
 * MINECRAFT-605 acceptance evidence: glowstone clusters and Nether mob
 * spawn candidates below Y=0 in the registered {@code nether_floor_overworld}
 * preset, with above-zero and normal-{@code minecraft:overworld} negative
 * controls. Same throwaway dynamic-dimension technique
 * {@link NetherFloorOverworldGameTests} uses, so this exercises the real
 * registered generator and the real registered event handlers
 * ({@code NetherFloorMobSpawnHandler}, {@code NetherFloorGlowstoneHandler}),
 * not a reimplementation of either.
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class NetherFloorSpawnsGameTests {

    private NetherFloorSpawnsGameTests() {
    }

    /** Same pattern {@code PlayerEventHandler#cloneEndDimensionType} and {@code NetherFloorOverworldGameTests} use. */
    private static DimensionType cloneDimensionType(DimensionType source) {
        return new DimensionType(
                source.fixedTime(), source.hasSkyLight(), source.hasCeiling(),
                source.ultraWarm(), source.natural(), source.coordinateScale(),
                source.bedWorks(), source.respawnAnchorWorks(), source.minY(),
                source.height(), source.logicalHeight(), source.infiniburn(),
                source.effectsLocation(), source.ambientLight(), source.monsterSettings()
        );
    }

    private static ServerLevel loadDynamicTestDimension(ServerLevel overworld, ResourceKey<NoiseGeneratorSettings> settingsKey, String idSuffix) {
        MinecraftServer server = overworld.getServer();
        RegistryAccess registryAccess = server.registryAccess();

        Holder<NoiseGeneratorSettings> settingsHolder =
                registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(settingsKey);

        Holder<MultiNoiseBiomeSourceParameterList> overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        BiomeSource biomeSource = MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());

        NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomeSource, settingsHolder);
        DimensionType clonedType = cloneDimensionType(overworld.dimensionType());

        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                PersonalEndIslandsMod.MODID, idSuffix + "_" + UUID.randomUUID().toString().replace("-", ""));
        ServerLevel level = DynamicDimensionRegistry.from(server).loadDynamicDimension(id, generator, clonedType);
        if (level == null) {
            throw new GameTestAssertException("Could not create a throwaway dynamic dimension for " + id);
        }
        return level;
    }

    private static ServerLevel loadTerrainTestDimension(ServerLevel overworld) {
        return loadDynamicTestDimension(overworld, NetherFloorOverworldPreset.SETTINGS_KEY, "spawn_test");
    }

    private static ServerLevel loadVanillaOverworldTestDimension(ServerLevel overworld) {
        return loadDynamicTestDimension(overworld, NoiseGeneratorSettings.OVERWORLD, "spawn_vanilla_test");
    }

    private static List<ResourceLocation> entityTypeIds(List<MobSpawnSettings.SpawnerData> entries) {
        return entries.stream().map(data -> BuiltInRegistries.ENTITY_TYPE.getKey(data.type)).toList();
    }

    // --- Mob spawn candidate list (LevelEvent.PotentialSpawns) ---

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void belowZeroInPresetAddsNetherWastesMonsters(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                level, MobCategory.MONSTER, new BlockPos(0, -10, 0), WeightedRandomList.create());
        NeoForge.EVENT_BUS.post(event);

        List<ResourceLocation> added = entityTypeIds(event.getSpawnerDataList());
        boolean hasNetherMob = added.contains(ResourceLocation.withDefaultNamespace("ghast"))
                || added.contains(ResourceLocation.withDefaultNamespace("zombified_piglin"))
                || added.contains(ResourceLocation.withDefaultNamespace("magma_cube"));
        if (!hasNetherMob) {
            throw new GameTestAssertException(
                    "Expected a real nether_wastes monster (ghast/zombified_piglin/magma_cube) below Y=0 in the preset, got " + added);
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aboveZeroInPresetAddsNoNetherMonsters(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                level, MobCategory.MONSTER, new BlockPos(0, 80, 0), WeightedRandomList.create());
        NeoForge.EVENT_BUS.post(event);

        if (!event.getSpawnerDataList().isEmpty()) {
            throw new GameTestAssertException(
                    "Expected no mob candidates added above Y=0 in the preset (vanilla Overworld spawn rules untouched), got "
                            + entityTypeIds(event.getSpawnerDataList()));
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void belowZeroInVanillaOverworldAddsNoNetherMonsters(GameTestHelper helper) {
        ServerLevel level = loadVanillaOverworldTestDimension(helper.getLevel());

        LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                level, MobCategory.MONSTER, new BlockPos(0, -10, 0), WeightedRandomList.create());
        NeoForge.EVENT_BUS.post(event);

        if (!event.getSpawnerDataList().isEmpty()) {
            throw new GameTestAssertException(
                    "Expected a normal minecraft:overworld generator (same Y<0, different generator settings) to be left untouched, got "
                            + entityTypeIds(event.getSpawnerDataList()));
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nonMonsterCategoryIsNeverWidened(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                level, MobCategory.CREATURE, new BlockPos(0, -10, 0), WeightedRandomList.create());
        NeoForge.EVENT_BUS.post(event);

        if (!event.getSpawnerDataList().isEmpty()) {
            throw new GameTestAssertException("Expected non-MONSTER categories to be left untouched below Y=0, got "
                    + entityTypeIds(event.getSpawnerDataList()));
        }

        helper.succeed();
    }

    // --- Glowstone decoration (ChunkEvent.Load -> LevelTickEvent.Post) ---

    private static boolean chunkHasGlowstone(ServerLevel level, ChunkPos chunkPos, int minY, int maxYExclusive) {
        for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
            for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
                for (int y = minY; y < maxYExclusive; y++) {
                    BlockState state = level.getBlockState(new BlockPos(x, y, z));
                    if (state.is(Blocks.GLOWSTONE)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static final int SAMPLE_CHUNKS_PER_AXIS = 8;

    /**
     * Forces real generation and queues every chunk in the sample grid for
     * decoration (mirrors {@code ChunkEvent.Load} firing once per newly
     * generated chunk), then fully drains the decoration queue before any
     * chunk is scanned. The production handler only ever decorates one
     * queued chunk per tick -- draining with a single post per enqueued
     * chunk, interleaved with generation, would race whatever the
     * dimension's own spawn-area chunk loading already queued ahead of
     * ours and scan each chunk one tick before its own decoration ran.
     */
    private static List<ChunkPos> generateAndDecorateSampleGrid(ServerLevel level) {
        List<ChunkPos> chunkPositions = new ArrayList<>();
        for (int cx = 0; cx < SAMPLE_CHUNKS_PER_AXIS; cx++) {
            for (int cz = 0; cz < SAMPLE_CHUNKS_PER_AXIS; cz++) {
                ChunkPos chunkPos = new ChunkPos(cx, cz);
                chunkPositions.add(chunkPos);
                ChunkAccess chunk = level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
                NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, true));
            }
        }
        // Comfortably more ticks than any chunk this dimension could plausibly have queued (the sample grid plus
        // whatever the dimension itself auto-loaded on creation): each tick drains exactly one queued chunk.
        int drainTicks = chunkPositions.size() + 64;
        for (int i = 0; i < drainTicks; i++) {
            NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
        }
        return chunkPositions;
    }

    private static boolean isMarkedDecorated(ServerLevel level, ChunkPos chunkPos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        return chunk != null && chunk.getData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED);
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void glowstoneAppearsBelowZeroInPreset(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        int minY = level.getMinBuildHeight();

        List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

        for (ChunkPos chunkPos : chunkPositions) {
            if (!isMarkedDecorated(level, chunkPos)) {
                throw new GameTestAssertException(
                        "Expected every generated chunk to carry the durable nether_floor_glowstone_decorated=true marker after decoration, chunk "
                                + chunkPos + " did not");
            }
        }

        boolean foundAny = chunkPositions.stream().anyMatch(chunkPos -> chunkHasGlowstone(level, chunkPos, minY, 0));
        if (!foundAny) {
            throw new GameTestAssertException("Expected natural glowstone below Y=0 somewhere across a "
                    + SAMPLE_CHUNKS_PER_AXIS + "x" + SAMPLE_CHUNKS_PER_AXIS + " chunk sample in the preset, found none");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void glowstoneNeverAppearsAboveZeroInPreset(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

        for (ChunkPos chunkPos : chunkPositions) {
            if (chunkHasGlowstone(level, chunkPos, 0, level.getMaxBuildHeight())) {
                throw new GameTestAssertException("Found glowstone at/above Y=0 at chunk " + chunkPos + " -- this slice must never alter Y>=0 generation");
            }
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void glowstoneNeverAppearsInVanillaOverworld(GameTestHelper helper) {
        ServerLevel level = loadVanillaOverworldTestDimension(helper.getLevel());
        int minY = level.getMinBuildHeight();

        List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

        for (ChunkPos chunkPos : chunkPositions) {
            if (chunkHasGlowstone(level, chunkPos, minY, level.getMaxBuildHeight())) {
                throw new GameTestAssertException(
                        "Found glowstone in a normal minecraft:overworld generator at chunk " + chunkPos
                                + " -- the glowstone handler must never fire for a generator that isn't the registered nether_floor_overworld settings");
            }
        }

        helper.succeed();
    }

    /**
     * Review follow-up (comment 57332): the original handler only ever
     * queued decoration on {@code ChunkEvent.Load#isNewChunk()}, so a
     * chunk that was generated but never actually decorated before a
     * restart (its in-memory queue entry lost, durable attachment still
     * {@code false}) would reload as a non-new chunk and be silently
     * skipped forever. This fires {@code ChunkEvent.Load} with
     * {@code newChunk=false} on a freshly generated, never-queued, never-
     * decorated chunk -- exactly what a post-restart reload of such a
     * chunk looks like -- and requires decoration to still happen, proving
     * the fix reads "already decorated?" from the durable attachment
     * rather than from the one-shot "is this new" event flag.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void reloadOfUndecoratedChunkStillGetsDecorated(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        ChunkPos chunkPos = new ChunkPos(40, 40);

        level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
        if (isMarkedDecorated(level, chunkPos)) {
            throw new GameTestAssertException("Test setup invalid: chunk " + chunkPos + " was already marked decorated before this test touched it");
        }

        NeoForge.EVENT_BUS.post(new ChunkEvent.Load(level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z), false));
        for (int i = 0; i < 8; i++) {
            NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
        }

        if (!isMarkedDecorated(level, chunkPos)) {
            throw new GameTestAssertException(
                    "A non-new ChunkEvent.Load for an undecorated chunk must still queue and run decoration -- chunk " + chunkPos
                            + " was never marked decorated. This is the exact partial-failure path comment 57332 flagged: a chunk whose decoration"
                            + " never ran before a restart must be retried on its next load, not permanently skipped because it is no longer \"new\".");
        }

        helper.succeed();
    }

    // --- Real, unforced Normal-Survival natural-spawn run ---
    //
    // Review handoff (comment 57335/57337 on MINECRAFT-598/605): candidate-list
    // and forced-decoration tests above are not "actual unforced Normal-Survival
    // spawns". This test never calls NeoForge.EVENT_BUS.post(...) itself -- it
    // places a real (FakePlayerFactory) survival player in a real server tick
    // loop at Difficulty.NORMAL and lets the production event handlers
    // (NetherFloorGlowstoneHandler, NetherFloorMobSpawnHandler) fire the way they
    // would for any real player, observing the result over real elapsed ticks.
    // A disposable isolated dedicated-server-plus-human-client run (what "Zippy's
    // sandbox" actually is) is not available from this environment; this is the
    // closest equivalent this environment's own tooling (the FakePlayerFactory
    // pattern IslandGameTests already established) can produce, and per John's
    // own fallback instruction, is reported honestly rather than claimed as that.

    private static final Logger LOGGER = LogUtils.getLogger();

    // Review follow-up (comment 57344): enderman also spawns naturally in vanilla
    // Overworld biomes, so counting it here could produce a false "nether monster"
    // positive (or mask a real negative-control leak) unrelated to this slice's
    // own widening. Only the three Nether-exclusive types below count as evidence.
    private static final Set<ResourceLocation> NETHER_MONSTER_TYPE_IDS = Set.of(
            ResourceLocation.withDefaultNamespace("ghast"),
            ResourceLocation.withDefaultNamespace("zombified_piglin"),
            ResourceLocation.withDefaultNamespace("magma_cube"));

    private static ServerPlayer newSurvivalFakePlayer(ServerLevel level, String name, BlockPos pos) {
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), name));
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        level.addFreshEntity(player);
        return player;
    }

    /**
     * Review follow-up (comment 57349), confirmed by reading {@code GameTestServer}'s
     * own source: it boots with a fixed, shared {@code GameRules} instance
     * ({@code GameTestServer.TEST_GAME_RULES}) that explicitly sets
     * {@code doMobSpawning=false} (also {@code weatherCycle=false}, {@code randomTickSpeed=0},
     * {@code doFireTick=false}) -- deliberately, for deterministic GameTest behavior.
     * {@code ServerChunkCache#tickChunks}'s own spawn gate is
     * {@code getGameRules().getBoolean(RULE_DOMOBSPAWNING) && (spawnEnemies || spawnFriendlies)}:
     * this test's {@code ServerLevel#setSpawnSettings(true, true)} calls only ever
     * set the second half of that AND -- the gamerule itself was false the entire
     * time, in every run of this investigation, independent of every other fix
     * attempted (chunk ticking, ticket-level math, scan throttling). This is almost
     * certainly the actual root cause of every "no mob observed" result so far.
     *
     * <p>{@code Level#getGameRules()} returns {@code levelData.getGameRules()};
     * vanilla's own dimensions share one {@code GameRules} instance server-wide
     * (derived level data delegates to the primary level's), so flipping this
     * rule is NOT scoped to one throwaway dynamic dimension -- it is restored
     * (see {@code restoreMobSpawning}) before this test ends, to avoid leaking a
     * changed rule into whichever other GameTest methods run afterward in the
     * same {@code ./gradlew runGameTestServer} process.
     *
     * <p>Self-review follow-up: because the rule is shared, call this exactly
     * <b>once</b> per test (via any one of its levels), capture that single
     * returned original value, and pass that same value to every
     * {@code restoreMobSpawning} call for this test (including the timeout
     * safety net) -- calling this a second time for a second level instead
     * reads back the value this same call already mutated to {@code true},
     * and restoring with that captured-after-mutation value last leaves the
     * shared rule {@code true} for every later GameTest in the process.
     * {@code assertSharedMobSpawningRule} documents/guards the sharing
     * assumption this relies on.
     */
    private static boolean logAndEnableMobSpawning(ServerLevel level, MinecraftServer server) {
        boolean previous = level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        LOGGER.info("MINECRAFT-605 natural-run diagnostic: RULE_DOMOBSPAWNING on {} was {} before this test enabled it",
                level.dimension().location(), previous);
        level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(true, server);
        return previous;
    }

    /** Regression guard for the sharing assumption {@code logAndEnableMobSpawning}'s Javadoc relies on. */
    private static void assertSharedMobSpawningRule(ServerLevel a, ServerLevel b) {
        boolean aValue = a.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        boolean bValue = b.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        if (aValue != bValue) {
            throw new GameTestAssertException("Assumption violated: RULE_DOMOBSPAWNING is not shared between "
                    + a.dimension().location() + " (" + aValue + ") and " + b.dimension().location() + " (" + bValue
                    + ") -- each level needs its own enable/restore, not one shared call.");
        }
    }

    private static void restoreMobSpawning(ServerLevel level, MinecraftServer server, boolean previous) {
        level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(previous, server);
    }

    /**
     * Forces real generation of every chunk in a square grid around {@code center}
     * (same call IslandGameTests/above use), then adds a {@code TicketType.FORCED}
     * region ticket with {@code forceTicks=true} over the same area.
     *
     * <p>Root cause of the first natural-run attempt seeing no Nether monster: a
     * {@code FakePlayerFactory} player added via plain {@code Level#addFreshEntity}
     * joins {@code ServerLevel#players()} (so e.g. {@code ChunkMap#anyPlayerCloseEnoughForSpawning}
     * sees it), but never goes through {@code PlayerList#placeNewPlayer} / {@code ChunkMap#updatePlayerStatus}
     * -- the real network-login path that registers a player's own distance-manager
     * ticket. Without that ticket, {@code ServerChunkCache#tickChunks}'s
     * {@code isNaturalSpawningAllowed(chunkPos)} (= {@code EntityTickList#canPositionTick},
     * gated on the chunk's distance-manager level) stays false for every chunk here,
     * so {@code NaturalSpawner.spawnForChunk} is simply never invoked for them --
     * independent of light level, difficulty, or anything this mod's own handlers
     * do. A forced ticket with {@code forceTicks=true} is exactly
     * {@code ServerChunkCache}'s other, player-independent path to the same ticking
     * state (the same mechanism {@code /forceload add} uses), confirmed against
     * its {@code tickChunks()} source: {@code (isNaturalSpawningAllowed(pos) &&
     * anyPlayerCloseEnoughForSpawning(pos)) || distanceManager.shouldForceTicks(pos)}.
     *
     * <p>{@code DistanceManager#addRegionTicket}'s own {@code distance} parameter
     * is subtracted from the ticket's base level ({@code ChunkLevel.byStatus(FullChunkStatus.FULL) == 33}),
     * and that result is the level AT the ticket's own chunk -- level then
     * increases (less loaded) by 1 per chunk of propagation distance away from
     * it. {@code ChunkLevel.ENTITY_TICKING_LEVEL == 31}, so reaching
     * entity-ticking {@code radiusChunks} chunks away from center requires
     * {@code 33 - distance + radiusChunks <= 31}, i.e. {@code distance >= radiusChunks + 2}
     * -- passing {@code distance=radiusChunks} (an earlier attempt) instead
     * shrinks the entity-ticking area to within about one chunk of center,
     * which is already inside vanilla's own 24-block minimum hostile-spawn
     * distance from the player standing exactly there.
     */
    private static void generateAndForceTickChunkGrid(ServerLevel level, BlockPos center, int radiusChunks) {
        ChunkPos centerChunk = new ChunkPos(center);
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                level.getChunkSource().getChunk(centerChunk.x + dx, centerChunk.z + dz, ChunkStatus.FULL, true);
            }
        }
        int ticketDistance = radiusChunks + 3;
        level.getChunkSource().addRegionTicket(TicketType.FORCED, centerChunk, ticketDistance, centerChunk, true);
    }

    private static boolean regionHasGlowstone(ServerLevel level, BlockPos center, int radiusChunks, int minY, int maxYExclusive) {
        int r = radiusChunks * 16 + 15;
        for (int x = center.getX() - r; x <= center.getX() + r; x++) {
            for (int z = center.getZ() - r; z <= center.getZ() + r; z++) {
                for (int y = minY; y < maxYExclusive; y++) {
                    if (level.getBlockState(new BlockPos(x, y, z)).is(Blocks.GLOWSTONE)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean regionHasNetherMonster(ServerLevel level, BlockPos center, int radiusChunks, int minY, int maxYExclusive) {
        int r = radiusChunks * 16 + 15;
        AABB box = new AABB(
                center.getX() - r, minY, center.getZ() - r,
                center.getX() + r, maxYExclusive, center.getZ() + r);
        List<Entity> found = level.getEntities((Entity) null, box,
                e -> NETHER_MONSTER_TYPE_IDS.contains(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType())));
        return !found.isEmpty();
    }

    /** Diagnostic only, used in the failure message: any hostile mob at all (vanilla Overworld's own or ours), not just the Nether types this slice adds. */
    private static List<ResourceLocation> regionMonsterTypeIds(ServerLevel level, BlockPos center, int radiusChunks, int minY, int maxYExclusive) {
        int r = radiusChunks * 16 + 15;
        AABB box = new AABB(
                center.getX() - r, minY, center.getZ() - r,
                center.getX() + r, maxYExclusive, center.getZ() + r);
        return level.getEntities((Entity) null, box, e -> e.getType().getCategory() == MobCategory.MONSTER)
                .stream().map(e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType())).toList();
    }

    /**
     * Review follow-up (comment 57344): glowstone is already independently
     * verified ({@code glowstoneAppearsBelowZeroInPreset} and the first
     * natural-run attempt, both real and repeatable) and is deliberately kept
     * out of this test's tick loop entirely -- this run exists purely to
     * chase the one remaining open question, natural Nether-monster presence,
     * without that scan's cost or any risk of it masking a mob-side signal.
     * Negative controls still check for a glowstone *leak* (a real regression
     * this slice must never cause), just not as part of the positive signal.
     */
    @GameTest(template = "empty", timeoutTicks = 2500)
    public static void naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld(GameTestHelper helper) {
        ServerLevel terrain = loadTerrainTestDimension(helper.getLevel());
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        MinecraftServer server = helper.getLevel().getServer();
        server.setDifficulty(Difficulty.NORMAL, true);
        terrain.setSpawnSettings(true, true);
        vanilla.setSpawnSettings(true, true);
        // RULE_DOMOBSPAWNING is one shared server-wide rule (see logAndEnableMobSpawning's
        // Javadoc) -- enable it exactly once, via terrain, and restore that same single
        // captured value everywhere below. assertSharedMobSpawningRule guards the assumption.
        boolean doMobSpawningWas = logAndEnableMobSpawning(terrain, server);
        assertSharedMobSpawningRule(terrain, vanilla);

        BlockPos belowZeroCenter = new BlockPos(0, -40, 0);
        BlockPos aboveZeroCenter = new BlockPos(400, 80, 400);
        BlockPos vanillaBelowZeroCenter = new BlockPos(0, -40, 0);
        int radiusChunks = 3;

        generateAndForceTickChunkGrid(terrain, belowZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(terrain, aboveZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(vanilla, vanillaBelowZeroCenter, radiusChunks);

        LOGGER.info("MINECRAFT-605 natural-run diagnostic: isNaturalSpawningAllowed center={}, edge={}, farOutside={}; worldSurfaceHeight(0,0)={}, minBuildHeight={}",
                terrain.isNaturalSpawningAllowed(new ChunkPos(belowZeroCenter)),
                terrain.isNaturalSpawningAllowed(new ChunkPos(new BlockPos(belowZeroCenter.getX() + radiusChunks * 16, belowZeroCenter.getY(), belowZeroCenter.getZ()))),
                terrain.isNaturalSpawningAllowed(new ChunkPos(new BlockPos(belowZeroCenter.getX() + (radiusChunks + 10) * 16, belowZeroCenter.getY(), belowZeroCenter.getZ()))),
                terrain.getChunkSource().getChunk(0, 0, ChunkStatus.FULL, true).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, 0, 0),
                terrain.getMinBuildHeight());

        newSurvivalFakePlayer(terrain, "NaturalRunPositive", belowZeroCenter);
        newSurvivalFakePlayer(terrain, "NaturalRunAboveZeroControl", aboveZeroCenter);
        newSurvivalFakePlayer(vanilla, "NaturalRunVanillaControl", vanillaBelowZeroCenter);

        // Diagnostic finding (this head): scanning a radiusChunks=3 volume (up to ~107x107x384
        // blocks for the above-zero control) via regionHasGlowstone/regionHasNetherMonster on
        // EVERY tick -- which is what a bare succeedWhen/failIf criterion does -- made the server
        // fall 500+ ticks behind real time every run. That starves NaturalSpawner of real wall-clock
        // ticking just as badly as it starves the scan itself, so every prior timeout in this test
        // is inconclusive, not a confirmed negative. Throttling the expensive scans to once every
        // SCAN_PERIOD_TICKS keeps the server at real speed.
        // Safety-net restore in case this test times out without hitting either
        // branch below (both branches also restore inline, right before they resolve).
        helper.runAtTickTime(2499, () -> restoreMobSpawning(terrain, server, doMobSpawningWas));

        helper.failIf(() -> {
            if (helper.getTick() % SCAN_PERIOD_TICKS != 0) {
                throw new GameTestAssertException("not due for a scan yet");
            }
            boolean violatesAboveZero = regionHasGlowstone(terrain, aboveZeroCenter, radiusChunks, 0, terrain.getMaxBuildHeight())
                    || regionHasNetherMonster(terrain, aboveZeroCenter, radiusChunks, 0, terrain.getMaxBuildHeight());
            boolean violatesVanilla = regionHasGlowstone(vanilla, vanillaBelowZeroCenter, radiusChunks, vanilla.getMinBuildHeight(), 0)
                    || regionHasNetherMonster(vanilla, vanillaBelowZeroCenter, radiusChunks, vanilla.getMinBuildHeight(), 0);
            if (!violatesAboveZero && !violatesVanilla) {
                throw new GameTestAssertException("no negative-control violation yet");
            }
            restoreMobSpawning(terrain, server, doMobSpawningWas);
        });

        helper.succeedWhen(() -> {
            if (helper.getTick() % SCAN_PERIOD_TICKS != 0) {
                throw new GameTestAssertException("not due for a scan yet");
            }
            if (!regionHasNetherMonster(terrain, belowZeroCenter, radiusChunks, terrain.getMinBuildHeight(), 0)) {
                throw new GameTestAssertException("no natural nether monster (ghast/zombified_piglin/magma_cube) observed below Y=0 yet"
                        + ", any MONSTER-category entity currently present below Y=0: "
                        + regionMonsterTypeIds(terrain, belowZeroCenter, radiusChunks, terrain.getMinBuildHeight(), 0));
            }
            LOGGER.info("MINECRAFT-605 natural-run: observed a real natural nether monster below Y=0 at tick {}", helper.getTick());
            restoreMobSpawning(terrain, server, doMobSpawningWas);
        });
    }

    private static final int SCAN_PERIOD_TICKS = 20;

    // --- Baseline sanity check: can this harness observe ANY natural hostile spawn at all? ---
    //
    // Review follow-up (comment 57344/57346): before trusting another long timed
    // run against the preset's own below-zero terrain, first prove ordinary
    // (non-Nether) hostile mobs can be observed spawning naturally in a
    // hand-built, unambiguously eligible volume -- a fully sealed, dark room,
    // far enough from the player to clear NaturalSpawner.MIN_SPAWN_DISTANCE --
    // using the exact same FakePlayer+forced-ticket apparatus. If this also
    // finds nothing, the gap is in the test apparatus, not in the preset's
    // terrain/light/candidate data, and chasing the preset further would be
    // the wrong next step.

    private static final BlockPos BASELINE_PLAYER_POS = new BlockPos(2000, 40, 2000);
    private static final BlockPos BASELINE_ROOM_CENTER = new BlockPos(2036, 40, 2000);

    private static void buildStandingPlatform(ServerLevel level, BlockPos pos) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(pos.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(pos.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(pos.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    /** A 7x6x7 stone shell hollowed to a 5x4x5 air interior -- fully enclosed on all six sides, guaranteed block light 0. */
    private static void buildSealedDarkRoom(ServerLevel level, BlockPos center) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -1; dy <= 4; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    boolean isShell = dx == -3 || dx == 3 || dz == -3 || dz == 3 || dy == -1 || dy == 4;
                    level.setBlock(center.offset(dx, dy, dz), isShell ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void ordinaryHostileMonstersSpawnInKnownEligibleSealedRoom(GameTestHelper helper) {
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        MinecraftServer server = helper.getLevel().getServer();
        server.setDifficulty(Difficulty.NORMAL, true);
        vanilla.setSpawnSettings(true, true);
        boolean doMobSpawningWas = logAndEnableMobSpawning(vanilla, server);

        int radiusChunks = 4;
        generateAndForceTickChunkGrid(vanilla, BASELINE_PLAYER_POS, radiusChunks);

        buildStandingPlatform(vanilla, BASELINE_PLAYER_POS);
        buildSealedDarkRoom(vanilla, BASELINE_ROOM_CENTER);

        newSurvivalFakePlayer(vanilla, "BaselinePlayer", BASELINE_PLAYER_POS.above());

        helper.runAtTickTime(1199, () -> restoreMobSpawning(vanilla, server, doMobSpawningWas));

        helper.succeedWhen(() -> {
            List<ResourceLocation> found = regionMonsterTypeIds(
                    vanilla, BASELINE_ROOM_CENTER, 1, BASELINE_ROOM_CENTER.getY() - 2, BASELINE_ROOM_CENTER.getY() + 3);
            if (found.isEmpty()) {
                throw new GameTestAssertException("no ordinary hostile monster observed yet in the known-eligible sealed room");
            }
            LOGGER.info("MINECRAFT-605 baseline: observed ordinary hostile monster(s) {} in the known-eligible sealed room at tick {}",
                    found, helper.getTick());
            restoreMobSpawning(vanilla, server, doMobSpawningWas);
        });
    }
}
