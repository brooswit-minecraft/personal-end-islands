package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.ModAttachments;
import com.brooswit.personalendislands.NetherFloorGlowstoneHandler;
import com.brooswit.personalendislands.NetherFloorOverworldPreset;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import com.mojang.authlib.GameProfile;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import dev.galacticraft.dynamicdimensions.api.PlayerRemover;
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

    private static ServerLevel loadDynamicTestDimension(
            ServerLevel overworld, ResourceKey<NoiseGeneratorSettings> settingsKey, BiomeSource biomeSource, String idSuffix) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        Holder<NoiseGeneratorSettings> settingsHolder =
                registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(settingsKey);
        return loadDynamicDimension(overworld, new NoiseBasedChunkGenerator(biomeSource, settingsHolder), idSuffix);
    }

    /**
     * MINECRAFT-612 review follow-up: {@link #loadDynamicTestDimension}
     * above always built a fresh, plain {@link NoiseBasedChunkGenerator}
     * from just a biome source and settings key -- fine for
     * {@link #loadVanillaOverworldTestDimension}'s deliberately-vanilla
     * comparison baseline, but WRONG for a test dimension meant to
     * exercise the REAL registered preset: {@code nether_floor_overworld.json}'s
     * {@code minecraft:overworld} entry registers
     * {@code personalendislands:nether_floor_noise} ({@code NetherFloorNoiseChunkGenerator}),
     * not vanilla's own type, and {@link #loadTerrainTestDimension}
     * discarding that real generator object to rebuild a vanilla one
     * meant every test using it silently never exercised
     * {@code NetherFloorNoiseChunkGenerator#applyBiomeDecoration}'s
     * route-(2) glowstone guard at all, regardless of whether that guard
     * was correct -- confirmed from hosted CI still reproducing the
     * original glowstone-above-seam failure at head cf5323f even after
     * that guard was added. This overload takes the real
     * {@code ChunkGenerator} instance directly (same pattern
     * {@code NetherFloorZombificationGameTests}/{@code NetherFloorBiomeGameTests}'s
     * own {@code loadPresetOverworldTestDimension} already use correctly),
     * so a caller that reads the real preset's own generator and passes
     * it straight through actually tests it.
     */
    private static ServerLevel loadDynamicDimension(ServerLevel overworld, net.minecraft.world.level.chunk.ChunkGenerator generator, String idSuffix) {
        MinecraftServer server = overworld.getServer();
        DimensionType clonedType = cloneDimensionType(overworld.dimensionType());
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                PersonalEndIslandsMod.MODID, idSuffix + "_" + UUID.randomUUID().toString().replace("-", ""));
        ServerLevel level = DynamicDimensionRegistry.from(server).loadDynamicDimension(id, generator, clonedType);
        if (level == null) {
            throw new GameTestAssertException("Could not create a throwaway dynamic dimension for " + id);
        }
        return level;
    }

    private static BiomeSource vanillaOverworldBiomeSource(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        Holder<MultiNoiseBiomeSourceParameterList> overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        return MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());
    }

    /**
     * MINECRAFT-608: {@code surface_rule}'s Nether-vs-Overworld material
     * split now keys off {@code minecraft:biome}, so this test dimension
     * must use the REAL registered {@code nether_floor_overworld} preset's
     * own {@code minecraft:overworld} biome_source
     * ({@code NetherFloorBiomeSource}) rather than a hand-built
     * plain-vanilla-Overworld {@link BiomeSource} -- see
     * {@code NetherFloorOverworldGameTests#loadTerrainTestDimension}'s
     * Javadoc for why a vanilla-only biome source silently breaks that
     * split regardless of Y.
     */
    private static ServerLevel loadTerrainTestDimension(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        ResourceKey<net.minecraft.world.level.levelgen.presets.WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        net.minecraft.world.level.levelgen.presets.WorldPreset preset =
                registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        net.minecraft.world.level.levelgen.WorldDimensions dims = preset.createWorldDimensions();
        net.minecraft.world.level.dimension.LevelStem overworldStem = dims.get(net.minecraft.world.level.dimension.LevelStem.OVERWORLD)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:overworld dimension entry"));
        if (!(overworldStem.generator() instanceof NoiseBasedChunkGenerator)) {
            throw new GameTestAssertException("nether_floor_overworld's minecraft:overworld entry is not a NoiseBasedChunkGenerator");
        }
        return loadDynamicDimension(overworld, overworldStem.generator(), "spawn_test");
    }

    private static ServerLevel loadVanillaOverworldTestDimension(ServerLevel overworld) {
        return loadDynamicTestDimension(overworld, NoiseGeneratorSettings.OVERWORLD, vanillaOverworldBiomeSource(overworld), "spawn_vanilla_test");
    }

    /**
     * MINECRAFT-612: a fixed probe Y can no longer be assumed below every
     * column's own local seam now that the default bounds span the full
     * (-64, 0) range (not a fixed +/-6 amplitude around Y=0) -- scans for
     * a column whose own seam actually leaves at least {@code marginBelowSeam}
     * blocks of room below it, then returns a point that deep below that
     * column's own seam, same technique the glowstone/ruin handlers
     * already use for real placement.
     */
    private static BlockPos findRobustBelowSeamProbe(ServerLevel level, int marginBelowSeam) {
        int minY = level.getMinBuildHeight();
        for (int x = 0; x < 512; x += 16) {
            for (int z = 0; z < 512; z += 16) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                int y = (int) Math.floor(seam) - marginBelowSeam;
                if (y >= minY + 4) {
                    return new BlockPos(x, y, z);
                }
            }
        }
        throw new GameTestAssertException(
                "No column found with at least " + marginBelowSeam + " blocks of below-seam room in a 512x512 sample");
    }

    private static List<ResourceLocation> entityTypeIds(List<MobSpawnSettings.SpawnerData> entries) {
        return entries.stream().map(data -> BuiltInRegistries.ENTITY_TYPE.getKey(data.type)).toList();
    }

    // --- Mob spawn candidate list (LevelEvent.PotentialSpawns) ---

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void belowZeroInPresetAddsNetherWastesMonsters(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        try {
            // MINECRAFT-612: a fixed (0,-10,0) probe assumed the old fixed
            // +/-6 seam amplitude, where Y=-10 was guaranteed below ANY
            // column's seam. The default bounds now span the full
            // (-64, 0) range, so column (0,0)'s own seam can sit anywhere
            // in it -- find a column with real below-seam room instead of
            // assuming a fixed probe stays valid everywhere.
            BlockPos probe = findRobustBelowSeamProbe(level, 10);
            LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                    level, MobCategory.MONSTER, probe, WeightedRandomList.create());
            NeoForge.EVENT_BUS.post(event);

            List<ResourceLocation> added = entityTypeIds(event.getSpawnerDataList());
            boolean hasNetherMob = added.contains(ResourceLocation.withDefaultNamespace("ghast"))
                    || added.contains(ResourceLocation.withDefaultNamespace("zombified_piglin"))
                    || added.contains(ResourceLocation.withDefaultNamespace("magma_cube"));
            if (!hasNetherMob) {
                throw new GameTestAssertException(
                        "Expected a real nether_wastes monster (ghast/zombified_piglin/magma_cube) below Y=0 in the preset, got " + added);
            }
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aboveZeroInPresetAddsNoNetherMonsters(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        try {
            LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                    level, MobCategory.MONSTER, new BlockPos(0, 80, 0), WeightedRandomList.create());
            NeoForge.EVENT_BUS.post(event);

            if (!event.getSpawnerDataList().isEmpty()) {
                throw new GameTestAssertException(
                        "Expected no mob candidates added above Y=0 in the preset (vanilla Overworld spawn rules untouched), got "
                                + entityTypeIds(event.getSpawnerDataList()));
            }
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void belowZeroInVanillaOverworldAddsNoNetherMonsters(GameTestHelper helper) {
        ServerLevel level = loadVanillaOverworldTestDimension(helper.getLevel());
        try {
            LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                    level, MobCategory.MONSTER, new BlockPos(0, -10, 0), WeightedRandomList.create());
            NeoForge.EVENT_BUS.post(event);

            if (!event.getSpawnerDataList().isEmpty()) {
                throw new GameTestAssertException(
                        "Expected a normal minecraft:overworld generator (same Y<0, different generator settings) to be left untouched, got "
                                + entityTypeIds(event.getSpawnerDataList()));
            }
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nonMonsterCategoryIsNeverWidened(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        try {
            LevelEvent.PotentialSpawns event = new LevelEvent.PotentialSpawns(
                    level, MobCategory.CREATURE, new BlockPos(0, -10, 0), WeightedRandomList.create());
            NeoForge.EVENT_BUS.post(event);

            if (!event.getSpawnerDataList().isEmpty()) {
                throw new GameTestAssertException("Expected non-MONSTER categories to be left untouched below Y=0, got "
                        + entityTypeIds(event.getSpawnerDataList()));
            }
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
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

    /** Every glowstone block found in the sampled chunks, for contour-relative assertions (MINECRAFT-608). */
    private static List<BlockPos> findAllGlowstone(ServerLevel level, List<ChunkPos> chunkPositions, int minY, int maxYExclusive) {
        List<BlockPos> found = new ArrayList<>();
        for (ChunkPos chunkPos : chunkPositions) {
            for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
                for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
                    for (int y = minY; y < maxYExclusive; y++) {
                        if (level.getBlockState(new BlockPos(x, y, z)).is(Blocks.GLOWSTONE)) {
                            found.add(new BlockPos(x, y, z));
                        }
                    }
                }
            }
        }
        return found;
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
        try {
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
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * MINECRAFT-608 review follow-up (John, comment 57424): "somewhere
     * below Y=0" alone would still pass a flat-Y=0 implementation, and
     * proving a raised ceiling via actual natural placement depends on the
     * handler's own random per-attempt Y draw happening to land in a
     * (sometimes narrow) raised band -- confirmed seed-dependent on hosted
     * run 47644076129, where it simply didn't happen that run. Per John's
     * direction ("use a controlled placement check... verify the checks
     * fail under the prior flat rule"), this instead directly asserts the
     * real, deterministic ceiling-RANGE computation itself
     * ({@link NetherFloorGlowstoneHandler#belowSeamRange}) -- the exact
     * code {@code decorate} calls per attempt -- rather than depending on
     * whether natural RNG happened to land inside it.
     *
     * <p>Deterministic, not seed-dependent: for ANY terrain seed, this
     * scans until it finds a column with a clearly raised local seam and
     * one with a clearly lowered local seam (always findable --
     * {@code seamHeight}'s range is fixed and symmetric, see
     * {@code NetherFloorOverworldGameTests#materialTracksLocalSeamOnPositiveAndNegativeContours}
     * for the same technique), then asserts the computed range's implied
     * ceiling ({@code minY + range}) is strictly ABOVE 0 for the raised
     * column and strictly BELOW 0 for the lowered one. This fails
     * immediately under the prior flat rule, whose range was the constant
     * {@code -minY} (ceiling always exactly Y=0, never above or below it)
     * regardless of column.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void glowstoneCeilingRangeTracksLocalSeamDeterministically(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        int minY = level.getMinBuildHeight();
        // MINECRAFT-612: these were originally +/-3 against a fixed +/-6
        // seam amplitude around Y=0. The default bounds now span the full
        // (DEFAULT_LOWER_Y, DEFAULT_UPPER_Y) = (-64, 0) range, whose
        // midpoint is -32, not 0 -- both the thresholds and the "strictly
        // above/below" baseline below are re-centered on that midpoint.
        double midpoint = (NetherFloorOverworldPreset.DEFAULT_LOWER_Y + NetherFloorOverworldPreset.DEFAULT_UPPER_Y) / 2.0;
        double raisedThreshold = midpoint + 16.0;
        double loweredThreshold = midpoint - 16.0;
        boolean foundRaised = false;
        boolean foundLowered = false;

        // MINECRAFT-608 review follow-up: a 32x32-chunk (512-block) sample
        // found no column at all with |seamHeight| >= 3 on hosted run
        // 47646753343 -- the real, large-scale vanilla continentalness
        // density function this seam is built from rarely swings anywhere
        // near its extremes within a modest area, so a correspondingly
        // wider (but still cheap -- this only evaluates a density
        // function, no real chunk generation) search is needed to
        // reliably find genuinely raised/lowered columns on any seed.
        for (int x = -2048; x <= 2048 && !(foundRaised && foundLowered); x += 64) {
            for (int z = -2048; z <= 2048 && !(foundRaised && foundLowered); z += 64) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                boolean isRaisedCandidate = !foundRaised && seam >= raisedThreshold;
                boolean isLoweredCandidate = !foundLowered && seam <= loweredThreshold;
                if (!isRaisedCandidate && !isLoweredCandidate) {
                    continue;
                }

                int range = NetherFloorGlowstoneHandler.belowSeamRange(level, x, z, minY + 4);
                int actualCeiling = minY + 4 + range;
                // The real regression check: under the prior flat rule the
                // ceiling was the constant 0 for every column. A raised
                // column's ceiling must come out strictly above the
                // default range's own midpoint, and a lowered column's
                // strictly below it -- either direction fails immediately
                // against a ceiling that never actually tracks the seam.
                if (isRaisedCandidate && actualCeiling <= midpoint) {
                    throw new GameTestAssertException(
                            "At (" + x + "," + z + "), seamHeight=" + seam + " (raised) but belowSeamRange implies a ceiling of "
                                    + actualCeiling + ", not strictly above the default range's own midpoint " + midpoint);
                }
                if (isLoweredCandidate && actualCeiling >= midpoint) {
                    throw new GameTestAssertException(
                            "At (" + x + "," + z + "), seamHeight=" + seam + " (lowered) but belowSeamRange implies a ceiling of "
                                    + actualCeiling + ", not strictly below the default range's own midpoint " + midpoint);
                }
                if (isRaisedCandidate) {
                    foundRaised = true;
                }
                if (isLoweredCandidate) {
                    foundLowered = true;
                }
            }
        }

        if (!foundRaised) {
            throw new GameTestAssertException("No column with seamHeight >= " + raisedThreshold + " found in a 64x64-chunk (4096-block-span) sample");
        }
        if (!foundLowered) {
            throw new GameTestAssertException("No column with seamHeight <= " + loweredThreshold + " found in a 64x64-chunk (4096-block-span) sample");
        }

        helper.succeed();
    }

    /**
     * MINECRAFT-608 review follow-up (comment 7456561102 #2): "never above
     * Y=0" alone would also pass the OLD flat-Y=0 implementation, and
     * wouldn't catch a leak/miss specifically inside the +/-6 contour band.
     * Checks every actual placed glowstone block against its OWN column's
     * local {@link NetherFloorOverworldPreset#seamHeight} -- the real,
     * deterministic, contour-relative invariant -- instead of a shared
     * flat Y=0 (which the handler no longer even uses).
     *
     * <p>MINECRAFT-612 review follow-up: {@code findAllGlowstone} below
     * scans the full {@code [level.getMinBuildHeight(), level.getMaxBuildHeight())}
     * range with no window of its own, so this already exercises a
     * violator found arbitrarily far above a column's seam -- not just
     * one within a fixed margin -- covering both of
     * {@code NetherFloorGlowstoneHandler}'s cleanup routes
     * unconditionally. No separate narrower-margin regression test is
     * needed on top of this one.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void glowstoneNeverAppearsAboveLocalSeamInPreset(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        try {
            List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

            List<BlockPos> allGlowstone = findAllGlowstone(level, chunkPositions, level.getMinBuildHeight(), level.getMaxBuildHeight());
            if (allGlowstone.isEmpty()) {
                throw new GameTestAssertException("Expected natural glowstone somewhere across a "
                        + SAMPLE_CHUNKS_PER_AXIS + "x" + SAMPLE_CHUNKS_PER_AXIS + " chunk sample in the preset, found none");
            }
            for (BlockPos pos : allGlowstone) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, pos.getX(), pos.getZ());
                if (pos.getY() >= seam) {
                    throw new GameTestAssertException(
                            "Glowstone at " + pos + " is at/above its own column's local seamHeight " + seam
                                    + " -- this slice must never alter generation above the contour");
                }
            }
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void glowstoneNeverAppearsInVanillaOverworld(GameTestHelper helper) {
        ServerLevel level = loadVanillaOverworldTestDimension(helper.getLevel());
        try {
            int minY = level.getMinBuildHeight();

            List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

            for (ChunkPos chunkPos : chunkPositions) {
                if (chunkHasGlowstone(level, chunkPos, minY, level.getMaxBuildHeight())) {
                    throw new GameTestAssertException(
                            "Found glowstone in a normal minecraft:overworld generator at chunk " + chunkPos
                                    + " -- the glowstone handler must never fire for a generator that isn't the registered nether_floor_overworld settings");
                }
            }
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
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
        try {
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
        } finally {
            // Unload deferred to succeedAfterUnload below -- see its Javadoc for the real
            // POI/SectionStorage race (comment 57385) unloading in this same tick caused.
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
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

    /** Regression guard for the sharing assumption {@link MobSpawningRuleScope}'s Javadoc relies on. */
    private static void assertSharedMobSpawningRule(ServerLevel a, ServerLevel b) {
        boolean aValue = a.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        boolean bValue = b.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);
        if (aValue != bValue) {
            throw new GameTestAssertException("Assumption violated: RULE_DOMOBSPAWNING is not shared between "
                    + a.dimension().location() + " (" + aValue + ") and " + b.dimension().location() + " (" + bValue
                    + ") -- each level needs its own enter/exit, not one shared call.");
        }
    }

    /**
     * Jira follow-up (CI run 47570352662): exercises
     * {@link MobSpawningRuleScope} directly through all three real exit-path
     * shapes {@code naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld}
     * uses (success, failure, and a scheduled timeout safety net), AND the
     * actual overlapping-caller scenario that caused the real regression
     * this class was introduced to fix: a second, concurrently-held scope
     * (simulating two real natural-run GameTest methods active in the same
     * process) must keep the rule enabled until BOTH callers have exited,
     * not just the first -- the original, now-removed capture/restore
     * version of this test could not express or catch that case at all,
     * since it only ever modeled one caller at a time.
     *
     * <p>Self-review follow-up (this fix's own first attempt): an earlier
     * revision of this test asserted {@code RULE_DOMOBSPAWNING} must be
     * {@code false} when this test STARTS. That assumption is simply wrong
     * once real, long-running natural-run tests
     * ({@code naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld},
     * MINECRAFT-606's {@code naturalSurvivalRunProducesRealNetherMonsterInRealBiomes})
     * can legitimately already hold {@link MobSpawningRuleScope} open when
     * this short test happens to start concurrently with them -- confirmed
     * directly: this test failed its own "already true" setup check in a
     * real run once both natural-run tests existed in the same process,
     * which is expected/correct {@link MobSpawningRuleScope} behavior, not
     * a leak.
     *
     * <p>A second self-review pass caught a further, subtler version of
     * the same mistake: even comparing the physical
     * {@code RULE_DOMOBSPAWNING} boolean against a "baseline" captured at
     * this test's own start is unsafe across any tick boundary (i.e. for
     * Path 3's scheduled {@code runAtTickTime} checks, which are not
     * atomic with this method's own synchronous start) -- a real,
     * unrelated, still-running natural-run test could legitimately call
     * its OWN {@code enter} in between, which would make the physical
     * rule stay {@code true} even after this test's own enter/exit pairs
     * are perfectly balanced, for a reason that has nothing to do with
     * this test. Within a single, synchronous, non-yielding stretch of
     * code (Path 1 and Path 2 below, which never cross a
     * {@code runAtTickTime} boundary) no other GameTest method's callback
     * can interleave, so comparing the physical rule directly is safe
     * there. Path 3's cross-tick checks instead compare
     * {@link MobSpawningRuleScope#activeCount()} (this test's own net
     * contribution to the shared counter) against its own value captured
     * before this test's two {@code enter} calls -- a check that stays
     * correct no matter what other, unrelated GameTest methods are
     * concurrently doing with that same shared counter in between.
     *
     * <p>Jira follow-up (comment 57375): even the relative,
     * {@code activeCount()}-based check above remains provably exposed to
     * one legitimate scenario -- a real natural-run test
     * ({@code naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld}
     * or MINECRAFT-606's own) STARTING for the first time during this
     * test's own Path 3 tick window, which changes the shared counter by a
     * delta this test cannot distinguish from a real bug -- confirmed
     * directly by a real, reproducible CI/local failure
     * ("activeCount() at 2, expected ... 1") even after the
     * {@code activeCount()} fix above. The 1.21.1 GameTest runner
     * (`TestRunContext`) processes one named {@code batch} fully to
     * completion before starting the next, so giving each of this
     * guard test and both real natural-run tests its own distinct
     * {@code batch} (rather than sharing the implicit {@code "defaultBatch"}
     * every other test in this repo uses) guarantees none of the three
     * {@code RULE_DOMOBSPAWNING} mutators can ever be concurrently active
     * with one another -- closing this scenario structurally, not just
     * statistically.
     */
    @GameTest(template = "empty", timeoutTicks = 100, batch = "mobSpawningRuleGuard")
    public static void mobSpawningRuleIsRestoredAfterEachExitPath(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        MinecraftServer server = helper.getLevel().getServer();
        boolean baseline = level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);

        // Path 1: the "succeedWhen found it" shape -- enter, then exit inline.
        // Synchronous with the baseline capture above (no tick boundary crossed),
        // so comparing the physical rule directly is safe here.
        MobSpawningRuleScope.enter(level, server);
        if (!level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            helper.fail("MobSpawningRuleScope.enter did not enable RULE_DOMOBSPAWNING");
            return;
        }
        MobSpawningRuleScope.exit(level, server);
        if (level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING) != baseline) {
            helper.fail("Path 1 (success-style exit) left RULE_DOMOBSPAWNING different from this test's own baseline (" + baseline + ")");
            return;
        }

        // Path 2: the "failIf found a violation" shape -- enter, then exit inline.
        MobSpawningRuleScope.enter(level, server);
        MobSpawningRuleScope.exit(level, server);
        if (level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING) != baseline) {
            helper.fail("Path 2 (failure-style exit) left RULE_DOMOBSPAWNING different from this test's own baseline (" + baseline + ")");
            return;
        }

        // Path 3: two OVERLAPPING scopes (simulating two real, concurrently-running
        // natural-run GameTest methods both holding this open at once) -- the first
        // exits via a scheduled runAtTickTime safety net (same shape the real tests
        // use); the rule must stay enabled while the second scope is still active
        // (true unconditionally here, regardless of baseline, since this test's own
        // still-outstanding second enter() alone guarantees it); only once the second
        // also exits must this test's own net contribution to the shared counter
        // return to zero -- checked via activeCount(), not the physical rule, since
        // this spans a real tick boundary another test's own activity could interleave.
        int countBeforePath3 = MobSpawningRuleScope.activeCount();
        MobSpawningRuleScope.enter(level, server);
        MobSpawningRuleScope.enter(level, server);
        long enabledAtTick = helper.getTick();
        helper.runAtTickTime(enabledAtTick + 5, () -> {
            MobSpawningRuleScope.exit(level, server);
            if (!level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
                helper.fail("Path 3: the rule was disabled while a second, overlapping scope was still active -- "
                        + "this is exactly the cross-test race MobSpawningRuleScope exists to prevent");
            }
        });
        helper.runAtTickTime(enabledAtTick + 10, () -> {
            MobSpawningRuleScope.exit(level, server);
            if (MobSpawningRuleScope.activeCount() != countBeforePath3) {
                helper.fail("Path 3 (after both overlapping scopes exited) left MobSpawningRuleScope.activeCount() at "
                        + MobSpawningRuleScope.activeCount() + ", expected it back at this test's own pre-Path-3 count (" + countBeforePath3 + ")");
                return;
            }
            helper.succeed();
        });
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

    /**
     * Jira follow-up (comment 57382): a real GameTestServer shutdown hang
     * was root-caused (via a real {@code jstack} thread dump, reproduced
     * locally) to {@code MinecraftServer#stopServer} synchronously saving
     * every dirty chunk in every throwaway dynamic dimension this whole
     * test suite creates and never unloads -- real, slow, single-threaded
     * disk I/O (not a true deadlock: the responsible thread was observed
     * actively writing a real region file, just with an enormous backlog
     * built up across this many never-cleaned-up chunks). The
     * {@code TicketType.FORCED} region ticket {@link #generateAndForceTickChunkGrid}
     * adds was never removed, which both keeps those chunks loaded/dirty
     * for the rest of the run and (via {@code forceTicks=true}) keeps them
     * ticking indefinitely -- removing it the moment this test is done
     * with them directly shrinks that shutdown backlog instead of leaving
     * it to accumulate for the whole remaining run.
     */
    private static void releaseForceTickChunkGrid(ServerLevel level, BlockPos center, int radiusChunks) {
        ChunkPos centerChunk = new ChunkPos(center);
        int ticketDistance = radiusChunks + 3;
        level.getChunkSource().removeRegionTicket(TicketType.FORCED, centerChunk, ticketDistance, centerChunk, true);
    }

    /**
     * Discards a throwaway dynamic test dimension outright (rather than
     * leaving it loaded until the whole {@code ./gradlew runGameTestServer}
     * process finally shuts down) -- see {@link #releaseForceTickChunkGrid}'s
     * Javadoc for the real shutdown-hang this directly addresses. Safe to
     * call even if a {@code FakePlayerFactory} player is still "in" this
     * level: {@link PlayerRemover#DEFAULT} handles removing/relocating any
     * remaining players as part of the unload.
     */
    private static void unloadTestDimension(MinecraftServer server, ServerLevel level) {
        DynamicDimensionRegistry.from(server).unloadDynamicDimension(level.dimension().location(), PlayerRemover.DEFAULT);
    }

    /**
     * Jira follow-up (comment 57385, John's real root-cause): unloading a
     * dynamic test dimension in the SAME tick as a block-state change that
     * is still asynchronously queuing a {@code PoiManager.add} (point-of-
     * interest tracking, fired from {@code ServerLevel.onBlockStateChange}
     * -- including as part of a chunk's own generation pipeline, not only
     * explicit block edits) can close/invalidate that POI's underlying
     * {@code SectionStorage} while the queued write is still in flight.
     * That write then blocks forever on {@code CompletableFuture.join()}
     * against torn-down storage -- a real, reproducible deadlock (two
     * matching {@code jcmd Thread.print} dumps, both in
     * {@code SectionStorage.readColumn}), not the earlier, different
     * save-backlog slowness this same investigation also found.
     *
     * <p>Fix: never unload in the same tick a test's own success condition
     * fires. This defers both the unload AND {@code helper.succeed()} by
     * {@link #UNLOAD_SETTLE_TICKS} real ticks, during which the test is
     * still actively ticking (not yet resolved) -- giving any queued
     * chunk/POI I/O from this test's own generation a real chance to drain
     * via ordinary tick processing before storage is torn down.
     */
    private static final int UNLOAD_SETTLE_TICKS = 5;

    private static void succeedAfterUnload(GameTestHelper helper, MinecraftServer server, ServerLevel... levels) {
        long settleAtTick = helper.getTick() + UNLOAD_SETTLE_TICKS;
        helper.runAtTickTime(settleAtTick, () -> {
            for (ServerLevel level : levels) {
                unloadTestDimension(server, level);
            }
            helper.succeed();
        });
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
     *
     * <p>Jira follow-up (comment 57375): runs in its own named {@code batch}
     * (not the shared {@code "defaultBatch"}) so the 1.21.1 GameTest runner
     * never runs it concurrently with the other two
     * {@code RULE_DOMOBSPAWNING}-mutating tests
     * ({@code mobSpawningRuleIsRestoredAfterEachExitPath}, MINECRAFT-606's
     * {@code naturalSurvivalRunProducesRealNetherMonsterInRealBiomes}) --
     * see {@code mobSpawningRuleIsRestoredAfterEachExitPath}'s Javadoc for
     * the real, reproducible cross-test interference this fixes.
     */
    @GameTest(template = "empty", timeoutTicks = 2500, batch = "mc605NaturalSurvivalRun")
    public static void naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld(GameTestHelper helper) {
        ServerLevel terrain = loadTerrainTestDimension(helper.getLevel());
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        MinecraftServer server = helper.getLevel().getServer();
        server.setDifficulty(Difficulty.NORMAL, true);
        terrain.setSpawnSettings(true, true);
        vanilla.setSpawnSettings(true, true);
        // RULE_DOMOBSPAWNING is one shared server-wide rule (see MobSpawningRuleScope's
        // Javadoc) that other, concurrently-running GameTest methods in this same
        // process (MINECRAFT-606's own natural-run test included) may ALSO be holding
        // open at the same time -- enter/exit reference-counts instead of capturing a
        // value, so this stays correct regardless of that overlap. exitOnce guards
        // against this test's own three resolution paths (safety net, failIf, succeedWhen)
        // each calling exit() more than once for the single enter() below.
        MobSpawningRuleScope.enter(terrain, server);
        BlockPos belowZeroCenter = new BlockPos(0, -40, 0);
        BlockPos aboveZeroCenter = new BlockPos(400, 80, 400);
        BlockPos vanillaBelowZeroCenter = new BlockPos(0, -40, 0);
        // Jira follow-up (comment 57383/57384): John's own paired-snapshot diff isolated this
        // test's own spawn_test_/spawn_vanilla_test_ dimensions as the last (and heaviest) real
        // chunk-save work still draining at shutdown -- radius 2 (down from 3, matching
        // MINECRAFT-606's own natural-run test) still keeps real entity-ticking active well
        // past vanilla's 24-block min hostile-spawn distance, shrinking this test's own forced
        // (and therefore force-ticked, dirtied, and eventually saved) chunk footprint.
        int radiusChunks = 2;
        assertSharedMobSpawningRule(terrain, vanilla);

        generateAndForceTickChunkGrid(terrain, belowZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(terrain, aboveZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(vanilla, vanillaBelowZeroCenter, radiusChunks);

        LOGGER.info("MINECRAFT-605 natural-run diagnostic: isNaturalSpawningAllowed center={}, edge={}, farOutside={}; worldSurfaceHeight(0,0)={}, minBuildHeight={}",
                terrain.isNaturalSpawningAllowed(new ChunkPos(belowZeroCenter)),
                terrain.isNaturalSpawningAllowed(new ChunkPos(new BlockPos(belowZeroCenter.getX() + radiusChunks * 16, belowZeroCenter.getY(), belowZeroCenter.getZ()))),
                terrain.isNaturalSpawningAllowed(new ChunkPos(new BlockPos(belowZeroCenter.getX() + (radiusChunks + 10) * 16, belowZeroCenter.getY(), belowZeroCenter.getZ()))),
                terrain.getChunkSource().getChunk(0, 0, ChunkStatus.FULL, true).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, 0, 0),
                terrain.getMinBuildHeight());

        var positivePlayer = newSurvivalFakePlayer(terrain, "NaturalRunPositive", belowZeroCenter);
        var aboveZeroPlayer = newSurvivalFakePlayer(terrain, "NaturalRunAboveZeroControl", aboveZeroCenter);
        var vanillaPlayer = newSurvivalFakePlayer(vanilla, "NaturalRunVanillaControl", vanillaBelowZeroCenter);

        // RULE_DOMOBSPAWNING is one shared server-wide rule (see MobSpawningRuleScope's
        // Javadoc) that other, concurrently-running GameTest methods in this same
        // process (MINECRAFT-606's own natural-run test included) may ALSO be holding
        // open at the same time -- enter/exit reference-counts instead of capturing a
        // value, so this stays correct regardless of that overlap. exitOnce guards
        // against this test's own three resolution paths (safety net, failIf, succeedWhen)
        // each calling exit() more than once for the single enter() above.
        AtomicBoolean exited = new AtomicBoolean(false);
        Runnable exitOnce = () -> {
            if (exited.compareAndSet(false, true)) {
                MobSpawningRuleScope.exit(terrain, server);
                // Jira follow-up (comment 57382): release the forced-tick tickets and
                // discard both throwaway dimensions as soon as this test is actually
                // done with them, instead of leaving them loaded (and dirty) for the
                // rest of the run -- see releaseForceTickChunkGrid/unloadTestDimension's
                // Javadoc for the real shutdown hang this fixes.
                releaseForceTickChunkGrid(terrain, belowZeroCenter, radiusChunks);
                releaseForceTickChunkGrid(terrain, aboveZeroCenter, radiusChunks);
                releaseForceTickChunkGrid(vanilla, vanillaBelowZeroCenter, radiusChunks);
                // Self-review follow-up (comment 57382's own fix attempt): discard the
                // FakePlayers BEFORE unloading their dimensions. DynamicDimensionRegistry's
                // own PlayerRemover.DEFAULT (used by unloadTestDimension below) calls real
                // network-facing methods (ServerPlayer#sendSystemMessage, a real respawn
                // teleport) on any player still in the level being unloaded -- exactly the
                // documented FakePlayer/null-channel limitation this repo's own GameTest
                // fixtures already work around elsewhere, but this time from code outside
                // any single @GameTest method's own exception handling, so it crashed the
                // entire server tick loop instead of just failing one test (reproduced
                // locally: "Encountered an unexpected exception" / "Game test server
                // crashed" with the exact known null-channel NullPointerException). With no
                // players left in the level, PlayerRemover is never invoked at all.
                positivePlayer.discard();
                aboveZeroPlayer.discard();
                vanillaPlayer.discard();
                unloadTestDimension(server, terrain);
                unloadTestDimension(server, vanilla);
            }
        };

        // Diagnostic finding (this head): scanning a radiusChunks=3 volume (up to ~107x107x384
        // blocks for the above-zero control) via regionHasGlowstone/regionHasNetherMonster on
        // EVERY tick -- which is what a bare succeedWhen/failIf criterion does -- made the server
        // fall 500+ ticks behind real time every run. That starves NaturalSpawner of real wall-clock
        // ticking just as badly as it starves the scan itself, so every prior timeout in this test
        // is inconclusive, not a confirmed negative. Throttling the expensive scans to once every
        // SCAN_PERIOD_TICKS keeps the server at real speed.
        // Safety-net exit in case this test times out without hitting either
        // branch below (both branches also exit inline, right before they resolve;
        // exitOnce makes whichever of these three fires first the only one that counts).
        helper.runAtTickTime(2499, exitOnce);

        // Jira follow-up (comment 57385): neither path below resolves the test
        // the same tick its condition is first detected -- see succeedAfterUnload's
        // Javadoc for the real POI/SectionStorage deadlock that caused (unloading in
        // the same tick as a block-state change still queuing async POI work). Both
        // instead schedule the actual cleanup+resolution a few real ticks later,
        // during which the test keeps ticking normally (not yet resolved).
        AtomicBoolean failureScheduled = new AtomicBoolean(false);
        AtomicBoolean successScheduled = new AtomicBoolean(false);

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
            if (failureScheduled.compareAndSet(false, true)) {
                helper.runAtTickTime(helper.getTick() + UNLOAD_SETTLE_TICKS, () -> {
                    exitOnce.run();
                    helper.fail("A negative control violated (glowstone/Nether monster leaked above Y=0 or into plain vanilla minecraft:overworld)");
                });
            }
            throw new GameTestAssertException("negative-control violation found, settling before failing");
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
            if (successScheduled.compareAndSet(false, true)) {
                LOGGER.info("MINECRAFT-605 natural-run: observed a real natural nether monster below Y=0 at tick {}", helper.getTick());
                helper.runAtTickTime(helper.getTick() + UNLOAD_SETTLE_TICKS, () -> {
                    exitOnce.run();
                    helper.succeed();
                });
            }
            throw new GameTestAssertException("positive found, settling before succeeding");
        });
    }

    private static final int SCAN_PERIOD_TICKS = 20;
}
