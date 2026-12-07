package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/**
 * MINECRAFT-612 review follow-up (John, comment 57536: "check both
 * ServerLevel and WorldGenRegion paths"). This preset's own registered
 * {@code personalendislands:nether_floor_noise} chunk generator type --
 * otherwise an exact drop-in for vanilla's {@code minecraft:noise}
 * ({@link NoiseBasedChunkGenerator}, which this class extends unchanged in
 * every other respect) -- so that ordinary chunk generation for the
 * opt-in {@code nether_floor_overworld} preset's {@code minecraft:overworld}
 * dimension entry (see {@code nether_floor_overworld.json}'s
 * {@code world_preset}) routes through {@link #applyBiomeDecoration}
 * below instead of vanilla's own.
 *
 * <p>{@link NetherFloorGlowstoneHandler}'s route (1) (its own explicit
 * {@code Feature#GLOWSTONE_BLOB} call, made against a real, already-
 * loaded {@link net.minecraft.server.level.ServerLevel}) could already be
 * write-time-guarded directly, since that handler controls the call. Real
 * vanilla Nether biomes' own native {@code glowstone_extra} decoration
 * (route 2) cannot: it runs entirely inside vanilla's own
 * {@code ChunkGenerator#applyBiomeDecoration}, called by the engine's own
 * generation pipeline against its own, internally-built
 * {@code WorldGenRegion} -- a {@code WorldGenLevel}, never a
 * {@code ServerLevel} -- with no call site this mod otherwise controls,
 * and NeoForge 21.1 fires no event around that step to intercept. That
 * method is a plain {@code public void}, not {@code final} and not
 * Mixin-only, so this registered generator subclass overrides it: wraps
 * the {@code WorldGenLevel} it is handed with the exact same
 * {@link NetherFloorGlowstoneHandler#seamGuardedLevel} guard route (1)
 * already uses, then delegates to vanilla's own implementation. Every
 * block any feature writes during ordinary decoration for this preset --
 * glowstone included, from either route -- is checked against its own
 * destination column's seam at the moment of the write.
 */
public final class NetherFloorNoiseChunkGenerator extends NoiseBasedChunkGenerator {

    public static final MapCodec<NetherFloorNoiseChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            BiomeSource.CODEC.fieldOf("biome_source").forGetter(NetherFloorNoiseChunkGenerator::biomeSourceForCodec),
                            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NetherFloorNoiseChunkGenerator::generatorSettings))
                    .apply(instance, NetherFloorNoiseChunkGenerator::new));

    public NetherFloorNoiseChunkGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings) {
        super(biomeSource, settings);
    }

    private BiomeSource biomeSourceForCodec() {
        return this.biomeSource;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
        super.applyBiomeDecoration(NetherFloorGlowstoneHandler.seamGuardedLevel(level), chunk, structureManager);
    }
}
