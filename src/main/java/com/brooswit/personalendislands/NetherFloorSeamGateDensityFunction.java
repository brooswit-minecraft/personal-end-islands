package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * MINECRAFT-612: the registered {@code personalendislands:nether_floor_seam_gate}
 * density function type -- {@code nether_floor_overworld.json}'s
 * {@code noise_router.final_density.input} now invokes this instead of
 * baking a fixed {@code -6.0} multiplier, so the terrain-shape branch
 * (Nether-style noise below the seam vs. vanilla Overworld terrain above
 * it) tracks the same live, configurable {@link NetherFloorBoundaryConfig}
 * bounds every other seam-relative system in this mod already does (see
 * {@link NetherFloorOverworldPreset} class Javadoc).
 *
 * <p>Output is {@code clamp(y - seamHeight(continentalness) + 1, 0, 1)} --
 * the exact shape the old hand-written JSON arithmetic produced (a
 * strictly-less-than-seam test with a 1-block interpolation band right at
 * the seam, consumed by the surrounding {@code minecraft:range_choice}'s
 * {@code max_exclusive: 1.0} threshold), just with {@code seamHeight} now
 * reading {@link NetherFloorOverworldPreset#seamHeightFromContinentalness}
 * against configured bounds instead of a fixed amplitude around Y=0.
 *
 * <p>Wraps (rather than replaces) the {@code continentalness} sub-function
 * so it stays a real node in the density-function tree: {@link #mapAll}
 * forwards into it like every other wrapping vanilla density function
 * (e.g. {@code DensityFunctions.Clamp}), so {@code RandomState}'s own
 * caching/optimizing visitor still reaches it instead of this node
 * silently opting the whole subtree out of that optimization.
 */
public record NetherFloorSeamGateDensityFunction(DensityFunction continentalness) implements DensityFunction {

    public static final MapCodec<NetherFloorSeamGateDensityFunction> DATA_CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            DensityFunction.HOLDER_HELPER_CODEC.fieldOf("continentalness")
                                    .forGetter(NetherFloorSeamGateDensityFunction::continentalness))
                    .apply(instance, NetherFloorSeamGateDensityFunction::new));
    public static final KeyDispatchDataCodec<NetherFloorSeamGateDensityFunction> CODEC = KeyDispatchDataCodec.of(DATA_CODEC);

    @Override
    public double compute(DensityFunction.FunctionContext context) {
        NetherFloorOverworldPreset.Bounds bounds = NetherFloorBoundaryConfig.currentBounds();
        double sample = continentalness.compute(context);
        double seam = NetherFloorOverworldPreset.seamHeightFromContinentalness(sample, bounds.lowerY(), bounds.upperY());
        return Mth.clamp(context.blockY() - seam + 1.0, 0.0, 1.0);
    }

    @Override
    public void fillArray(double[] array, DensityFunction.ContextProvider contextProvider) {
        continentalness.fillArray(array, contextProvider);
        // Bounds read once per batch, not once per point: config doesn't change mid-generation.
        NetherFloorOverworldPreset.Bounds bounds = NetherFloorBoundaryConfig.currentBounds();
        for (int i = 0; i < array.length; i++) {
            double seam = NetherFloorOverworldPreset.seamHeightFromContinentalness(array[i], bounds.lowerY(), bounds.upperY());
            array[i] = Mth.clamp(contextProvider.forIndex(i).blockY() - seam + 1.0, 0.0, 1.0);
        }
    }

    @Override
    public DensityFunction mapAll(DensityFunction.Visitor visitor) {
        return visitor.apply(new NetherFloorSeamGateDensityFunction(continentalness.mapAll(visitor)));
    }

    @Override
    public double minValue() {
        return 0.0;
    }

    @Override
    public double maxValue() {
        return 1.0;
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}
