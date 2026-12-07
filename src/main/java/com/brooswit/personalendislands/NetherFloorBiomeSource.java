package com.brooswit.personalendislands;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.levelgen.DensityFunction;

import java.util.stream.Stream;

/**
 * Height-aware {@link BiomeSource} for the opt-in {@code nether_floor_overworld}
 * preset's {@code minecraft:overworld} dimension entry (MINECRAFT-606,
 * superseding MINECRAFT-605's ad hoc mob/glowstone handlers): at/above the
 * Y=0 seam it returns the exact same biomes a real vanilla Overworld would
 * (delegating to vanilla's own {@code minecraft:overworld}
 * {@link MultiNoiseBiomeSourceParameterList}); below it, it returns real
 * vanilla Nether biomes (delegating to vanilla's own {@code minecraft:nether}
 * parameter list) instead of a hand-authored "Nether-flavored" catalog.
 *
 * <p>Both parameter lists are resolved once, at decode time, from the real
 * registry entries named in the preset's own JSON ({@code overworld_preset}
 * / {@code nether_preset}, normally {@code minecraft:overworld} /
 * {@code minecraft:nether}) -- the same {@link MultiNoiseBiomeSourceParameterList#CODEC}
 * vanilla's own {@code minecraft:multi_noise} biome source uses for its
 * {@code preset} field, so this is ordinary, supported vanilla
 * datapack/registry machinery, not a private copy of vanilla's biome data.
 *
 * <p><b>Climate sampling below the seam -- MINECRAFT-609, superseding
 * MINECRAFT-606's "first, simplest thing" (John's original comment
 * 57364):</b> below the seam, this class now classifies against a real,
 * seed-correct, vanilla-Nether-native {@link Climate.Sampler}
 * ({@link NetherFloorNetherClimate#nativeOrFallback}) built from vanilla's
 * own {@code minecraft:nether} {@code NoiseGeneratorSettings} and the real
 * world seed, instead of reusing the caller's Overworld-inherited sampler
 * against Nether's parameter points. MINECRAFT-606 originally shipped the
 * latter, simpler approach as a deliberate first attempt; it was
 * empirically shown (see {@code docs/overworld-nether-floor-biomes.md}'s
 * "Climate sampling below the seam" section) to produce real but
 * seed/area-dependent biome variety, sometimes degenerating to
 * {@code nether_wastes} alone -- exactly the symptom John reported from a
 * real Zippy preview, which is what this slice fixes. At/above the seam,
 * sampling is completely unchanged: the caller's own inherited sampler
 * against {@code overworldPreset}, same as before.
 * {@code docs/overworld-nether-climate-sampling.md} records this slice's
 * own real evidence.
 *
 * <p><b>MINECRAFT-608 -- tracking the contoured seam, not a flat Y=0
 * line:</b> height-aware selection now switches at this column's local
 * seam height ({@link NetherFloorOverworldPreset#seamHeight}), the same
 * {@code minecraft:overworld/continents}-driven contour
 * {@code nether_floor_overworld.json}'s {@code final_density} gate uses,
 * sampled here directly off the {@link Climate.Sampler}'s own
 * {@code continentalness} density function (the exact density
 * {@code RandomState} builds from that JSON's {@code "continents"} router
 * entry) so biome selection tracks the same contour the terrain shape
 * does instead of splitting at an independent flat line. Per the
 * superseding Jira direction, a gradual/blended transition right at that
 * boundary is explicitly acceptable (not required to be pixel-perfect),
 * so no special-cased blend logic is implemented here -- vanilla's own
 * biome blending (already active in both parameter lists) is left to do
 * its usual job across the seam.
 *
 * <p><b>MINECRAFT-612 -- configurable bounds:</b> {@link #isBelowSeam}
 * reads {@link NetherFloorBoundaryConfig#currentBounds()} and passes it
 * explicitly into {@link NetherFloorOverworldPreset#isBelowSeamGivenContinentalness},
 * so biome selection tracks the same configured lower/upper Y bounds the
 * terrain gate ({@link NetherFloorSeamGateDensityFunction}) and every
 * other seam-relative check in this mod now do, instead of a fixed
 * amplitude around Y=0.
 */
public final class NetherFloorBiomeSource extends BiomeSource {

    public static final MapCodec<NetherFloorBiomeSource> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            MultiNoiseBiomeSourceParameterList.CODEC.fieldOf("overworld_preset")
                                    .forGetter(source -> source.overworldPreset),
                            MultiNoiseBiomeSourceParameterList.CODEC.fieldOf("nether_preset")
                                    .forGetter(source -> source.netherPreset))
                    .apply(instance, NetherFloorBiomeSource::new));

    private final Holder<MultiNoiseBiomeSourceParameterList> overworldPreset;
    private final Holder<MultiNoiseBiomeSourceParameterList> netherPreset;

    public NetherFloorBiomeSource(
            Holder<MultiNoiseBiomeSourceParameterList> overworldPreset,
            Holder<MultiNoiseBiomeSourceParameterList> netherPreset) {
        this.overworldPreset = overworldPreset;
        this.netherPreset = netherPreset;
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return Stream.concat(
                overworldPreset.value().parameters().values().stream().map(Pair::getSecond),
                netherPreset.value().parameters().values().stream().map(Pair::getSecond));
    }

    /**
     * True at a quart-space (x, y, z) strictly below this column's local
     * seam height, read off the sampler's own {@code continentalness}
     * density function -- see class Javadoc. {@code sampler} is the exact
     * {@link Climate.Sampler} the caller already built from this preset's
     * own {@code noise_router}, so this is the same seed-aware contour
     * {@code nether_floor_overworld.json}'s {@code final_density} uses, not
     * an independently-seeded approximation of it.
     */
    public static boolean isBelowSeam(Climate.Sampler sampler, int quartX, int quartY, int quartZ) {
        int blockX = QuartPos.toBlock(quartX);
        int blockZ = QuartPos.toBlock(quartZ);
        double continentalness = sampler.continentalness()
                .compute(new DensityFunction.SinglePointContext(blockX, 0, blockZ));
        NetherFloorOverworldPreset.Bounds bounds = NetherFloorBoundaryConfig.currentBounds();
        return NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(continentalness, quartY, bounds.lowerY(), bounds.upperY());
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        boolean belowSeam = isBelowSeam(sampler, x, y, z);
        Climate.Sampler samplingSampler = NetherFloorNetherClimate.nativeOrFallback(this, belowSeam, sampler);
        Climate.TargetPoint point = samplingSampler.sample(x, y, z);
        Climate.ParameterList<Holder<Biome>> parameters =
                belowSeam ? netherPreset.value().parameters() : overworldPreset.value().parameters();
        return parameters.findValue(point);
    }
}
