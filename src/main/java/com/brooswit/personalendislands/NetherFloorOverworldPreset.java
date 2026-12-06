package com.brooswit.personalendislands;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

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
 * of sitting at a fixed height. {@code nether_floor_overworld.json}'s
 * {@code noise_router.final_density} gate no longer compares absolute Y
 * directly against 0; it compares Y against {@code SEAM_AMPLITUDE_BLOCKS *
 * clamp(minecraft:overworld/continents, -1, 1)} (see that JSON's
 * {@code final_density.input}), i.e. the real vanilla Overworld
 * continentalness density function, bounded and scaled, shifts the local
 * seam height by up to {@code SEAM_AMPLITUDE_BLOCKS} blocks either way.
 * {@link #seamHeight} reproduces that exact formula in Java by reading the
 * same registered density function back off the level's own
 * {@code RandomState} (the same seed-aware instance the chunk generator
 * itself uses) so every seam-relative check in this mod -- terrain,
 * biomes, mob spawns, zombification -- tracks the identical contour rather
 * than drifting into a second, independent flat line. Gameplay portal
 * routing ({@code PlayerEventHandler}) deliberately still splits at a flat
 * Y=0 -- John's brief calls that out explicitly as unchanged.
 */
public final class NetherFloorOverworldPreset {

    public static final ResourceKey<NoiseGeneratorSettings> SETTINGS_KEY = ResourceKey.create(
            Registries.NOISE_SETTINGS,
            ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));

    /**
     * How far the seam may bow above or below Y=0, in blocks. Must match the
     * literal {@code -6.0} multiplier in {@code nether_floor_overworld.json}'s
     * {@code final_density.input} exactly -- both read the same
     * {@code minecraft:overworld/continents} density function, so a mismatch
     * here would desync Java's notion of "below the seam" from the terrain's.
     */
    public static final double SEAM_AMPLITUDE_BLOCKS = 6.0;

    private NetherFloorOverworldPreset() {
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
        DensityFunction continentalness = level.getChunkSource().randomState().sampler().continentalness();
        double sample = continentalness.compute(new DensityFunction.SinglePointContext(x, 0, z));
        return seamHeightFromContinentalness(sample);
    }

    /**
     * Pure arithmetic half of {@link #seamHeight} -- the clamp+scale
     * formula applied to an already-sampled continentalness value, with no
     * engine/registry dependency at all (John's comment 57458). Lets the
     * branch arithmetic itself be unit tested with injected values (no
     * server/GameTestServer boot), separately from whether the real
     * density function is wired up correctly -- see
     * {@code NetherFloorSeamArithmeticTest}.
     */
    public static double seamHeightFromContinentalness(double continentalness) {
        return SEAM_AMPLITUDE_BLOCKS * Mth.clamp(continentalness, -1.0, 1.0);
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
    public static boolean isBelowSeamGivenContinentalness(double continentalness, int quartY) {
        double seam = seamHeightFromContinentalness(continentalness);
        return net.minecraft.core.QuartPos.toBlock(quartY) < seam;
    }

    /** True at (x, y, z) strictly below this column's local seam height -- see class Javadoc. */
    public static boolean isActiveBelowZero(ServerLevel level, int x, int y, int z) {
        return isNetherFloorOverworld(level) && y < seamHeight(level, x, z);
    }
}
