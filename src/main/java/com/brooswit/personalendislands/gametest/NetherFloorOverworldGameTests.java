package com.brooswit.personalendislands.gametest;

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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.brooswit.personalendislands.NetherFloorOverworldPreset;
import com.brooswit.personalendislands.PersonalEndIslandsMod;

import java.util.Set;
import java.util.UUID;

/**
 * MINECRAFT-601 acceptance evidence: loads the real registered
 * {@code personalendislands:nether_floor_overworld} noise settings into an
 * actual, throwaway dynamic dimension and forces real chunk generation
 * (noise + surface rules + carvers, not just raw density sampling) -- this
 * exercises the registered worldgen data end to end, not a
 * re-implementation of it, and independent of whichever world type the
 * GameTest server itself was booted with.
 *
 * <p>{@code nether_floor_overworld.json} is built entirely from the real,
 * extracted vanilla 1.21.1 {@code overworld.json} and {@code nether.json}
 * (verified against an actual decompiled 1.21.1 client jar found in this
 * environment, not reconstructed from memory): {@code surface_rule} splices
 * vanilla's own Y&gt;=0 rules with a Nether-floor material sequence below
 * Y=0, and {@code noise_router.final_density} branches between vanilla
 * Overworld's own final_density (Y&gt;=0) and vanilla Nether's own
 * final_density (Y&lt;0) so the cave/terrain *shape* -- not just the
 * surface materials -- actually differs below the boundary. See
 * docs/overworld-nether-floor-terrain.md for the exact derivation.
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class NetherFloorOverworldGameTests {

    /**
     * MINECRAFT-608: {@code surface_rule}'s Nether-vs-Overworld material
     * split is now gated on biome (review follow-up -- it previously
     * branched at a flat Y=0, independent of the contour), and real biome
     * resolution ({@code BiomeManager#getBiome}) blends across a small
     * quart-cell neighborhood on top of the seam's own +/-6-block amplitude.
     * Matches {@code NetherFloorBiomeGameTests#QUART_BLEND_SAFETY_MARGIN_BLOCKS}.
     */
    private static final int BIOME_BLEND_SAFETY_MARGIN_BLOCKS = 16;

    private NetherFloorOverworldGameTests() {
    }

    private static boolean isNetherFloorMaterial(BlockState state) {
        return state.is(Blocks.NETHERRACK) || state.is(Blocks.SOUL_SAND) || state.is(Blocks.BLACKSTONE);
    }

    /** Bedrock is the shared, unconditional bottom-of-world rule (same for both branches) -- never a vanilla-leak signal. */
    private static boolean isAcceptableBelowZeroSolid(BlockState state) {
        return isNetherFloorMaterial(state) || state.is(Blocks.BEDROCK);
    }

    /**
     * Fluids (lava from vanilla Overworld's own lava-lake density field,
     * water from aquifers -- both inherited unchanged in noise_router and
     * not something this slice touched) can fill the new cavern network
     * below Y=0 just like they would in vanilla caves. Neither is "air" nor
     * a block this test should judge as a materials leak.
     */
    private static boolean isIgnorableFluid(BlockState state) {
        return !state.getFluidState().isEmpty();
    }

    private static final Set<ResourceKey<Biome>> VANILLA_NETHER_BIOMES = Set.of(
            Biomes.NETHER_WASTES, Biomes.SOUL_SAND_VALLEY, Biomes.CRIMSON_FOREST, Biomes.WARPED_FOREST, Biomes.BASALT_DELTAS);

    /**
     * Loads a real, throwaway dynamic dimension running our actual
     * registered generator, and forces the chunk at (x>>4, z>>4) to fully
     * generate (noise + surface rules + carvers) so block queries reflect
     * real worldgen, not just raw density ({@link ChunkGenerator#getBaseColumn}
     * skips surface_rule entirely -- confirmed by this fixture initially
     * returning uniform {@code default_block} stone before this was fixed
     * to force real generation instead).
     */
    private static DimensionType cloneDimensionType(DimensionType source) {
        // A dynamic dimension needs its own DimensionType instance, same
        // pattern as PlayerEventHandler#cloneEndDimensionType.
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
     * -- fine for a deliberately-vanilla comparison baseline, but WRONG
     * for a test dimension meant to exercise the REAL registered preset's
     * own generator type (now {@code personalendislands:nether_floor_noise},
     * {@code NetherFloorNoiseChunkGenerator}, not vanilla's own
     * {@code minecraft:noise}). {@link #loadTerrainTestDimension}
     * discarding that real generator object to rebuild a vanilla one
     * meant every test using it silently never exercised that
     * generator's own overrides at all. This overload takes the real
     * {@code ChunkGenerator} instance directly (same pattern
     * {@code NetherFloorZombificationGameTests}/{@code NetherFloorBiomeGameTests}'s
     * own {@code loadPresetOverworldTestDimension} already use
     * correctly), so a caller that reads the real preset's own generator
     * and passes it straight through actually tests it.
     */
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

    private static BiomeSource vanillaOverworldBiomeSource(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        Holder<MultiNoiseBiomeSourceParameterList> overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        return MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());
    }

    /**
     * MINECRAFT-608: {@code surface_rule}'s Nether-vs-Overworld material
     * split now keys off {@code minecraft:biome} (see class Javadoc for
     * {@link NetherFloorBiomeGameTests}), so this test dimension must use
     * the REAL registered {@code nether_floor_overworld} preset's own
     * {@code minecraft:overworld} {@link LevelStem} -- biome_source
     * included -- rather than a hand-built plain-vanilla-Overworld
     * {@link BiomeSource}. A hand-built vanilla biome source never
     * resolves to any of the 5 real Nether biomes, so the material split
     * would always fall through to the "not Nether" branch everywhere,
     * independent of Y -- exactly the regression this test exists to
     * catch, just self-inflicted by the test fixture instead of by
     * production code.
     */
    private static ServerLevel loadTerrainTestDimension(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        ResourceKey<WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        WorldPreset preset = registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        WorldDimensions dims = preset.createWorldDimensions();
        LevelStem overworldStem = dims.get(LevelStem.OVERWORLD)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:overworld dimension entry"));
        if (!(overworldStem.generator() instanceof NoiseBasedChunkGenerator)) {
            throw new GameTestAssertException("nether_floor_overworld's minecraft:overworld entry is not a NoiseBasedChunkGenerator");
        }
        return loadDynamicDimension(overworld, overworldStem.generator(), "terrain_test");
    }

    private static ServerLevel loadVanillaOverworldTestDimension(ServerLevel overworld) {
        return loadDynamicTestDimension(overworld, NoiseGeneratorSettings.OVERWORLD, vanillaOverworldBiomeSource(overworld), "vanilla_overworld_test");
    }

    private static BlockState realBlockAt(ServerLevel level, int x, int y, int z) {
        ChunkPos chunkPos = new ChunkPos(x >> 4, z >> 4);
        level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
        return level.getBlockState(new BlockPos(x, y, z));
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void belowZeroIsNetherFloorAboveZeroStaysVanilla(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        // The below-Y=0 cavern density (added per review comment 57292) now
        // opens real air pockets, so a fixed Y is no longer guaranteed
        // solid -- scan several columns and require every SOLID block found
        // below Y=0 to be a Nether-floor material (never stone/deepslate),
        // and require at least one solid hit per column so this can't pass
        // vacuously on an all-air column.
        //
        // MINECRAFT-608/612: the seam now bows across a configurable
        // (default -64..0) range, so no single global Y is guaranteed
        // Nether-floor on every column by construction -- each column's
        // own local seam (NetherFloorOverworldPreset#seamHeight, the same
        // contour final_density actually gates on) is the real boundary.
        // Surface_rule's material choice (this test's real signal) is
        // gated on biome (review follow-up: align surface_rule with the
        // contour instead of a flat Y=0), and BiomeManager's own
        // quart-cell zoom/blend (see
        // NetherFloorBiomeGameTests#QUART_BLEND_SAFETY_MARGIN_BLOCKS's
        // Javadoc) needs a safety margin below that local seam, not just
        // "seam + 1".
        for (int x = 0; x < 80; x += 16) {
            for (int z = -120; z < -40; z += 16) {
                // Clamped to the world floor, not above it: MINECRAFT-612's
                // default lower bound reaches the floor itself, so for some
                // columns the margin alone would compute a start below
                // level.getMinBuildHeight(). The loop's own lower limit is
                // now the world floor too (MINECRAFT-612's guaranteed
                // bedrock seal, NetherFloorBedrockFloorHandler, makes y ==
                // getMinBuildHeight() always an acceptable solid hit, so
                // this can never run zero iterations).
                int guaranteedBelowSeamY = Math.max(
                        level.getMinBuildHeight(),
                        (int) Math.floor(NetherFloorOverworldPreset.seamHeight(level, x, z)) - BIOME_BLEND_SAFETY_MARGIN_BLOCKS);
                boolean foundSolid = false;
                for (int y = guaranteedBelowSeamY; y >= level.getMinBuildHeight(); y--) {
                    BlockState state = realBlockAt(level, x, y, z);
                    if (state.isAir() || isIgnorableFluid(state)) {
                        continue;
                    }
                    foundSolid = true;
                    if (!isAcceptableBelowZeroSolid(state)) {
                        throw new GameTestAssertException(
                                "Found a non-Nether-floor solid block below Y=0 at (" + x + "," + y + "," + z + "): " + state);
                    }
                }
                if (!foundSolid) {
                    throw new GameTestAssertException("Column (" + x + ",*," + z + ") had no solid block at all between Y="
                            + guaranteedBelowSeamY + " and Y=-63");
                }
            }
        }

        BlockState highAboveZero = realBlockAt(level, 37, 70, -112);
        if (isNetherFloorMaterial(highAboveZero)) {
            throw new GameTestAssertException(
                    "Y=70 (well above the boundary, underground stone) must preserve normal Overworld generation, got " + highAboveZero);
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void seamIsConsistentAcrossNeighboringChunks(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        // x=15/x=16 straddles the chunk boundary (chunks are 16 blocks wide).
        // The boundary logic (both surface_rule's y_above and
        // noise_router.final_density's range_choice) keys only off absolute
        // world X/Y/Z, never chunk-local coordinates, so neither column should
        // ever resolve to a vanilla stone/deepslate solid below its own local
        // seam -- air (real cavern gaps) is expected and fine on either side.
        // MINECRAFT-608/612: same per-column guaranteed-below-seam margin
        // as belowZeroIsNetherFloorAboveZeroStaysVanilla -- see its comment.
        for (int x : new int[] {15, 16}) {
            int guaranteedBelowSeamY = Math.max(
                    level.getMinBuildHeight(),
                    (int) Math.floor(NetherFloorOverworldPreset.seamHeight(level, x, 200)) - BIOME_BLEND_SAFETY_MARGIN_BLOCKS);
            for (int y = guaranteedBelowSeamY; y >= level.getMinBuildHeight(); y--) {
                BlockState state = realBlockAt(level, x, y, 200);
                if (!state.isAir() && !isIgnorableFluid(state) && !isAcceptableBelowZeroSolid(state)) {
                    throw new GameTestAssertException(
                            "Chunk-seam column x=" + x + " has a non-Nether-floor solid block below Y=0 at y=" + y + ": " + state);
                }
            }
        }

        helper.succeed();
    }

    /**
     * Review follow-up (comment 57292): an earlier head only swapped surface
     * materials below Y=0 while reusing vanilla Overworld's own density/cave
     * shape -- "Nether-style... terrain", not just materials, requires the
     * underlying 3D shape to actually differ below the boundary, not merely
     * look the same with different blocks painted on. This compares our
     * registered generator against a second, pure-vanilla
     * {@code minecraft:overworld} generator (same biome source, same seed)
     * at the same coordinates: if the noise_settings' {@code final_density}
     * below Y=0 ever regresses back to reusing
     * {@code minecraft:overworld/final_density} unconditionally, every
     * sampled solid/air pair below Y=0 would match and this fails.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void belowZeroTerrainShapeDiffersFromVanillaOverworldGeometry(GameTestHelper helper) {
        ServerLevel ours = loadTerrainTestDimension(helper.getLevel());
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());

        // MINECRAFT-612: a fixed Y=-40..-8 absolute range assumed the old
        // fixed +/-6 seam amplitude, where that whole band was guaranteed
        // below ANY column's seam. The new default (-64, 0) range's seam
        // can sit anywhere in that interval depending on the column, so a
        // fixed absolute range can land above a given column's own local
        // seam (Overworld-shaped there) -- sample a fixed depth below each
        // column's OWN seam instead, same technique
        // boundaryAdjacentYMinus1AndMinus2UseNetherShape already uses.
        int sampleCount = 0;
        int differingCount = 0;
        int minBuildY = ours.getMinBuildHeight();
        for (int x = 0; x < 64; x += 8) {
            for (int z = 0; z < 64; z += 8) {
                double seam = NetherFloorOverworldPreset.seamHeight(ours, x, z);
                int y = (int) Math.floor(seam) - BIOME_BLEND_SAFETY_MARGIN_BLOCKS;
                if (y < minBuildY) {
                    continue;
                }
                boolean oursSolid = !realBlockAt(ours, x, y, z).isAir();
                boolean vanillaSolid = !realBlockAt(vanilla, x, y, z).isAir();
                sampleCount++;
                if (oursSolid != vanillaSolid) {
                    differingCount++;
                }
            }
        }

        if (sampleCount == 0) {
            throw new GameTestAssertException("No column had enough below-seam room for a valid sample");
        }

        // A handful of coincidental matches/mismatches is expected noise;
        // requiring a real double-digit fraction of divergence is what
        // actually distinguishes "different terrain shape" from "same
        // shape, different blocks" or random sampling luck.
        double differingFraction = (double) differingCount / sampleCount;
        if (differingFraction < 0.1) {
            throw new GameTestAssertException(
                    "Below-Y=0 solid/air shape matches vanilla minecraft:overworld in " + (sampleCount - differingCount) + "/" + sampleCount
                            + " sampled columns (only " + Math.round(differingFraction * 100) + "% differ) -- "
                            + "terrain geometry below Y=0 does not look meaningfully different from vanilla Overworld caves, only materials do");
        }

        helper.succeed();
    }

    /**
     * Self-review follow-up (comment 57295): the first fix's
     * {@code range_choice} input gradient (originally {@code from_y=-4,
     * to_y=0, max_exclusive=0.5}) actually selected vanilla Overworld
     * density at Y=-1 and Y=-2 -- both below Y=0, both still inside the
     * gradient's blend zone where the interpolated value was &gt;= 0.5 --
     * so the shape fix silently didn't apply at the two Y levels closest to
     * the boundary. {@link #belowZeroTerrainShapeDiffersFromVanillaOverworldGeometry}
     * only sampled Y=-40..-8 and could not have caught this.
     *
     * <p>MINECRAFT-608: the boundary is no longer a fixed Y=0 line, so
     * "2 blocks below the boundary" is no longer always Y=-2 -- it is
     * {@code floor(seamHeight(x,z)) - 2} for that column, per
     * {@link NetherFloorOverworldPreset#seamHeight}. This test samples that
     * column-relative offset (not a fixed absolute Y) across many columns
     * against the same pure-vanilla comparison generator, so it still
     * catches the original regression (nether density not actually
     * selected right at the boundary) under the new contoured seam.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void boundaryAdjacentYMinus1AndMinus2UseNetherShape(GameTestHelper helper) {
        ServerLevel ours = loadTerrainTestDimension(helper.getLevel());
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());

        for (int offsetBelowSeam : new int[] {1, 2}) {
            int sampleCount = 0;
            int differingCount = 0;
            for (int x = 0; x < 128; x += 8) {
                for (int z = 0; z < 128; z += 8) {
                    int y = (int) Math.floor(NetherFloorOverworldPreset.seamHeight(ours, x, z)) - offsetBelowSeam;
                    boolean oursSolid = !realBlockAt(ours, x, y, z).isAir();
                    boolean vanillaSolid = !realBlockAt(vanilla, x, y, z).isAir();
                    sampleCount++;
                    if (oursSolid != vanillaSolid) {
                        differingCount++;
                    }
                }
            }

            double differingFraction = (double) differingCount / sampleCount;
            if (differingFraction < 0.1) {
                throw new GameTestAssertException(
                        offsetBelowSeam + " block(s) below each column's own local seam, solid/air matches vanilla minecraft:overworld in "
                                + (sampleCount - differingCount) + "/" + sampleCount
                                + " sampled columns (only " + Math.round(differingFraction * 100) + "% differ) -- "
                                + "the Nether-shape density is not actually selected this close to the contoured boundary");
            }
        }

        helper.succeed();
    }

    /**
     * MINECRAFT-608 review follow-up (comments 7456561102 #1 / 7456561015 /
     * John's 57424): {@link #belowZeroIsNetherFloorAboveZeroStaysVanilla}
     * and {@link #seamIsConsistentAcrossNeighboringChunks} only prove
     * material correctness at a fixed, guaranteed-safe depth far from ANY
     * possible seam -- a flat-Y=0 implementation would pass those exact
     * same checks. Two earlier revisions of THIS test still didn't fix
     * that: a too-large margin had zero power to distinguish old from new
     * (the margin exceeded the seam's own amplitude, so the probe always
     * landed on ground both rules agree on), and reading the actual placed
     * block at a tighter, genuinely discriminating offset ran into
     * vanilla's own FEATURES step placing ore/rock blobs using a single
     * representative biome sample per 16x16 chunk (not per block) --
     * {@code minecraft:tuff} at (208,-17,144) on one CI run was that, not a
     * seam-alignment bug, and a wider-but-still-correct chunk-corner check
     * for it then failed to ever find an unambiguous chunk at all,
     * revealing that qualifying raised/lowered columns are often isolated
     * within their own chunk.
     *
     * <p>Sidesteps both problems by validating biome identity directly
     * (the exact input {@code surface_rule}'s own {@code minecraft:biome}
     * condition reads) through the REAL registered chunk generator's
     * {@link BiomeSource}, instead of reading a block that a later,
     * independent, per-chunk-approximate FEATURES pass could have
     * overwritten. This is a precise, deterministic check of "would
     * surface_rule select Nether materials here" -- needs no real chunk
     * generation (cheap enough to scan a wide area).
     *
     * <p>A THIRD revision still failed on hosted CI (run 47648772236) at
     * seam=-3.085, probe y=-2: {@code isBelowSeam} doesn't compare the
     * seam against the probed block directly, it compares against that
     * block's own QUART CELL anchor ({@code QuartPos.toBlock(QuartPos.fromBlock(y))}
     * -- floor-rounded to the nearest 4), and {@code -2}'s anchor is
     * {@code -4}, not {@code -2}. {@code -4 < -3.085} is true, so the real
     * decision is Nether even though the raw probe {@code -2} sits above
     * -3.085 -- not a bug, just quart-cell quantization, but it means a
     * probe offset has to be exactly quart-aligned to avoid this kind of
     * anchor/probe mismatch. {@link #ABOVE_PROBE_Y} and
     * {@link #BELOW_PROBE_Y} are both quart-aligned (their own anchor
     * equals themselves exactly), so the thresholds below are exactly the
     * values that make the real {@code isBelowSeam} formula (anchor
     * {@code <} seam) land on the expected side with no rounding ambiguity
     * at all -- still fails immediately under the prior flat-Y=0 rule.
     *
     * <p>MINECRAFT-612: these were originally {@code 0}/{@code -4} against
     * a fixed +/-6 seam amplitude around Y=0, where "seam &gt;= 0" and
     * "seam &lt;= -4" were both common across a modest sample. The default
     * bounds now span the full {@code (DEFAULT_LOWER_Y, DEFAULT_UPPER_Y)} =
     * (-64, 0) range, whose midpoint is -32, not 0 -- "seam &gt;= 0" is
     * now only reachable at the extreme {@code continentalness == 1.0},
     * essentially never sampled in practice (confirmed: a real hosted run
     * found zero qualifying columns). The thresholds/probes below are
     * re-centered on the new default midpoint instead.
     */
    private static final int ABOVE_PROBE_Y = -16;
    private static final int BELOW_PROBE_Y = -48;

    private static boolean isNetherBiomeAt(BiomeSource biomeSource, Climate.Sampler sampler, int x, int y, int z) {
        Holder<Biome> biome = biomeSource.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), sampler);
        return biome.unwrapKey().map(VANILLA_NETHER_BIOMES::contains).orElse(false);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void materialTracksLocalSeamOnPositiveAndNegativeContours(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());
        BiomeSource biomeSource = level.getChunkSource().getGenerator().getBiomeSource();
        Climate.Sampler sampler = level.getChunkSource().randomState().sampler();

        // Exactly the thresholds that make the real isBelowSeam formula
        // (quart anchor < seam) land on the expected side at the
        // quart-aligned probes above, with no rounding ambiguity: anchor
        // ABOVE_PROBE_Y < seam needs seam > ABOVE_PROBE_Y; anchor
        // BELOW_PROBE_Y >= seam needs seam <= BELOW_PROBE_Y.
        double raisedThreshold = ABOVE_PROBE_Y;
        double loweredThreshold = BELOW_PROBE_Y;
        boolean foundRaised = false;
        boolean foundLowered = false;
        int checked = 0;

        for (int x = -2048; x <= 2048 && !(foundRaised && foundLowered); x += 64) {
            for (int z = -2048; z <= 2048 && !(foundRaised && foundLowered); z += 64) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);

                if (!foundRaised && seam > raisedThreshold) {
                    foundRaised = true;
                    if (!isNetherBiomeAt(biomeSource, sampler, x, ABOVE_PROBE_Y, z)) {
                        throw new GameTestAssertException(
                                "(" + x + "," + ABOVE_PROBE_Y + "," + z + "), local seam " + seam
                                        + " (raised): at flat Y=0 but still below this column's raised seam, biome is NOT a vanilla Nether biome"
                                        + " -- the old flat Y=0 rule would have put Overworld biome/material here instead");
                    }
                    checked++;
                }

                if (!foundLowered && seam <= loweredThreshold) {
                    foundLowered = true;
                    if (isNetherBiomeAt(biomeSource, sampler, x, BELOW_PROBE_Y, z)) {
                        throw new GameTestAssertException(
                                "(" + x + "," + BELOW_PROBE_Y + "," + z + "), local seam " + seam
                                        + " (lowered): 4 blocks below flat Y=0 but already above this column's lowered seam, biome IS a vanilla Nether biome"
                                        + " -- the old flat Y=0 rule would have put Nether biome/material here instead");
                    }
                    checked++;
                }
            }
        }

        if (checked == 0) {
            throw new GameTestAssertException("No columns were actually checked");
        }
        if (!foundRaised) {
            throw new GameTestAssertException(
                    "No sampled column had a seam >= " + raisedThreshold + " (a clearly raised/positive contour) across a 64x64-chunk sample -- "
                            + "cannot confirm material correctness on the positive side of the contour this run");
        }
        if (!foundLowered) {
            throw new GameTestAssertException(
                    "No sampled column had a seam <= " + loweredThreshold + " (a clearly lowered/negative contour) across a 64x64-chunk sample -- "
                            + "cannot confirm material correctness on the negative side of the contour this run");
        }

        helper.succeed();
    }

    /**
     * MINECRAFT-608 acceptance evidence: the seam is a smooth, bounded,
     * seed-deterministic X/Z contour, not a flat line -- per John's
     * direction, "nearby columns transition at visibly different heights."
     * {@link NetherFloorOverworldPreset#seamHeight} is the exact density
     * function {@code nether_floor_overworld.json}'s {@code final_density}
     * gate uses (see that method's Javadoc), so checking it directly is
     * checking the real registered terrain's own boundary, not a
     * reimplementation.
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void seamHeightIsBoundedAndVariesAcrossNearbyColumns(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        // MINECRAFT-612: the bound is now the configured (default) lower/upper
        // Y range, not a fixed +/-amplitude around Y=0.
        double lowerY = NetherFloorOverworldPreset.DEFAULT_LOWER_Y;
        double upperY = NetherFloorOverworldPreset.DEFAULT_UPPER_Y;
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        java.util.Set<Double> distinctHeights = new java.util.HashSet<>();
        for (int x = 0; x < 256; x += 8) {
            for (int z = 0; z < 256; z += 8) {
                double height = NetherFloorOverworldPreset.seamHeight(level, x, z);
                if (height < lowerY - 1.0e-6 || height > upperY + 1.0e-6) {
                    throw new GameTestAssertException(
                            "seamHeight(" + x + "," + z + ") = " + height + " exceeds the [" + lowerY + ", " + upperY + "] block bound");
                }
                min = Math.min(min, height);
                max = Math.max(max, height);
                distinctHeights.add(Math.round(height * 100.0) / 100.0);
            }
        }

        if (distinctHeights.size() < 8) {
            throw new GameTestAssertException(
                    "Only " + distinctHeights.size() + " distinct seam heights found across a 32x32-column grid ("
                            + "min=" + min + " max=" + max + ") -- the boundary looks flat, not a varying contour");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void presetLeavesNetherAndEndOnVanillaSettings(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        RegistryAccess registryAccess = server.registryAccess();

        ResourceKey<WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        WorldPreset preset = registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        WorldDimensions dims = preset.createWorldDimensions();

        LevelStem netherStem = dims.get(LevelStem.NETHER)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:the_nether dimension entry"));
        LevelStem endStem = dims.get(LevelStem.END)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:the_end dimension entry"));

        if (!(netherStem.generator() instanceof NoiseBasedChunkGenerator netherGen) || !netherGen.stable(NoiseGeneratorSettings.NETHER)) {
            throw new GameTestAssertException("nether_floor_overworld's the_nether entry does not use vanilla minecraft:nether noise settings");
        }
        if (!(endStem.generator() instanceof NoiseBasedChunkGenerator endGen) || !endGen.stable(NoiseGeneratorSettings.END)) {
            throw new GameTestAssertException("nether_floor_overworld's the_end entry does not use vanilla minecraft:end noise settings");
        }

        helper.succeed();
    }
}
