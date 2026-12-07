package com.brooswit.personalendislands;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Identifies a {@link ServerLevel} running the registered
 * {@code personalendislands:nether_floor_overworld} noise settings (the
 * opt-in World Type added by MINECRAFT-601), and the seam within it where
 * that terrain actually becomes Nether-like.
 *
 * <p>This preset's {@code minecraft:overworld} dimension entry reuses
 * vanilla Overworld biome IDs ({@code biome_source.preset: "minecraft:overworld"}
 * in {@code nether_floor_overworld.json}), so a biome check alone cannot
 * distinguish it from a normal Overworld. Keying off the generator's noise
 * settings identity instead -- the same check
 * {@code NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings}
 * already uses via {@link NoiseBasedChunkGenerator#stable} -- naturally
 * protects normal Overworld worlds, the real Nether/End (different
 * settings keys), and personal islands (a different, non-noise chunk
 * generator) without needing a dimension-key check that would also make
 * this untestable via the throwaway dynamic-dimension GameTest pattern
 * MINECRAFT-601 established.
 *
 * <p><b>MINECRAFT-608 -- the seam is a contour, not a flat Y=0 line:</b>
 * per John's direction, the boundary now varies smoothly with X/Z instead
 * of sitting at a fixed height. {@link #seamHeight} reproduces the active
 * contour formula in Java by reading the same registered density function
 * back off the level's own {@code RandomState} (the same seed-aware
 * instance the chunk generator itself uses) so every seam-relative check
 * in this mod -- terrain, biomes, mob spawns, zombification -- tracks the
 * identical contour rather than drifting into a second, independent flat
 * line. Gameplay portal routing ({@code PlayerEventHandler}) deliberately
 * still splits at a flat Y=0 -- John's brief calls that out explicitly as
 * unchanged.
 *
 * <p><b>MINECRAFT-612 -- configurable lower/upper Y bounds, superseding
 * 608's fixed +/-6 amplitude:</b> per John's direction ("nether fluctuation
 * height should be configurable, but the height should by default go
 * between -64 and 0"), the seam now linearly interpolates between a
 * configurable {@code lowerY} and {@code upperY} (read from
 * {@link NetherFloorBoundaryConfig}, default {@link #DEFAULT_LOWER_Y}/
 * {@link #DEFAULT_UPPER_Y}) as {@code minecraft:overworld/continents}
 * swings across its full [-1, 1] range, instead of swinging +/-6 blocks
 * around a fixed Y=0 midpoint. {@code nether_floor_overworld.json}'s
 * {@code noise_router.final_density.input} no longer bakes a literal
 * multiplier; it now invokes the registered
 * {@code personalendissland:nether_floor_seam_gate} custom density
 * function ({@link NetherFloorSeamGateDensityFunction}), which reads the
 * same live config this class does, so terrain shape tracks config
 * changes exactly like biome selection ({@link NetherFloorBiomeSource}) and
 * every other seam-relative check in this mod already does -- see that
 * class's Javadoc. The pure arithmetic below ({@link
 * #seamHeightFromContinentalness(double, double, double)} and {@link
 * #isBelowSeamGivenContinentalness(double, int, double, double)}) takes
 * {@code lowerY}/{@code upperY} as explicit parameters rather than reading
 * {@link NetherFloorBoundaryConfig} itself, deliberately: this class must
 * stay loadable with zero engine/registry bootstrap (see
 * {@code NetherFloorSeamArithmeticTest}'s class Javadoc for why), and while
 * {@link NetherFloorBoundaryConfig}'s own {@code ModConfigSpec} does not
 * require Minecraft's registries, keeping the bounds as plain parameters
 * here means this class's no-boot guarantee never depends on that staying
 * true.
 */
public final class NetherFloorOverworldPreset {

    public static final ResourceKey<NoiseGeneratorSettings> SETTINGS_KEY = ResourceKey.create(
            Registries.NOISE_SETTINGS,
            ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));

    /** Default lower Y bound of the seam's fluctuation range -- this preset's own world floor (matches {@code noise.min_y}). */
    public static final double DEFAULT_LOWER_Y = -64.0;
    /** Default upper Y bound of the seam's fluctuation range -- John's original Y=0 midpoint. */
    public static final double DEFAULT_UPPER_Y = 0.0;

    private NetherFloorOverworldPreset() {
    }

    /**
     * A validated (lowerY, upperY) pair for the seam's fluctuation range.
     * {@link NetherFloorBoundaryConfig#currentBounds()} is the only
     * producer in production code; constructed directly in tests to inject
     * specific bounds without touching the live config.
     */
    public record Bounds(double lowerY, double upperY) {
    }

    /**
     * True iff (lowerY, upperY) is an acceptable seam-fluctuation range:
     * both finite and strictly ordered. Does not check against this
     * preset's own world Y limits -- {@link NetherFloorBoundaryConfig}'s
     * {@code ModConfigSpec} range already clamps each bound independently
     * to those limits before this ordering check ever runs.
     */
    public static boolean isValidBoundary(double lowerY, double upperY) {
        return Double.isFinite(lowerY) && Double.isFinite(upperY) && lowerY < upperY;
    }

    public static boolean isNetherFloorOverworld(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator
                && generator.stable(SETTINGS_KEY);
    }

    /**
     * The local seam height at this column, in blocks -- 0 at
     * {@code continentalness == 0}, swinging up to +/- {@link #SEAM_AMPLITUDE_BLOCKS}
     * at the extremes. Matches {@code nether_floor_overworld.json}'s
     * {@code final_density.input} formula exactly (see class Javadoc).
     */
    public static double seamHeight(ServerLevel level, int x, int z) {
        return seamHeight(level.getChunkSource().randomState(), x, z);
    }

    /**
     * MINECRAFT-612 review follow-up (John, comment 57536 -- "check both
     * ServerLevel and WorldGenRegion paths"): a {@link WorldGenLevel}
     * (concretely a {@code WorldGenRegion} during real chunk generation,
     * e.g. inside {@code ChunkGenerator#applyBiomeDecoration}) only
     * declares {@link net.minecraft.world.level.chunk.ChunkSource}'s
     * generic return type for {@code getChunkSource()}, not the concrete
     * {@link ServerChunkCache} that carries {@code randomState()} -- but
     * every {@code ChunkSource} this mod ever runs against (a real
     * {@code ServerLevel}'s own, or a {@code WorldGenRegion}'s delegated-
     * through-to-the-real-level one) actually is one, the same way
     * {@link #isNetherFloorOverworld} already assumes a concrete
     * {@code NoiseBasedChunkGenerator}. See {@link #seamHeight(RandomState, int, int)}
     * for the shared core both this and {@link #seamHeight(ServerLevel, int, int)}
     * delegate to.
     */
    public static double seamHeight(WorldGenLevel level, int x, int z) {
        return seamHeight(((ServerChunkCache) level.getChunkSource()).randomState(), x, z);
    }

    /** Shared core of both {@code seamHeight} overloads -- see their Javadoc. */
    public static double seamHeight(RandomState randomState, int x, int z) {
        DensityFunction continentalness = randomState.sampler().continentalness();
        double sample = continentalness.compute(new DensityFunction.SinglePointContext(x, 0, z));
        Bounds bounds = NetherFloorBoundaryConfig.currentBounds();
        return seamHeightFromContinentalness(sample, bounds.lowerY(), bounds.upperY());
    }

    /**
     * Pure arithmetic half of {@link #seamHeight} -- the clamp+interpolate
     * formula applied to an already-sampled continentalness value, with no
     * engine/registry dependency at all (John's comment 57458, extended by
     * MINECRAFT-612 to take explicit bounds instead of a fixed amplitude).
     * Lets the branch arithmetic itself be unit tested with injected
     * values (no server/GameTestServer boot), separately from whether the
     * real density function is wired up correctly -- see
     * {@code NetherFloorSeamArithmeticTest}. {@code continentalness == -1}
     * maps to {@code lowerY}, {@code +1} maps to {@code upperY}, {@code 0}
     * maps to their midpoint; out-of-range samples clamp to [-1, 1] first,
     * never extrapolating past {@code lowerY}/{@code upperY}.
     */
    public static double seamHeightFromContinentalness(double continentalness, double lowerY, double upperY) {
        double clamped = Mth.clamp(continentalness, -1.0, 1.0);
        return Mth.lerp((clamped + 1.0) * 0.5, lowerY, upperY);
    }

    /**
     * Pure arithmetic half of {@code NetherFloorBiomeSource#isBelowSeam} --
     * the seam-height formula and the quart-anchor-vs-seam comparison,
     * given an already-sampled continentalness value, with no
     * engine/registry dependency at all (John's comment 57458: inject a
     * continentalness value directly rather than search for a seed where a
     * real sample happens to land on the discriminating side).
     *
     * <p>Deliberately kept on this class, not on {@code NetherFloorBiomeSource}:
     * that class's static {@code CODEC} field transitively triggers
     * {@code BuiltInRegistries}/{@code FeatureFlags} static init the
     * moment the class is loaded (confirmed locally -- fails outside a
     * full NeoForge modlauncher boot with "Not bootstrapped" / a
     * {@code LoadingModList} NPE, even after calling vanilla's own
     * {@code Bootstrap.bootStrap()}), which would defeat the entire point
     * of a no-boot unit test. This class has no such static initializer.
     *
     * <p>Note that {@code quartY}'s own anchor ({@link net.minecraft.core.QuartPos#toBlock})
     * is the only quart-rounding this formula itself performs -- which
     * world X/Z the caller's continentalness value came from (and that it
     * would really be sampled at that quart cell's own anchor, e.g. world
     * x=15 maps to block x=12, x=16 to x=16 unchanged) is a fact about the
     * real engine's density function, not something this pure method can
     * confirm by itself.
     */
    public static boolean isBelowSeamGivenContinentalness(double continentalness, int quartY, double lowerY, double upperY) {
        double seam = seamHeightFromContinentalness(continentalness, lowerY, upperY);
        return net.minecraft.core.QuartPos.toBlock(quartY) < seam;
    }

    /** True at (x, y, z) strictly below this column's local seam height -- see class Javadoc. */
    public static boolean isActiveBelowZero(ServerLevel level, int x, int y, int z) {
        return isNetherFloorOverworld(level) && y < seamHeight(level, x, z);
    }
}
