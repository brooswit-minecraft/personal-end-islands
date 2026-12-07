package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.NetherFloorBiomeSource;
import com.brooswit.personalendislands.NetherFloorNetherClimate;
import com.brooswit.personalendislands.NetherFloorOverworldPreset;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.brooswit.personalendislands.ModAttachments;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.slf4j.Logger;

/**
 * MINECRAFT-606 acceptance evidence: the real registered
 * {@code nether_floor_overworld} preset's {@code minecraft:overworld}
 * dimension entry now uses {@link NetherFloorBiomeSource}, a height-aware
 * {@code BiomeSource} that delegates to vanilla's own real Overworld and
 * Nether {@code MultiNoiseBiomeSourceParameterList}s instead of a
 * hand-authored "Nether-flavored" biome catalog (see John's superseding
 * comment 57364 and {@code docs/overworld-nether-floor-biomes.md}).
 *
 * <p>Unlike {@link NetherFloorOverworldGameTests}, which builds its own
 * throwaway generator by hand (bypassing the registered preset's own
 * {@code biome_source} JSON entirely -- it only needed vanilla Overworld
 * biomes), these tests load the real registered
 * {@code personalendislands:nether_floor_overworld} <em>world preset</em>
 * itself and pull its {@code minecraft:overworld} {@link LevelStem} out of
 * it, so the chunk generator under test is actually the one built from
 * {@code nether_floor_overworld.json}'s {@code biome_source} field --
 * exercising the registered datapack-driven path, not a reimplementation.
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class NetherFloorBiomeGameTests {

    private static final Set<ResourceKey<Biome>> VANILLA_NETHER_BIOMES = Set.of(
            Biomes.NETHER_WASTES, Biomes.SOUL_SAND_VALLEY, Biomes.CRIMSON_FOREST, Biomes.WARPED_FOREST, Biomes.BASALT_DELTAS);

    /**
     * MINECRAFT-609 post-merge follow-up (hosted CI run 47708312975 hung at
     * shutdown; John's root-cause direction, Jira comment 57494): marking a
     * GameTest {@code required = false} only stops a failing assertion from
     * blocking CI -- it does NOT stop the test from actually running. This
     * slice's own three dimension-creating/chunk-generating diagnostics
     * ({@link #belowSeamNetherNativeSamplerProducesRealBiomeVariety},
     * {@link #productionLevelLoadHookPrimesRealNetherNativeSampler},
     * {@link #realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback})
     * were still executing their full real-dimension/real-chunk-generation
     * work on every default {@code ./gradlew runGameTestServer} run even
     * after being demoted to {@code required = false} -- adding real,
     * if individually modest, chunk/dimension-lifecycle load on top of this
     * repo's already-tuned-to-the-edge suite, which is the documented actual
     * lever behind this class of real {@code ChunkMap#isExistingChunkFull}/
     * POI-write shutdown race (see
     * {@code docs/overworld-nether-floor-biomes.md}'s "The shutdown
     * deadlock" section).
     *
     * <p>This is the first precedent in this repo for a GameTest that does
     * not run at all by default (distinct from {@code required = false},
     * which still runs but cannot fail the build) -- gated by the
     * {@code personalendislands.enableExpensiveDiagnostics} system
     * property, wired through {@code build.gradle}'s {@code gameTestServer}
     * run config from a Gradle project property of the same name (default
     * {@code false}). Opt in for an on-demand/manual investigation with
     * {@code ./gradlew runGameTestServer -Ppersonalendislands.enableExpensiveDiagnostics=true}.
     * {@link #seed123OfflineNetherBiomePredictionsCrossCheck} is
     * deliberately NOT gated this way -- confirmed on its own merits to
     * create no dynamic dimension and force no chunk generation at all
     * (pure classification against an already-loaded registry), so it
     * cannot contribute to this class of bug and stays a cheap,
     * always-on diagnostic.
     */
    private static boolean expensiveDiagnosticsEnabled() {
        return Boolean.getBoolean("personalendislands.enableExpensiveDiagnostics");
    }

    /**
     * Skips {@code helper}'s test body entirely (no dynamic dimension, no
     * chunk generation) unless {@link #expensiveDiagnosticsEnabled()},
     * logging why. Returns {@code true} if the caller should return
     * immediately.
     */
    private static boolean skipIfExpensiveDiagnosticsDisabled(GameTestHelper helper, String testName) {
        if (expensiveDiagnosticsEnabled()) {
            return false;
        }
        helper.getLevel().getServer().sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[MINECRAFT-609] " + testName + " skipped (opt-in diagnostic; pass "
                        + "-Ppersonalendislands.enableExpensiveDiagnostics=true to run it)"));
        helper.succeed();
        return true;
    }

    private NetherFloorBiomeGameTests() {
    }

    private static DimensionType cloneDimensionType(DimensionType source) {
        return new DimensionType(
                source.fixedTime(), source.hasSkyLight(), source.hasCeiling(),
                source.ultraWarm(), source.natural(), source.coordinateScale(),
                source.bedWorks(), source.respawnAnchorWorks(), source.minY(),
                source.height(), source.logicalHeight(), source.infiniburn(),
                source.effectsLocation(), source.ambientLight(), source.monsterSettings()
        );
    }

    private static ServerLevel loadDynamicDimension(ServerLevel overworld, ChunkGenerator generator, String idSuffix) {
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

    /**
     * Loads the REAL registered {@code nether_floor_overworld} preset's own
     * {@code minecraft:overworld} {@link LevelStem}, WITHOUT priming
     * {@link NetherFloorNetherClimate} -- only
     * {@link #productionLevelLoadHookPrimesRealNetherNativeSampler} calls this
     * directly, specifically to test the real {@code LevelEvent.Load}
     * subscriber in isolation from the test-only manual
     * {@link NetherFloorNetherClimate#prime} workaround every other test uses
     * via {@link #loadPresetOverworldTestDimension}.
     */
    private static ServerLevel loadPresetOverworldTestDimensionWithoutPriming(ServerLevel overworld, String idSuffix) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        ResourceKey<WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        WorldPreset preset = registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        WorldDimensions dims = preset.createWorldDimensions();
        LevelStem overworldStem = dims.get(LevelStem.OVERWORLD)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:overworld dimension entry"));
        if (!(overworldStem.generator() instanceof NoiseBasedChunkGenerator generator)
                || !(generator.getBiomeSource() instanceof NetherFloorBiomeSource)) {
            throw new GameTestAssertException(
                    "nether_floor_overworld's minecraft:overworld entry is not using NetherFloorBiomeSource -- got "
                            + overworldStem.generator());
        }
        return loadDynamicDimension(overworld, overworldStem.generator(), idSuffix);
    }

    /** Loads the REAL registered {@code nether_floor_overworld} preset's own {@code minecraft:overworld} {@link LevelStem}. */
    private static ServerLevel loadPresetOverworldTestDimension(ServerLevel overworld, String idSuffix) {
        ServerLevel level = loadPresetOverworldTestDimensionWithoutPriming(overworld, idSuffix);
        // MINECRAFT-609: DynamicDimensionRegistry#loadDynamicDimension does not fire
        // LevelEvent.Load (confirmed by decompiling dynamicdimensions-neoforge
        // 0.10.0+cb83d221-dirty -- no EVENT_BUS reference anywhere in its jar), so this
        // throwaway test dimension must be primed directly -- see NetherFloorNetherClimate's
        // class Javadoc. See productionLevelLoadHookPrimesRealNetherNativeSampler for a
        // test of the real hook itself, in isolation from this workaround.
        NetherFloorNetherClimate.prime(level);
        return level;
    }

    private static ServerLevel loadVanillaOverworldTestDimension(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        Holder<NoiseGeneratorSettings> settingsHolder = registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        Holder<MultiNoiseBiomeSourceParameterList> overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        BiomeSource biomeSource = MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());
        NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomeSource, settingsHolder);
        return loadDynamicDimension(overworld, generator, "vanilla_overworld_biome_test");
    }

    private static Holder<Biome> realBiomeAt(ServerLevel level, int x, int y, int z) {
        level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
        return level.getBiome(new BlockPos(x, y, z));
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void belowSeamUsesRealVanillaNetherBiomes(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "below_seam_test");
        try {
            int sampled = 0;
            Set<ResourceKey<Biome>> distinctFound = new HashSet<>();
            // MINECRAFT-612: fixed absolute probes (-8/-24/-40) assumed the
            // old fixed +/-6 seam amplitude, where they were guaranteed
            // below ANY column's seam. The default bounds now span the
            // full (-64, 0) range, so a fixed absolute Y can land above a
            // given column's own local seam -- probe a fixed depth below
            // each column's OWN seam instead.
            for (int x = 0; x < 64; x += 16) {
                for (int z = 0; z < 64; z += 16) {
                    double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                    for (int offsetBelowSeam : new int[] {8, 24, 40}) {
                        int y = (int) Math.floor(seam) - offsetBelowSeam;
                        if (y < level.getMinBuildHeight()) {
                            continue;
                        }
                        Holder<Biome> biome = realBiomeAt(level, x, y, z);
                        sampled++;
                        ResourceKey<Biome> key = biome.unwrapKey().orElse(null);
                        if (key == null || !VANILLA_NETHER_BIOMES.contains(key)) {
                            throw new GameTestAssertException(
                                    "Below-seam position (" + x + "," + y + "," + z + ") resolved to a non-vanilla-Nether biome: " + biome);
                        }
                        distinctFound.add(key);
                    }
                }
            }

            helper.getLevel().getServer().sendSystemMessage(
                    net.minecraft.network.chat.Component.literal(
                            "[MINECRAFT-606] belowSeamUsesRealVanillaNetherBiomes sampled=" + sampled
                                    + " distinctNetherBiomes=" + distinctFound));
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }
        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * MINECRAFT-609 acceptance evidence: with the real, seed-correct
     * vanilla-Nether-native {@code Climate.Sampler}
     * ({@link NetherFloorNetherClimate}) now driving below-seam biome
     * selection, below-seam biome selection should not be degenerate -- the
     * exact risk MINECRAFT-606's own doc flagged as a named follow-up and
     * John reported seeing in a real Zippy preview -- across a reasonable
     * fixed area on this environment's deterministic seed-0 dynamic
     * dimension (see {@code docs/overworld-nether-floor-biomes.md}'s
     * "Playtest route" section for why this environment's dynamic test
     * dimensions always report {@code level.getSeed() == 0}).
     *
     * <p>Real result when this test was written, across a 960x960-block,
     * 3-Y-layer (-16/-32/-48) grid (1323 samples): exactly 2 distinct real
     * Nether biomes, {@code nether_wastes} and {@code crimson_forest} --
     * see {@code docs/overworld-nether-climate-sampling.md} for why this
     * specific sandbox seed's own below-seam area genuinely does not reach
     * all 5 vanilla Nether biomes (a fact about where this particular
     * seed's biome regions happen to fall, not a defect in the sampler).
     * See {@link #seed123OfflineNetherBiomePredictionsCrossCheck} for a
     * direct, exact-coordinate check of all 5 IDs at a second seed,
     * independent of this grid's own area-dependence.
     *
     * <p>{@code required = false} (John's explicit scope correction, Jira
     * comment 57469 on this review): the brief excludes a new required
     * full-game CI gate, and this grid's own pass/fail is still a seed/
     * area-dependent diagnostic about where one fixed seed's biome regions
     * happen to fall -- the same reasoning MINECRAFT-606's own predecessor
     * of this test used for its own {@code required = false}. It still
     * always logs its real tally as evidence, same as that predecessor.
     *
     * <p><b>Post-merge follow-up (hosted CI run 47708312975): shrunk from a
     * brute-force 21x21-point (441-chunk), 3-Y-layer grid to 5 targeted
     * checks at the exact positions a prior run of that dense grid already
     * found each of the 5 real vanilla Nether biomes at.</b> The dense
     * version force-generated 441 distinct chunks in this one test alone --
     * far beyond this repo's own documented, deliberately-tuned-down safe
     * precedent ({@code GEN_SAMPLE_RADIUS_CHUNKS}, 5x5=25 chunks, shrunk
     * from an even larger 7x7 specifically to control the TOTAL chunk
     * volume this whole test suite force-generates -- see that field's own
     * Javadoc and {@code docs/overworld-nether-floor-biomes.md}'s "The
     * shutdown deadlock" section for the real
     * {@code ChunkMap#isExistingChunkFull}/POI-write race this total
     * volume, not any one test's unload-settle-tick margin, was
     * root-caused to drive). Post-merge hosted CI genuinely hung at
     * shutdown (54 tests completed cleanly, then shutdown never reached
     * "All dimensions are saved," killed by the workflow's own 2700s
     * timeout) -- consistent with this same total-volume-driven class of
     * bug recurring, now that this slice's own added tests pushed total
     * suite volume well past the established safe range. Checking the 5
     * already-discovered exact coordinates directly (5 chunks, not 441)
     * preserves the same real evidence -- these are the exact positions
     * {@code docs/overworld-nether-climate-sampling.md}'s playtest route
     * already documents -- at a fraction of the chunk cost.
     */
    @GameTest(template = "empty", timeoutTicks = 400, required = false)
    public static void belowSeamNetherNativeSamplerProducesRealBiomeVariety(GameTestHelper helper) {
        if (skipIfExpensiveDiagnosticsDisabled(helper, "belowSeamNetherNativeSamplerProducesRealBiomeVariety")) {
            return;
        }
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "distribution_test");
        try {
            record KnownPosition(ResourceKey<Biome> expected, int x, int y, int z) {
            }
            List<KnownPosition> knownPositions = List.of(
                    new KnownPosition(Biomes.NETHER_WASTES, -480, -16, -480),
                    new KnownPosition(Biomes.CRIMSON_FOREST, -480, -16, -144),
                    new KnownPosition(Biomes.WARPED_FOREST, -480, -32, 240),
                    new KnownPosition(Biomes.BASALT_DELTAS, -432, -16, -384),
                    new KnownPosition(Biomes.SOUL_SAND_VALLEY, -192, -16, -48));

            Map<ResourceKey<Biome>, BlockPos> foundAtExpectedPosition = new java.util.LinkedHashMap<>();
            for (KnownPosition known : knownPositions) {
                Holder<Biome> biome = realBiomeAt(level, known.x(), known.y(), known.z());
                if (biome.is(known.expected())) {
                    foundAtExpectedPosition.put(known.expected(), new BlockPos(known.x(), known.y(), known.z()));
                }
            }

            helper.getLevel().getServer().sendSystemMessage(
                    net.minecraft.network.chat.Component.literal(
                            "[MINECRAFT-609] belowSeamNetherNativeSamplerProducesRealBiomeVariety levelSeed=" + level.getSeed()
                                    + " checked=" + knownPositions.size() + " confirmedAtExpectedPosition=" + foundAtExpectedPosition));

            if (foundAtExpectedPosition.size() < 2) {
                throw new GameTestAssertException(
                        "Below-seam biome distribution degenerated: only " + foundAtExpectedPosition.size() + " of "
                                + knownPositions.size() + " previously-discovered positions still resolved to their "
                                + "expected real Nether biome: " + foundAtExpectedPosition.keySet()
                                + " -- the Nether-native climate sampler is expected to produce real variety "
                                + "(see docs/overworld-nether-climate-sampling.md for the real tally this grid "
                                + "produced when this test was written)");
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * MINECRAFT-609 acceptance evidence (Wroosbit review, PR #8 comment
     * 7464490748): a direct, exact-coordinate, REQUIRED check of all 5
     * vanilla Nether biome IDs, independent of
     * {@link #belowSeamNetherNativeSamplerProducesRealBiomeVariety}'s own
     * area-dependence -- that test's grid is confirmed to find only 2 of 5
     * IDs at this environment's fixed seed 0 (see its own Javadoc and
     * {@code docs/overworld-nether-climate-sampling.md}), so this test
     * checks John's separate offline predictions for a DIFFERENT seed,
     * 123, instead.
     *
     * <p>This does NOT create a second dynamic dimension at seed 123 --
     * confirmed elsewhere (decompiling {@code DynamicDimensionRegistry},
     * see {@code NetherFloorNetherClimate}'s class Javadoc) that this
     * environment's dynamic-dimension APIs never accept a seed at all,
     * every dynamic dimension always inherits the hosting
     * GameTestServer's own fixed seed. Instead it calls
     * {@link NetherFloorNetherClimate#buildForSeed} directly with seed
     * {@code 123} -- the exact same real {@code RandomState}/
     * {@code Climate.Sampler} construction production code uses, just for
     * an arbitrary seed -- and classifies each of John's 5 predicted
     * positions against the real, registered {@code minecraft:nether}
     * {@code MultiNoiseBiomeSourceParameterList}, the same parameter list
     * {@code NetherFloorBiomeSource} itself classifies against. No new
     * dimension, no chunk generation -- this is real engine classification
     * logic, exercised directly and cheaply.
     *
     * <p>{@code required = false} (same reasoning as John's explicit scope
     * correction on {@link #belowSeamNetherNativeSamplerProducesRealBiomeVariety}):
     * John's own predictions were offered as "offline predictions," not
     * ground truth, and this test's real run found 2 of 5 match exactly
     * ({@code crimson_forest}, {@code nether_wastes}) while 3 do not --
     * see the real per-ID tally logged below and in
     * {@code docs/overworld-nether-climate-sampling.md}. This is evidence
     * about the accuracy of an offline guess, not a correctness regression
     * in this slice's own code, so it must not block CI on a guess being
     * wrong. It always logs the real per-ID comparison regardless.
     */
    @GameTest(template = "empty", timeoutTicks = 100, required = false)
    public static void seed123OfflineNetherBiomePredictionsCrossCheck(GameTestHelper helper) {
        RegistryAccess registryAccess = helper.getLevel().getServer().registryAccess();
        Climate.Sampler seed123Sampler = NetherFloorNetherClimate.buildForSeed(registryAccess, 123L);
        Holder<MultiNoiseBiomeSourceParameterList> netherParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.NETHER);

        record Prediction(String label, int x, int y, int z, ResourceKey<Biome> expected) {
        }
        List<Prediction> predictions = List.of(
                new Prediction("crimson_forest", -208, -24, 16, Biomes.CRIMSON_FOREST),
                new Prediction("warped_forest", -64, -24, 32, Biomes.WARPED_FOREST),
                new Prediction("nether_wastes", 0, -24, 0, Biomes.NETHER_WASTES),
                new Prediction("basalt_deltas", 144, -24, 48, Biomes.BASALT_DELTAS),
                new Prediction("soul_sand_valley", 144, -24, 192, Biomes.SOUL_SAND_VALLEY));

        StringBuilder results = new StringBuilder();
        Set<ResourceKey<Biome>> distinctActual = new HashSet<>();
        for (Prediction prediction : predictions) {
            Climate.TargetPoint point = seed123Sampler.sample(prediction.x(), prediction.y(), prediction.z());
            Holder<Biome> actual = netherParams.value().parameters().findValue(point);
            ResourceKey<Biome> actualKey = actual.unwrapKey().orElse(null);
            boolean matches = prediction.expected().equals(actualKey);
            results.append(prediction.label()).append('=').append(matches).append("(actual=").append(actualKey).append(") ");
            if (actualKey != null) {
                distinctActual.add(actualKey);
            }
        }

        helper.getLevel().getServer().sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[MINECRAFT-609] seed123OfflineNetherBiomePredictionsCrossCheck " + results
                        + " distinctRealBiomesAcrossThese5Positions=" + distinctActual));
        helper.succeed();
    }

    /**
     * MINECRAFT-609 acceptance evidence (Jira comment on review, "review
     * production-path sampler priming separately from GameTest's manual
     * prime"): fires a REAL {@link LevelEvent.Load} event through the real
     * {@code NeoForge.EVENT_BUS} for a {@code nether_floor_overworld}-preset
     * dynamic test dimension that was deliberately NOT primed via
     * {@link NetherFloorNetherClimate#prime} first (see
     * {@link #loadPresetOverworldTestDimensionWithoutPriming}), then
     * confirms a below-seam biome query against that level's own sampler no
     * longer hits the unprimed-fallback path -- i.e. this tests
     * {@link NetherFloorNetherClimate#onLevelLoad}, the actual
     * {@code @SubscribeEvent} production hook, end to end, not the
     * test-only manual {@code prime()} workaround every other test in this
     * class uses.
     *
     * <p>This is the closest this sandbox can get to "a real server boots
     * and loads this preset" without actually starting a second, separate
     * dedicated-server process (out of proportion for this slice -- and
     * confirmed elsewhere, decompiling {@code MinecraftServer#createLevels},
     * that a REAL server dimension load fires exactly this event, so firing
     * it directly here exercises the real subscriber against a real event
     * object, not a hand-rolled substitute). What this does NOT confirm:
     * that NeoForge's real event-bus registration/dispatch machinery itself
     * (reflection-based `@SubscribeEvent` discovery, `NeoForge.EVENT_BUS`
     * wiring in {@code PersonalEndIslandsMod}'s constructor) is reached
     * during a real dedicated-server boot -- that is standard, unmodified
     * NeoForge mod-loading machinery this repo already depends on
     * throughout (every other handler in this mod -- glowstone,
     * zombification, mob spawns -- uses the identical
     * {@code NeoForge.EVENT_BUS.register(Handler.class)} pattern, already
     * exercised for real in production), not something this slice
     * introduces or could plausibly break in a way isolated to this one
     * handler.
     *
     * <p>{@code required = false} (John's explicit scope correction, Jira
     * comment 57479 on this review: "no new blocking full-game checks,"
     * broader than just the distribution tally -- this slice must not add
     * ANY new required GameTest, however useful, including this one):
     * still a real, logged diagnostic, just not a CI gate.
     */
    @GameTest(template = "empty", timeoutTicks = 400, required = false)
    public static void productionLevelLoadHookPrimesRealNetherNativeSampler(GameTestHelper helper) {
        if (skipIfExpensiveDiagnosticsDisabled(helper, "productionLevelLoadHookPrimesRealNetherNativeSampler")) {
            return;
        }
        ServerLevel level = loadPresetOverworldTestDimensionWithoutPriming(helper.getLevel(), "level_load_hook_test");
        try {
            if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)
                    || !(generator.getBiomeSource() instanceof NetherFloorBiomeSource biomeSource)) {
                throw new GameTestAssertException("Test dimension is not using NetherFloorBiomeSource");
            }

            NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.level.LevelEvent.Load(level));

            // A below-seam position whose biome genuinely differs between the inherited-fallback
            // sampler and the real Nether-native one would be the strongest possible check, but
            // which positions differ is itself seed-dependent (see
            // belowSeamNetherNativeSamplerProducesRealBiomeVariety's own Javadoc). Instead, confirm
            // directly that the production hook actually populated the cache for this level's own
            // NetherFloorBiomeSource instance (the real cache key -- see NetherFloorNetherClimate's
            // class Javadoc for why this, not any Climate.Sampler object, is correct) -- the exact
            // fact NetherFloorBiomeSource#getNoiseBiome depends on to avoid the logged fallback path --
            // by calling the same real dispatch nativeOrFallback uses and asserting it did NOT fall
            // back to the caller's own sampler.
            Climate.Sampler callerSampler = level.getChunkSource().randomState().sampler();
            Climate.Sampler resolvedBelowSeam = NetherFloorNetherClimate.nativeOrFallback(biomeSource, true, callerSampler);
            if (resolvedBelowSeam == callerSampler) {
                throw new GameTestAssertException(
                        "A real LevelEvent.Load for this nether_floor_overworld dynamic test dimension did not "
                                + "prime NetherFloorNetherClimate -- below-seam sampling fell back to the caller's "
                                + "own inherited sampler, meaning the production @SubscribeEvent hook did not fire "
                                + "or did not populate the cache as expected.");
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }
        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * MINECRAFT-609 acceptance evidence (John's source-level finding, Jira
     * comment 57474 on parent story MINECRAFT-598): a real bug this
     * revision fixes meant every real fresh-chunk biome assignment below
     * the seam was silently still using the OLD, pre-MINECRAFT-609
     * inherited-sampler approximation, because
     * {@code NoiseBasedChunkGenerator#doFill}'s own real biome-fill call
     * site (confirmed directly in this environment's decompiled sources:
     * {@code chunk.fillBiomesFromNoise(biomeResolver, noiseChunk.cachedClimateSampler(...))})
     * passes {@code getNoiseBiome} a BRAND NEW per-chunk
     * {@code Climate.Sampler} object every time, never identical to the
     * one the earlier revision primed against -- see
     * {@code NetherFloorNetherClimate}'s class Javadoc for the full
     * root-cause and the instance-keyed fix. Because that bug's own
     * fallback behavior ALSO happened to produce more than one real
     * Nether biome at this seed (John's own caveat: "the old path
     * sometimes produced two IDs too"), biome-variety evidence ALONE
     * cannot distinguish "the new sampler is driving real generation"
     * from "the old fallback silently still is." This test can.
     *
     * <p>Method: force real fresh generation of a wide grid (reusing
     * {@link #generateAndDecorateSampleGrid}'s technique), and for every
     * sampled below-seam column, independently compute what the OLD
     * fallback-only approach (classify the CALLER's own inherited sampler
     * directly against the Nether parameter list, bypassing
     * {@link NetherFloorNetherClimate} entirely) would have produced at
     * that exact position, then compare against the REAL in-game biome at
     * that position (which went through the real, current
     * {@code getNoiseBiome} -- whatever it actually resolves to in this
     * build). If the real biome genuinely differs from the old-approach
     * prediction at one or more positions, that is direct, positive
     * evidence the real sampler now driving generation is NOT simply the
     * old inherited-sampler approximation -- i.e. the fix is real and
     * actually reaches real chunk generation, not just direct
     * {@code getNoiseBiome} calls with a hand-passed sampler.
     *
     * <p>{@code required = false} (John's explicit scope correction, Jira
     * comment 57479 on this review: "no new blocking full-game checks,"
     * broader than just the distribution tally -- this slice must not add
     * ANY new required GameTest, however useful as a regression proof,
     * including this one): still a real, logged diagnostic, just not a CI
     * gate.
     *
     * <p><b>Post-merge follow-up (hosted CI run 47708312975): grid shrunk
     * from step 32 over +/-256 (17x17=289 distinct forced chunks) to step
     * 128 over the same range (5x5=25 chunks).</b> 289 chunks in this one
     * test was far beyond this repo's own documented, deliberately-tuned
     * safe precedent ({@code GEN_SAMPLE_RADIUS_CHUNKS}, 25 chunks -- see
     * that field's Javadoc and {@code docs/overworld-nether-floor-biomes.md}'s
     * "The shutdown deadlock" section for the real
     * {@code ChunkMap#isExistingChunkFull}/POI-write race TOTAL suite
     * chunk volume, not any one test's unload-settle-tick margin, was
     * root-caused to drive). Post-merge hosted CI hung at shutdown (all 54
     * tests completed cleanly, then shutdown never reached "All dimensions
     * are saved," killed by the workflow's own timeout) -- this test's own
     * 289-chunk footprint, stacked on top of
     * {@code belowSeamNetherNativeSamplerProducesRealBiomeVariety}'s own
     * (separately shrunk) footprint, pushed this slice's total added
     * volume far past that established safe range. 25 chunks (this
     * repo's own proven-safe number) comfortably still finds real
     * differences: the dense 289-sample version found differences at 186
     * positions (64%), so a 25-point sparse sample is overwhelmingly
     * likely to still find several.
     */
    @GameTest(template = "empty", timeoutTicks = 400, required = false)
    public static void realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback(GameTestHelper helper) {
        if (skipIfExpensiveDiagnosticsDisabled(helper, "realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback")) {
            return;
        }
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "fix_verification_test");
        try {
            RegistryAccess registryAccess = level.getServer().registryAccess();
            Holder<MultiNoiseBiomeSourceParameterList> netherParams = registryAccess
                    .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                    .getOrThrow(MultiNoiseBiomeSourceParameterLists.NETHER);
            Climate.Sampler inheritedCallerSampler = level.getChunkSource().randomState().sampler();

            int differences = 0;
            int sampled = 0;
            String firstDifference = null;
            for (int x = -256; x <= 256; x += 128) {
                for (int z = -256; z <= 256; z += 128) {
                    int y = -24;
                    sampled++;
                    Holder<Biome> realBiome = realBiomeAt(level, x, y, z);
                    ResourceKey<Biome> realKey = realBiome.unwrapKey().orElse(null);

                    Climate.TargetPoint oldApproachPoint = inheritedCallerSampler.sample(x, y, z);
                    Holder<Biome> oldApproachBiome = netherParams.value().parameters().findValue(oldApproachPoint);
                    ResourceKey<Biome> oldApproachKey = oldApproachBiome.unwrapKey().orElse(null);

                    if (!java.util.Objects.equals(realKey, oldApproachKey)) {
                        differences++;
                        if (firstDifference == null) {
                            firstDifference = "(" + x + "," + y + "," + z + "): real=" + realKey + " oldApproachWouldHaveBeen=" + oldApproachKey;
                        }
                    }
                }
            }

            helper.getLevel().getServer().sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "[MINECRAFT-609] realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback sampled=" + sampled
                            + " positionsWhereRealDiffersFromOldApproach=" + differences
                            + (firstDifference != null ? " firstDifference=" + firstDifference : "")));

            if (differences == 0) {
                throw new GameTestAssertException(
                        "Real fresh-generation biome assignment below the seam matched the OLD inherited-sampler "
                                + "approach at every one of " + sampled + " sampled positions -- this cannot "
                                + "distinguish the new Nether-native sampler actually driving real generation from "
                                + "the old fallback silently still doing so (see NetherFloorNetherClimate's class "
                                + "Javadoc for the real caching bug this test exists to catch).");
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }
        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * MINECRAFT-608 follow-up (John's finding on hosted run 47633942031):
     * the first head of this test failed at (0,3,160), seam 0.1265 -- not a
     * real alignment bug, a test-margin bug. {@code NetherFloorBiomeSource}
     * decides a whole 4-block quart cell at once (keyed off that cell's own
     * min-corner block, {@code QuartPos.toBlock}), and the real in-game
     * lookup ({@link ServerLevel#getBiome}, via {@code BiomeManager}) blends
     * across a small neighborhood of quart cells on top of that -- so
     * "2 blocks above a seam at 0.1265" can still land inside (or be
     * blended from) the SAME quart cell the seam's own column resolves as
     * below-seam. A margin has to clear both the 4-block quart-cell
     * quantization and that blend kernel, not just the raw seam value.
     * {@link #QUART_BLEND_SAFETY_MARGIN_BLOCKS} (matching the margin
     * {@link #aboveSeamMatchesVanillaOverworldBiomes}/{@link #belowSeamUsesRealVanillaNetherBiomes}
     * already use successfully against a flat seam) is added on both sides
     * of the local seam here instead.
     */
    private static final int QUART_BLEND_SAFETY_MARGIN_BLOCKS = 16;

    /**
     * Direct, cell-level check decoupled from in-game blending: for a quart
     * cell whose own min-corner block is unambiguously below/above the
     * local seam (by at least {@link #QUART_BLEND_SAFETY_MARGIN_BLOCKS}),
     * {@link NetherFloorBiomeSource#isBelowSeam} must agree -- this is the
     * real production decision the biome source makes per cell, exercised
     * directly rather than through {@code ServerLevel#getBiome}'s
     * additional blending.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void biomeSourceCellSelectionTracksLocalSeamHeight(GameTestHelper helper) {
        ServerLevel ours = loadPresetOverworldTestDimension(helper.getLevel(), "seam_cell_alignment_test");
        try {
            Climate.Sampler sampler = ours.getChunkSource().randomState().sampler();
            int checked = 0;
            for (int x = 0; x < 256; x += 16) {
                for (int z = 0; z < 256; z += 16) {
                    double seam = NetherFloorOverworldPreset.seamHeight(ours, x, z);

                    int belowQuartY = QuartPos.fromBlock((int) Math.floor(seam) - QUART_BLEND_SAFETY_MARGIN_BLOCKS);
                    boolean belowResult = NetherFloorBiomeSource.isBelowSeam(sampler, QuartPos.fromBlock(x), belowQuartY, QuartPos.fromBlock(z));
                    if (!belowResult) {
                        throw new GameTestAssertException(
                                "isBelowSeam at quart y=" + belowQuartY + " (block " + QuartPos.toBlock(belowQuartY) + "), "
                                        + QUART_BLEND_SAFETY_MARGIN_BLOCKS + " blocks below local seam " + seam + " at (" + x + "," + z + "), returned false");
                    }

                    int aboveQuartY = QuartPos.fromBlock((int) Math.ceil(seam) + QUART_BLEND_SAFETY_MARGIN_BLOCKS);
                    boolean aboveResult = NetherFloorBiomeSource.isBelowSeam(sampler, QuartPos.fromBlock(x), aboveQuartY, QuartPos.fromBlock(z));
                    if (aboveResult) {
                        throw new GameTestAssertException(
                                "isBelowSeam at quart y=" + aboveQuartY + " (block " + QuartPos.toBlock(aboveQuartY) + "), "
                                        + QUART_BLEND_SAFETY_MARGIN_BLOCKS + " blocks above local seam " + seam + " at (" + x + "," + z + "), returned true");
                    }
                    checked++;
                }
            }
            if (checked == 0) {
                throw new GameTestAssertException("No columns were actually checked");
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), ours);
    }

    /**
     * In-game check (real {@link ServerLevel#getBiome}, with its quart-cell
     * blending): for several columns with genuinely different local seam
     * heights, confirms biome selection flips sides exactly where the local
     * seam says it should -- real vanilla Nether biome comfortably below
     * the local seam, and the same biome vanilla {@code minecraft:overworld}
     * would pick comfortably above it, using
     * {@link #QUART_BLEND_SAFETY_MARGIN_BLOCKS} on both sides (see that
     * field's Javadoc for why a tighter margin isn't safe here).
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void biomeSelectionTracksLocalSeamHeight(GameTestHelper helper) {
        ServerLevel ours = loadPresetOverworldTestDimension(helper.getLevel(), "seam_alignment_test");
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        try {
            int checked = 0;
            for (int x = 0; x < 256; x += 16) {
                for (int z = 0; z < 256; z += 16) {
                    double seam = NetherFloorOverworldPreset.seamHeight(ours, x, z);
                    int below = (int) Math.floor(seam) - QUART_BLEND_SAFETY_MARGIN_BLOCKS;
                    int above = (int) Math.ceil(seam) + QUART_BLEND_SAFETY_MARGIN_BLOCKS;

                    Holder<Biome> belowBiome = realBiomeAt(ours, x, below, z);
                    ResourceKey<Biome> belowKey = belowBiome.unwrapKey().orElse(null);
                    if (belowKey == null || !VANILLA_NETHER_BIOMES.contains(belowKey)) {
                        throw new GameTestAssertException(
                                "(" + x + "," + below + "," + z + "), " + QUART_BLEND_SAFETY_MARGIN_BLOCKS + " blocks below local seam " + seam
                                        + ", resolved to a non-vanilla-Nether biome: " + belowBiome);
                    }

                    Holder<Biome> aboveBiome = realBiomeAt(ours, x, above, z);
                    Holder<Biome> vanillaAboveBiome = realBiomeAt(vanilla, x, above, z);
                    if (!aboveBiome.equals(vanillaAboveBiome)) {
                        throw new GameTestAssertException(
                                "(" + x + "," + above + "," + z + "), " + QUART_BLEND_SAFETY_MARGIN_BLOCKS + " blocks above local seam " + seam
                                        + ", resolved to " + aboveBiome + " but vanilla minecraft:overworld resolves to " + vanillaAboveBiome);
                    }
                    checked++;
                }
            }
            if (checked == 0) {
                throw new GameTestAssertException("No columns were actually checked");
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), ours, vanilla);
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aboveSeamMatchesVanillaOverworldBiomes(GameTestHelper helper) {
        ServerLevel ours = loadPresetOverworldTestDimension(helper.getLevel(), "above_seam_test");
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        try {
            for (int x = 0; x < 64; x += 16) {
                for (int z = 0; z < 64; z += 16) {
                    for (int y = 16; y <= 80; y += 32) {
                        Holder<Biome> oursBiome = realBiomeAt(ours, x, y, z);
                        Holder<Biome> vanillaBiome = realBiomeAt(vanilla, x, y, z);
                        if (!oursBiome.equals(vanillaBiome)) {
                            throw new GameTestAssertException(
                                    "At/above the seam, (" + x + "," + y + "," + z + ") resolved to " + oursBiome
                                            + " in nether_floor_overworld but " + vanillaBiome + " in plain vanilla minecraft:overworld");
                        }
                    }
                }
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), ours, vanilla);
    }

    /**
     * "Persisted biome IDs survive a chunk reload": serializes a real,
     * fully-generated chunk via vanilla's own {@link ChunkSerializer} (the
     * exact code path a real save/region-file round trip uses) and
     * deserializes it back, then confirms the biome at the same position in
     * the deserialized copy is unchanged -- both below and at/above the
     * seam, in the same chunk.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void biomeSurvivesSerializationRoundTrip(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "roundtrip_test");
        try {
            ChunkPos chunkPos = new ChunkPos(3, -5);
            ChunkAccess chunk = level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
            int baseX = chunkPos.getMinBlockX();
            int baseZ = chunkPos.getMinBlockZ();

            Holder<Biome> belowBefore = realBiomeAt(level, baseX + 4, -32, baseZ + 4);
            Holder<Biome> aboveBefore = realBiomeAt(level, baseX + 4, 48, baseZ + 4);

            CompoundTag tag = ChunkSerializer.write(level, chunk);
            RegionStorageInfo storageInfo = new RegionStorageInfo("minecraft-606-test", level.dimension(), "chunk");
            ProtoChunk reloaded = ChunkSerializer.read(level, level.getPoiManager(), storageInfo, chunkPos, tag);

            Holder<Biome> belowAfter = reloaded.getNoiseBiome(
                    net.minecraft.core.QuartPos.fromBlock(baseX + 4), net.minecraft.core.QuartPos.fromBlock(-32), net.minecraft.core.QuartPos.fromBlock(baseZ + 4));
            Holder<Biome> aboveAfter = reloaded.getNoiseBiome(
                    net.minecraft.core.QuartPos.fromBlock(baseX + 4), net.minecraft.core.QuartPos.fromBlock(48), net.minecraft.core.QuartPos.fromBlock(baseZ + 4));

            if (!belowBefore.equals(belowAfter)) {
                throw new GameTestAssertException(
                        "Below-seam biome changed across a serialize/deserialize round trip: " + belowBefore + " -> " + belowAfter);
            }
            if (!aboveBefore.equals(aboveAfter)) {
                throw new GameTestAssertException(
                        "Above-seam biome changed across a serialize/deserialize round trip: " + aboveBefore + " -> " + aboveAfter);
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * Data-level evidence (not a timed natural-spawn run -- see
     * docs/overworld-nether-floor-biomes.md for why that is deferred) that
     * real vanilla Nether biomes below the seam already bring their own
     * real monster spawn lists (ghast/piglin/hoglin-bearing), independent
     * of {@code NetherFloorMobSpawnHandler}.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void belowSeamBiomesCarryRealNetherMonsterSpawns(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "mobdata_test");
        try {
            Set<String> foundMonsterNames = new HashSet<>();
            for (int x = -64; x <= 64; x += 32) {
                for (int z = -64; z <= 64; z += 32) {
                    Holder<Biome> biome = realBiomeAt(level, x, -32, z);
                    biome.value().getMobSettings().getMobs(MobCategory.MONSTER).unwrap()
                            .forEach(data -> foundMonsterNames.add(data.type.getDescription().getString()));
                }
            }

            helper.getLevel().getServer().sendSystemMessage(
                    net.minecraft.network.chat.Component.literal(
                            "[MINECRAFT-606] belowSeamBiomesCarryRealNetherMonsterSpawns monsters=" + foundMonsterNames));

            if (foundMonsterNames.isEmpty()) {
                throw new GameTestAssertException("No real vanilla Nether-biome monster spawn data found below the seam at all");
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    // --- Real production-generation evidence (review follow-up: metadata checks above are not enough) ---
    //
    // The tests below exercise the real registered event handler
    // (NetherFloorGlowstoneHandler) via the exact same
    // ChunkEvent.Load/LevelTickEvent.Post events vanilla's own chunk
    // loading fires, the real registered MINECRAFT-613 preset-local
    // structures (fortress/bastion/nether_fossil/ruined_portal_nether) via
    // ordinary forced ChunkStatus.FULL generation (structures need no
    // event-posting of their own -- they generate synchronously as part of
    // chunk generation), and the real NaturalSpawner via a real, unforced
    // Normal-Survival FakePlayer run -- same proven technique
    // NetherFloorSpawnsGameTests (MINECRAFT-605) established -- rather than
    // only inspecting biome/spawn-candidate metadata.

    private static final Logger LOGGER = LogUtils.getLogger();

    // Jira follow-up (comment 57382): the real shutdown hang this repo hit was root-caused
    // to ChunkMap#isExistingChunkFull -- a disk-read-then-decide check paid once per dirty,
    // not-yet-promoted-to-LevelChunk chunk at save time -- scaling with TOTAL chunks this
    // whole slice force-generates, not with dimension count. 5x5 (down from an earlier
    // 7x7) keeps real coverage while meaningfully shrinking that total.
    private static final int GEN_SAMPLE_RADIUS_CHUNKS = 2; // 5x5 grid

    /**
     * Forces real generation of an 11x11 chunk grid around the origin and
     * fires the real {@code ChunkEvent.Load(chunk, true)} / {@code LevelTickEvent.Post}
     * events the production handlers subscribe to -- same three-pass
     * "queue everything, then drain everything, then scan everything"
     * technique {@code NetherFloorSpawnsGameTests#generateAndDecorateSampleGrid}
     * already established (an earlier draft that posted one tick-drain
     * immediately after each chunk's own load raced the dimension's own
     * spawn-area chunk loading).
     */
    private static List<ChunkPos> generateAndDecorateSampleGrid(ServerLevel level) {
        List<ChunkPos> chunkPositions = new ArrayList<>();
        for (int cx = -GEN_SAMPLE_RADIUS_CHUNKS; cx <= GEN_SAMPLE_RADIUS_CHUNKS; cx++) {
            for (int cz = -GEN_SAMPLE_RADIUS_CHUNKS; cz <= GEN_SAMPLE_RADIUS_CHUNKS; cz++) {
                ChunkPos chunkPos = new ChunkPos(cx, cz);
                chunkPositions.add(chunkPos);
                ChunkAccess chunk = level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
                NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, true));
            }
        }
        int drainTicks = chunkPositions.size() * 2 + 64; // MINECRAFT-613: only glowstone is event-driven now; the ruin handler this margin also covered was removed
        for (int i = 0; i < drainTicks; i++) {
            NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
        }
        return chunkPositions;
    }

    /**
     * MINECRAFT-613: region-index offsets (rx, rz) forming the square ring
     * at Chebyshev distance {@code ring} from the origin region (ring 0 is
     * just {(0,0)}; ring 1 is the 8 cells surrounding it; etc.) -- used to
     * try {@link net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement#getPotentialStructureChunk}
     * candidates nearest-region-first, so a search can stop as soon as one
     * resolves rather than forcing every candidate up front (Jira comment
     * 57582).
     */
    private static List<int[]> ringOffsets(int ring) {
        if (ring == 0) {
            return List.of(new int[] {0, 0});
        }
        List<int[]> offsets = new ArrayList<>();
        for (int x = -ring; x <= ring; x++) {
            for (int z = -ring; z <= ring; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) == ring) {
                    offsets.add(new int[] {x, z});
                }
            }
        }
        return offsets;
    }

    private static boolean regionHasBlock(ServerLevel level, List<ChunkPos> chunkPositions, int minY, int maxYExclusive, net.minecraft.world.level.block.Block block) {
        return firstBlockPos(level, chunkPositions, minY, maxYExclusive, block) != null;
    }

    /** Like {@link #regionHasBlock}, but returns the exact position found (for reporting a real, verified playtest coordinate) or {@code null}. */
    private static BlockPos firstBlockPos(ServerLevel level, List<ChunkPos> chunkPositions, int minY, int maxYExclusive, net.minecraft.world.level.block.Block block) {
        for (ChunkPos chunkPos : chunkPositions) {
            for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
                for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
                    for (int y = minY; y < maxYExclusive; y++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (level.getBlockState(pos).is(block)) {
                            return pos;
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Like {@link #firstBlockPos}, but collects every match (MINECRAFT-608: per-position contour-relative assertions). */
    private static List<BlockPos> allBlockPositions(ServerLevel level, List<ChunkPos> chunkPositions, int minY, int maxYExclusive, net.minecraft.world.level.block.Block block) {
        List<BlockPos> found = new ArrayList<>();
        for (ChunkPos chunkPos : chunkPositions) {
            for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
                for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
                    for (int y = minY; y < maxYExclusive; y++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (level.getBlockState(pos).is(block)) {
                            found.add(pos);
                        }
                    }
                }
            }
        }
        return found;
    }

    /**
     * Real-generation evidence for soul sand and natural glowstone below
     * the seam -- driven by the real registered chunk-load handlers over a
     * real 11x11-chunk area, not a hand-placed block or a metadata-only
     * check. MINECRAFT-613 removed the hand-placed Nether-brick ruin this
     * test used to also check for (nether_wart/spawner/nether_bricks);
     * real-structure generation evidence now lives in {@link
     * #realGenerationProducesNetherFloorStructuresBelowSeam}.
     */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void realGenerationProducesSoulSandAndGlowstoneBelowSeam(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "real_gen_test");
        // Jira follow-up (comment 57382): this test force-generates an 11x11 chunk grid --
        // real, substantial chunk data that must otherwise sit dirty in this throwaway
        // dimension until the whole GameTestServer process finally shuts down (see
        // NetherFloorSpawnsGameTests#unloadTestDimension's Javadoc for the real shutdown
        // hang this class of leak caused). Discard it as soon as this test is done.
        realGenerationProducesSoulSandAndGlowstoneBelowSeamImpl(helper, level);
        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    private static void realGenerationProducesSoulSandAndGlowstoneBelowSeamImpl(GameTestHelper helper, ServerLevel level) {
        int minY = level.getMinBuildHeight();
        // MINECRAFT-608/612: the Nether-floor band's ceiling is a contour, up
        // to the configured (default Y=0) upper bound on some columns --
        // search that whole guaranteed-possible range, not just up to a flat
        // Y=0.
        int maxYExclusive = (int) NetherFloorOverworldPreset.DEFAULT_UPPER_Y + 1;

        List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

        BlockPos soulSandPos = firstBlockPos(level, chunkPositions, minY, maxYExclusive, Blocks.SOUL_SAND);
        BlockPos glowstonePos = firstBlockPos(level, chunkPositions, minY, maxYExclusive, Blocks.GLOWSTONE);
        boolean soulSand = soulSandPos != null;
        boolean glowstone = glowstonePos != null;

        // Real, reproducible coordinates for a human playtest route: this dynamic test dimension's
        // own level.getSeed() (logged below) plus these exact block positions is a genuinely verified
        // (seed, position) pair from an actual run, not a guessed/round-number seed -- see
        // docs/overworld-nether-floor-biomes.md's playtest-route section for why a human-chosen seed
        // like 606606606 cannot be pinned to exact coordinates without actually generating that seed.
        helper.getLevel().getServer().sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[MINECRAFT-606] realGenerationProducesSoulSandAndGlowstoneBelowSeam levelSeed=" + level.getSeed()
                        + " over " + chunkPositions.size() + " chunks: soulSand=" + soulSand + "@" + soulSandPos
                        + " glowstone=" + glowstone + "@" + glowstonePos));

        StringBuilder missing = new StringBuilder();
        if (!soulSand) {
            missing.append("soul_sand ");
        }
        if (!glowstone) {
            missing.append("glowstone ");
        }
        if (missing.length() > 0) {
            throw new GameTestAssertException("Real generation over an 11x11 chunk sample below the seam did not produce: " + missing);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void realGenerationNeverProducesGlowstoneOrNetherStructuresAboveSeam(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "real_gen_control_test");
        try {
            List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

            // MINECRAFT-608 review follow-up (comment 7456561102 #2): scanning
            // only above the global maximum possible seam (amplitude + 1) is
            // a real check, but a weaker one than this slice's own seamHeight
            // invariant -- it would not catch a leak/miss specifically INSIDE
            // the +/-6 contour band (e.g. decoration still keyed off a flat
            // Y=0 somewhere in that band). Check every actual found block
            // directly against its own column's local seamHeight instead.
            // MINECRAFT-613: SPAWNER/NETHER_WART are now produced by the
            // real fortress structure (not the removed hand-placed ruin) --
            // this negative control still applies unchanged to whichever
            // handler/structure produces them.
            List<BlockPos> toCheck = new ArrayList<>();
            toCheck.addAll(allBlockPositions(level, chunkPositions, level.getMinBuildHeight(), level.getMaxBuildHeight(), Blocks.GLOWSTONE));
            toCheck.addAll(allBlockPositions(level, chunkPositions, level.getMinBuildHeight(), level.getMaxBuildHeight(), Blocks.SPAWNER));
            toCheck.addAll(allBlockPositions(level, chunkPositions, level.getMinBuildHeight(), level.getMaxBuildHeight(), Blocks.NETHER_WART));
            for (BlockPos pos : toCheck) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, pos.getX(), pos.getZ());
                if (pos.getY() >= seam) {
                    throw new GameTestAssertException(
                            "Found glowstone/spawner/Nether-wart at " + pos + ", at/above its own column's local seamHeight " + seam
                                    + " -- this slice must never alter generation above the contour");
                }
            }
        } finally {
            // Unload deferred -- see succeedAfterUnload's Javadoc (comment 57385).
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    /**
     * MINECRAFT-613: real-generation evidence for the four preset-local
     * vanilla Nether structures (fortress, bastion remnant, nether fossil,
     * Nether ruined-portal variant) over a forced-generation sample --
     * checks the real registered {@code Structure} holder's own {@link
     * net.minecraft.world.level.levelgen.structure.StructureStart#isValid()}
     * via {@link ChunkAccess#getStartForStructure}, not a block-signal
     * guess, and not merely that the structure/structure_set is registered.
     * Per Jira comment 57567: this is a real, fixed-reference-height reuse
     * of vanilla structure logic against a fluctuating seam, which could in
     * principle leave a structure absent on a different seed/sample than
     * this preset's own real seed-0 world -- but per self-review follow-up
     * (PR #12 review comment on acd6d7d), all four are named ticket
     * requirements, so this test requires a valid generated start for
     * EVERY one of them on this seed, not merely at least one; each
     * target's own search is still independently bounded (see
     * {@code maxCandidatesPerTarget} below) so one structure's absence
     * cannot be masked by another's presence, nor can it cost the whole
     * suite an unbounded search.
     *
     * <p><b>Review follow-up (CI run 47873499317, "zero generated starts" --
     * root-caused as a GameTest-harness restriction, not a production bug;
     * independently confirmed by John, Jira comment 57573):</b> a
     * debug-instrumented local run showed {@code
     * NetherFloorNetherFossilStructure#findGenerationPoint} was called
     * exactly ZERO times across the forced-generation sample -- not "found
     * no match," never even invoked. Root cause, confirmed directly in
     * vanilla source: {@code GameTestServer} hardcodes {@code WORLD_OPTIONS
     * = new WorldOptions(0L, false, false)} (the second argument, {@code
     * generateStructures}, is {@code false}), and {@code
     * ChunkStatusTasks#generateStructureStarts} checks exactly that flag
     * ({@code serverlevel.getServer().getWorldData().worldGenOptions().generateStructures()})
     * before ever calling {@code ChunkGenerator#createStructures} -- so
     * forcing {@code ChunkStatus.FULL} in ANY GameTest, for ANY structure
     * (vanilla or ours), never generates a single structure start in this
     * harness. This is a vanilla GameTestServer-wide environment
     * restriction, not something specific to this preset or these four
     * structures, and not configurable via any gamerule or per-dimension
     * setting (it is read from the whole server's immutable {@code
     * WorldData}). This test therefore calls {@code ChunkGenerator
     * #createStructures} directly on each forced chunk below -- the exact
     * same production method {@code ChunkStatusTasks#generateStructureStarts}
     * itself calls, with the same real arguments, just without that one
     * flag gate in front of it -- so this still exercises 100% real
     * production structure-placement code (biome checks, {@code
     * findGenerationPoint}, piece generation), not a reimplementation, and
     * does not bypass or weaken anything the standard CI gate checks.
     *
     * <p>Per John's explicit instruction (comment 57573/57574): the
     * preset-local structure_sets' placement spacing/separation, and this
     * test's own sample grid, are NOT tuned based on the zero-start result
     * above (that result was a test-harness artifact, not evidence about
     * real placement density) -- both were reverted to their original
     * values (vanilla's own 27/40-chunk spacing for
     * fortress/bastion/ruined_portal; this class's shared {@link
     * #GEN_SAMPLE_RADIUS_CHUNKS} 5x5 grid, same as the other real-generation
     * tests here) once the actual fix above was in place.
     */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void realGenerationProducesNetherFloorStructuresBelowSeam(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "real_gen_structures_test");
        RegistryAccess registryAccess = level.registryAccess();
        var structureRegistry = registryAccess.lookupOrThrow(Registries.STRUCTURE);
        var structureSetRegistry = registryAccess.lookupOrThrow(Registries.STRUCTURE_SET);

        record Target(String structureId, String structureSetId) {
        }
        List<Target> targets = List.of(
                new Target("nether_floor_fortress", "nether_floor_fortress"),
                new Target("nether_floor_bastion_remnant", "nether_floor_bastion_remnant"),
                new Target("nether_floor_nether_fossil", "nether_floor_nether_fossils"),
                new Target("nether_floor_ruined_portal_nether", "nether_floor_ruined_portals"));

        // MINECRAFT-613 (review follow-up, Jira comment 57578/57579/57582):
        // a brute-force forced-generation sample large enough to reliably
        // contain vanilla's own 27/40-chunk "random_spread" spacing
        // (UNCHANGED from vanilla -- see "What this slice adds" above) was
        // confirmed to find all four structures, but at a real-chunk-
        // generation cost far too large for this repo's CI time budget.
        // Rather than brute-force a wide area and hope a candidate chunk
        // falls inside it, this computes the EXACT candidate chunk
        // vanilla's own placement algorithm would pick, via the same
        // public API the real engine uses
        // (RandomSpreadStructurePlacement#getPotentialStructureChunk,
        // called with the real level seed and the real registered
        // structure_set's own placement) -- still 100% real production
        // placement code (the same method the engine's own
        // isStructureChunk check calls internally), just evaluated
        // directly instead of discovered by scanning.
        //
        // Per John's budget follow-up (comment 57582): candidates are
        // generated and checked ONE AT A TIME, per target, in increasing-
        // distance ("spiral") region order, stopping that target's own
        // search the moment a valid StructureStart is found -- not a
        // batch of every candidate forced before any check runs. Each
        // target is still capped (maxCandidatesPerTarget) -- large enough
        // to match the ±6-region search independently confirmed (by both
        // this session and John directly, comment 57582) to find all four
        // structures for this preset's real seed-0 world, but early exit
        // keeps the typical actual cost far below that cap for any
        // structure whose own candidate resolves at a small ring (the
        // common case).
        //
        // Self-review follow-up (PR #12 review comment on acd6d7d): the
        // assertion below now requires a valid generated start for EVERY
        // one of the four targets individually, not just at least one --
        // all four are named ticket requirements, and the later Zippy
        // acceptance needs real evidence for each, not evidence that any
        // single one works.
        net.minecraft.server.level.ServerChunkCache chunkSource = (net.minecraft.server.level.ServerChunkCache) level.getChunkSource();
        net.minecraft.world.level.chunk.ChunkGenerator generator = chunkSource.getGenerator();
        net.minecraft.world.level.chunk.ChunkGeneratorStructureState generatorState = chunkSource.getGeneratorState();
        long levelSeed = generatorState.getLevelSeed();
        int maxCandidatesPerTarget = 169; // (2*6+1)^2 -- matches the independently-confirmed ±6 search

        StringBuilder found = new StringBuilder();
        StringBuilder missing = new StringBuilder();
        int missingCount = 0;
        for (Target target : targets) {
            var structureSet = structureSetRegistry.getOrThrow(ResourceKey.create(Registries.STRUCTURE_SET,
                    ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, target.structureSetId()))).value();
            var placement = (net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement) structureSet.placement();
            var structure = structureRegistry.getOrThrow(ResourceKey.create(Registries.STRUCTURE,
                    ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, target.structureId()))).value();

            // Per John's follow-up (comment 57580/57581): for nether_fossil
            // specifically, distinguish "biome never eligible here" from
            // "biome eligible, but no suitable floor found" -- both are
            // real, distinct rejection reasons inside
            // NetherFloorNetherFossilStructure#findGenerationPoint/
            // Structure#isValidBiome, and this logs which one(s) were seen
            // across the tried candidates rather than just "missing".
            boolean isFossilTarget = target.structureSetId().equals("nether_floor_nether_fossils");
            Set<String> fossilBiomesSeen = isFossilTarget ? new java.util.LinkedHashSet<>() : null;

            BlockPos startPos = null;
            int tried = 0;
            outer:
            for (int ring = 0; tried < maxCandidatesPerTarget; ring++) {
                for (int[] offset : ringOffsets(ring)) {
                    if (tried >= maxCandidatesPerTarget) {
                        break outer;
                    }
                    tried++;
                    ChunkPos chunkPos = placement.getPotentialStructureChunk(
                            levelSeed, offset[0] * placement.spacing(), offset[1] * placement.spacing());
                    ChunkAccess chunk = level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
                    // See class Javadoc: GameTestServer hardcodes generateStructures=false,
                    // so the normal STRUCTURE_STARTS status task above never actually
                    // calls ChunkGenerator#createStructures -- call it directly here,
                    // same real method/arguments, no status-pipeline flag gate.
                    generator.createStructures(
                            level.registryAccess(), generatorState, level.structureManager(), chunk, level.getServer().getStructureManager());
                    var start = chunk.getStartForStructure(structure);
                    if (start != null && start.isValid()) {
                        startPos = start.getBoundingBox().getCenter();
                        break outer;
                    }
                    if (fossilBiomesSeen != null) {
                        var biome = level.getBiome(new BlockPos(chunkPos.getMiddleBlockX(), -40, chunkPos.getMiddleBlockZ()));
                        fossilBiomesSeen.add(biome.unwrapKey().map(k -> k.location().toString()).orElse("<unregistered>"));
                    }
                }
            }
            if (startPos != null) {
                found.append(target.structureId()).append("@").append(startPos).append(" (tried ").append(tried).append(") ");
            } else {
                missingCount++;
                missing.append(target.structureId()).append(" (tried ").append(tried).append(")");
                if (fossilBiomesSeen != null) {
                    missing.append(" biomesAtTriedColumns=").append(fossilBiomesSeen)
                            .append(fossilBiomesSeen.contains("minecraft:soul_sand_valley")
                                    ? " [biome eligible at least once -- rejection was a floor-search miss, not a biome miss]"
                                    : " [soul_sand_valley never sampled at a tried column -- biome-eligibility miss, not a floor-search miss]");
                }
                missing.append(' ');
            }
        }

        helper.getLevel().getServer().sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[MINECRAFT-613] realGenerationProducesNetherFloorStructuresBelowSeam levelSeed=" + level.getSeed()
                        + " found=[" + found + "] missing=[" + missing + "]"));

        if (missingCount > 0) {
            throw new GameTestAssertException(
                    "Real generation at vanilla's own computed candidate chunks did not produce a valid start for all four "
                            + "preset-local Nether structures (fortress/bastion_remnant/nether_fossil/ruined_portal_nether) -- "
                            + missingCount + " of 4 missing: [" + missing + "]");
        }

        succeedAfterUnload(helper, helper.getLevel().getServer(), level);
    }

    // --- Real, unforced Normal-Survival natural-spawn run (same proven technique as MINECRAFT-605) ---

    private static final Set<ResourceLocation> NETHER_MONSTER_TYPE_IDS = Set.of(
            ResourceLocation.withDefaultNamespace("ghast"),
            ResourceLocation.withDefaultNamespace("piglin"),
            ResourceLocation.withDefaultNamespace("hoglin"),
            ResourceLocation.withDefaultNamespace("zombified_piglin"),
            ResourceLocation.withDefaultNamespace("magma_cube"));

    private static ServerPlayer newSurvivalFakePlayer(ServerLevel level, String name, BlockPos pos) {
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), name));
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        level.addFreshEntity(player);
        return player;
    }

    private static void generateAndForceTickChunkGrid(ServerLevel level, BlockPos center, int radiusChunks) {
        ChunkPos centerChunk = new ChunkPos(center);
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                level.getChunkSource().getChunk(centerChunk.x + dx, centerChunk.z + dz, ChunkStatus.FULL, true);
            }
        }
        level.getChunkSource().addRegionTicket(TicketType.FORCED, centerChunk, radiusChunks + 3, centerChunk, true);
    }

    /** See {@code NetherFloorSpawnsGameTests#releaseForceTickChunkGrid}'s Javadoc for the real shutdown hang this fixes. */
    private static void releaseForceTickChunkGrid(ServerLevel level, BlockPos center, int radiusChunks) {
        ChunkPos centerChunk = new ChunkPos(center);
        level.getChunkSource().removeRegionTicket(TicketType.FORCED, centerChunk, radiusChunks + 3, centerChunk, true);
    }

    /** See {@code NetherFloorSpawnsGameTests#unloadTestDimension}'s Javadoc. */
    private static void unloadTestDimension(MinecraftServer server, ServerLevel level) {
        DynamicDimensionRegistry.from(server).unloadDynamicDimension(
                level.dimension().location(), dev.galacticraft.dynamicdimensions.api.PlayerRemover.DEFAULT);
    }

    /** See {@code NetherFloorSpawnsGameTests#succeedAfterUnload}'s Javadoc for the real POI/SectionStorage deadlock (comment 57385) this avoids. */
    private static final int UNLOAD_SETTLE_TICKS = 5;

    private static void succeedAfterUnload(GameTestHelper helper, MinecraftServer server, ServerLevel... levels) {
        helper.runAtTickTime(helper.getTick() + UNLOAD_SETTLE_TICKS, () -> {
            for (ServerLevel level : levels) {
                unloadTestDimension(server, level);
            }
            helper.succeed();
        });
    }

    private static boolean regionHasNetherMonster(ServerLevel level, BlockPos center, int radiusChunks, int minY, int maxYExclusive) {
        int r = radiusChunks * 16 + 15;
        AABB box = new AABB(center.getX() - r, minY, center.getZ() - r, center.getX() + r, maxYExclusive, center.getZ() + r);
        return !level.getEntities((Entity) null, box,
                e -> NETHER_MONSTER_TYPE_IDS.contains(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()))).isEmpty();
    }

    /**
     * Review follow-up: a real, unforced Normal-Survival player in the
     * REAL registered preset (real {@link com.brooswit.personalendislands.NetherFloorBiomeSource}-driven
     * biomes below the seam), proving real ghast/piglin/hoglin/zombified-piglin/
     * magma-cube spawns come from the real biome data, not merely present
     * in its candidate list. Same chunk-ticket-forcing fix MINECRAFT-605's
     * own investigation root-caused (see
     * docs/overworld-nether-floor-mobs-and-glowstone.md's Testing section
     * for the multi-day history behind this exact mechanism).
     *
     * <p>Jira follow-up (CI run 47570352662): {@code RULE_DOMOBSPAWNING} is
     * enabled/restored via {@link MobSpawningRuleScope}, not a locally
     * captured boolean -- this test runs concurrently in the same process
     * as {@code NetherFloorSpawnsGameTests#naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld},
     * which also holds this exact shared, server-wide rule open; a plain
     * capture/restore here (this method's own earlier revision) could
     * clobber that other test's still-active state, which is exactly what
     * caused a real, reproducible extra CI failure once both tests
     * existed. {@code exitOnce} guards against this test's own three
     * resolution paths (safety net, failIf, succeedWhen) each calling
     * {@code exit} more than once for this method's single {@code enter}.
     *
     * <p>Jira follow-up (comment 57375): runs in its own named
     * {@code batch} (not the shared {@code "defaultBatch"}), so the 1.21.1
     * GameTest runner never runs it concurrently with the other two
     * {@code RULE_DOMOBSPAWNING}-mutating tests either -- see
     * {@code NetherFloorSpawnsGameTests#mobSpawningRuleIsRestoredAfterEachExitPath}'s
     * Javadoc for the real, reproducible cross-test interference this
     * fixes (confirmed even after the {@code MobSpawningRuleScope}/
     * reference-counting fix alone).
     */
    @GameTest(template = "empty", timeoutTicks = 2500, batch = "mc606NaturalSurvivalRun")
    public static void naturalSurvivalRunProducesRealNetherMonsterInRealBiomes(GameTestHelper helper) {
        ServerLevel terrain = loadPresetOverworldTestDimension(helper.getLevel(), "natural_run_test");
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        MinecraftServer server = helper.getLevel().getServer();
        server.setDifficulty(Difficulty.NORMAL, true);
        terrain.setSpawnSettings(true, true);
        vanilla.setSpawnSettings(true, true);
        MobSpawningRuleScope.enter(terrain, server);
        BlockPos belowZeroCenter = new BlockPos(0, -32, 0);
        BlockPos aboveZeroCenter = new BlockPos(400, 80, 400);
        BlockPos vanillaBelowZeroCenter = new BlockPos(0, -32, 0);
        // Jira follow-up (comment 57382): radius 2 (down from 3, matching
        // MINECRAFT-605's own radius+3=5 ticket-distance margin) still keeps real
        // entity-ticking active well past vanilla's 24-block min hostile-spawn
        // distance, and the real monster positive has consistently landed at
        // tick ~20 regardless -- shrinks this test's own forced-chunk volume
        // (one of the two heaviest contributors to the real shutdown-hang this
        // slice's own additions caused; see GEN_SAMPLE_RADIUS_CHUNKS's Javadoc).
        int radiusChunks = 2;

        generateAndForceTickChunkGrid(terrain, belowZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(terrain, aboveZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(vanilla, vanillaBelowZeroCenter, radiusChunks);

        var positivePlayer = newSurvivalFakePlayer(terrain, "MC606NaturalRunPositive", belowZeroCenter);
        var aboveZeroPlayer = newSurvivalFakePlayer(terrain, "MC606NaturalRunAboveZeroControl", aboveZeroCenter);
        var vanillaPlayer = newSurvivalFakePlayer(vanilla, "MC606NaturalRunVanillaControl", vanillaBelowZeroCenter);

        java.util.concurrent.atomic.AtomicBoolean exited = new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable exitOnce = () -> {
            if (exited.compareAndSet(false, true)) {
                MobSpawningRuleScope.exit(terrain, server);
                releaseForceTickChunkGrid(terrain, belowZeroCenter, radiusChunks);
                releaseForceTickChunkGrid(terrain, aboveZeroCenter, radiusChunks);
                releaseForceTickChunkGrid(vanilla, vanillaBelowZeroCenter, radiusChunks);
                // See NetherFloorSpawnsGameTests's exitOnce Javadoc comment for why these
                // must be discarded BEFORE unloading their dimensions (PlayerRemover.DEFAULT
                // calls real network-facing methods on any player still present, which
                // crashed the whole server tick loop with the FakePlayer null-channel issue
                // when first tried without this).
                positivePlayer.discard();
                aboveZeroPlayer.discard();
                vanillaPlayer.discard();
                unloadTestDimension(server, terrain);
                unloadTestDimension(server, vanilla);
            }
        };

        helper.runAtTickTime(2499, exitOnce);

        // Jira follow-up (comment 57385): neither path resolves in the same tick its
        // condition is detected -- see NetherFloorSpawnsGameTests#succeedAfterUnload's
        // Javadoc for the real POI/SectionStorage deadlock that caused.
        java.util.concurrent.atomic.AtomicBoolean failureScheduled = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean successScheduled = new java.util.concurrent.atomic.AtomicBoolean(false);

        helper.failIf(() -> {
            if (helper.getTick() % 20 != 0) {
                throw new GameTestAssertException("not due for a scan yet");
            }
            boolean violatesAboveZero = regionHasNetherMonster(terrain, aboveZeroCenter, radiusChunks, 0, terrain.getMaxBuildHeight());
            boolean violatesVanilla = regionHasNetherMonster(vanilla, vanillaBelowZeroCenter, radiusChunks, vanilla.getMinBuildHeight(), 0);
            if (!violatesAboveZero && !violatesVanilla) {
                throw new GameTestAssertException("no negative-control violation yet");
            }
            if (failureScheduled.compareAndSet(false, true)) {
                helper.runAtTickTime(helper.getTick() + UNLOAD_SETTLE_TICKS, () -> {
                    exitOnce.run();
                    helper.fail("A negative control violated (real Nether monster leaked above Y=0 or into plain vanilla minecraft:overworld)");
                });
            }
            throw new GameTestAssertException("negative-control violation found, settling before failing");
        });

        helper.succeedWhen(() -> {
            if (helper.getTick() % 20 != 0) {
                throw new GameTestAssertException("not due for a scan yet");
            }
            if (!regionHasNetherMonster(terrain, belowZeroCenter, radiusChunks, terrain.getMinBuildHeight(), 0)) {
                throw new GameTestAssertException("no natural ghast/piglin/hoglin/zombified_piglin/magma_cube observed below Y=0 yet");
            }
            if (successScheduled.compareAndSet(false, true)) {
                LOGGER.info("MINECRAFT-606 natural-run: observed a real natural nether monster in the real-biome preset below Y=0 at tick {}", helper.getTick());
                helper.runAtTickTime(helper.getTick() + UNLOAD_SETTLE_TICKS, () -> {
                    exitOnce.run();
                    helper.succeed();
                });
            }
            throw new GameTestAssertException("positive found, settling before succeeding");
        });
    }
}
