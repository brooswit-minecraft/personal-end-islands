package com.brooswit.personalendislands;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;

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
 * <p><b>Climate sampling below the seam (per John's MINECRAFT-606 comment
 * 57364):</b> this class deliberately does <em>not</em> build a second,
 * Nether-native {@code RandomState}/{@code Climate.Sampler} for the Y&lt;0
 * branch. It reuses the single {@link Climate.Sampler} the caller passes in
 * -- which, for this preset, is still built from
 * {@code nether_floor_overworld.json}'s own {@code noise_router}, i.e. the
 * climate density functions are inherited from vanilla Overworld's
 * {@code temperature}/{@code vegetation}/{@code continents}/{@code erosion}
 * unchanged (only {@code final_density} and {@code surface_rule} are
 * overridden by this mod) -- and simply classifies the resulting climate
 * point against vanilla Nether's real parameter points instead of
 * Overworld's. This is the "first, simplest thing to try" John asked for.
 * {@code docs/overworld-nether-floor-biomes.md} records the GameTest
 * evidence of what distribution this actually produces and whether it was
 * judged good enough, or flagged as a follow-up for a genuine
 * Nether-native second sampler.
 *
 * <p>Height-aware selection switches at exactly the generator's own Y=0
 * seam ({@code quartY &lt; 0} selects the Nether branch, matching every
 * quart-cell whose full 4-block Y range is below Y=0): per the superseding
 * Jira direction, a gradual/blended transition right at that boundary is
 * explicitly acceptable now (not required to be pixel-perfect), so no
 * special-cased blend logic is implemented here -- vanilla's own biome
 * blending (already active in both parameter lists) is left to do its
 * usual job across the seam.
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

    /** True at a quart-space Y strictly below the generator's Y=0 seam -- see class Javadoc. */
    public static boolean isBelowSeam(int quartY) {
        return quartY < 0;
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        Climate.TargetPoint point = sampler.sample(x, y, z);
        Climate.ParameterList<Holder<Biome>> parameters =
                isBelowSeam(y) ? netherPreset.value().parameters() : overworldPreset.value().parameters();
        return parameters.findValue(point);
    }
}
