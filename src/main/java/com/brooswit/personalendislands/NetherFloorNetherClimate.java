package com.brooswit.personalendislands;

import com.mojang.logging.LogUtils;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.slf4j.Logger;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MINECRAFT-609: a genuine, seed-correct, vanilla-Nether-native
 * {@link Climate.Sampler} for {@link NetherFloorBiomeSource}'s below-seam
 * branch, replacing MINECRAFT-606's "first, simplest thing" of reusing the
 * caller's inherited Overworld climate sampler against Nether's parameter
 * points (see {@code docs/overworld-nether-floor-biomes.md}'s "Climate
 * sampling below the seam" section -- that approach was empirically shown
 * to produce real but seed/area-dependent variety, sometimes degenerating
 * to {@code nether_wastes} alone, which is the exact symptom John reported
 * from the Zippy preview).
 *
 * <p><b>Why a level-load hook, and why it must also be called directly by
 * tests:</b> {@link net.minecraft.world.level.biome.BiomeSource#getNoiseBiome}
 * is never handed the world seed or registry access directly, only a
 * caller-supplied {@code Climate.Sampler} (see
 * {@code NetherFloorBiomeSource}'s class Javadoc). Building a real,
 * correctly-seeded Nether {@link RandomState} needs both
 * ({@link RandomState#create(NoiseGeneratorSettings, HolderGetter, long)}),
 * so this class captures them once, lazily, the moment a
 * {@code nether_floor_overworld}-preset level actually loads, via NeoForge's
 * {@link LevelEvent.Load} -- confirmed from this environment's own
 * decompiled {@code MinecraftServer#createLevels} to fire for every real
 * server dimension (including this preset's {@code minecraft:overworld}
 * entry) strictly before any spawn-chunk generation or biome query can
 * happen, so production use is always primed before it is needed.
 *
 * <p>Confirmed directly (decompiled {@code dynamicdimensions-neoforge}
 * {@code 0.10.0+cb83d221-dirty}, the exact version this repo depends on --
 * no {@code LevelEvent}/{@code NeoForge.EVENT_BUS} reference anywhere in
 * its jar): {@code DynamicDimensionRegistry#loadDynamicDimension}, the
 * throwaway-dimension mechanism this mod's own GameTest suite uses, does
 * <em>not</em> fire {@link LevelEvent.Load} for the levels it creates. So a
 * GameTest exercising the real registered preset must call {@link #prime}
 * directly right after creating its dynamic test dimension -- the same
 * convention this test suite already follows for other handlers that key
 * off real lifecycle events the dynamic-dimension path skips (see
 * {@code NetherFloorBiomeGameTests#generateAndDecorateSampleGrid}, which
 * manually re-posts {@code ChunkEvent.Load}/{@code LevelTickEvent.Post} for
 * exactly this reason).
 *
 * <p><b>Caching, and why the cache is keyed by the caller's own sampler
 * instance:</b> {@code getNoiseBiome} has no level reference to key a
 * per-level cache by. But every real caller within one level -- the chunk
 * generator's own biome queries and {@code ServerLevel#getBiome} alike --
 * is confirmed (by construction: {@link net.minecraft.server.level.ServerChunkCache#randomState()}
 * builds exactly one {@link RandomState} per level, cached for its whole
 * lifetime) to always pass the exact same {@code Climate.Sampler} instance,
 * {@code level.getChunkSource().randomState().sampler()}. That instance
 * therefore doubles as a free, level-unique identity key: priming reads it
 * directly off the level, the biome source reads it from its own method
 * parameter, and both always agree on the same object for the same level.
 *
 * <p>If a below-seam query ever arrives for a sampler this class was never
 * primed for (a real coding error eagerly guarded against here, not an
 * expected production path -- see class Javadoc above for why real play is
 * always primed in time), {@link #nativeOrFallback} falls back to the
 * caller's own sampler, logging once, rather than throwing out of
 * worldgen -- the same degraded-but-not-broken behavior MINECRAFT-606
 * shipped as its baseline.
 */
public final class NetherFloorNetherClimate {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Map<Climate.Sampler, Climate.Sampler> NETHER_SAMPLER_BY_CALLER_SAMPLER = new ConcurrentHashMap<>();
    private static volatile boolean loggedMissingPrime = false;

    private NetherFloorNetherClimate() {
    }

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            prime(level);
        }
    }

    /**
     * Builds (if not already built) and caches the real vanilla-Nether-native
     * {@link Climate.Sampler} for {@code level}, keyed by that level's own
     * caller-visible sampler instance. Idempotent -- safe to call more than
     * once for the same level (the real production path via
     * {@link #onLevelLoad} and a GameTest's own direct call cannot
     * double-build).
     */
    public static void prime(ServerLevel level) {
        Climate.Sampler callerSampler = level.getChunkSource().randomState().sampler();
        NETHER_SAMPLER_BY_CALLER_SAMPLER.computeIfAbsent(callerSampler, ignored -> buildNetherNativeSampler(level));
    }

    private static Climate.Sampler buildNetherNativeSampler(ServerLevel level) {
        HolderLookup.Provider registries = level.registryAccess();
        NoiseGeneratorSettings netherSettings =
                registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.NETHER).value();
        HolderGetter<NormalNoise.NoiseParameters> noises = registries.lookupOrThrow(Registries.NOISE);
        RandomState netherRandomState = RandomState.create(netherSettings, noises, level.getSeed());
        return netherRandomState.sampler();
    }

    /**
     * {@code null} if {@code callerSampler} was never primed via {@link #prime}
     * (or the {@link #onLevelLoad} hook) -- the normal "not this preset" case,
     * since this cache is only ever populated for {@code nether_floor_overworld}
     * levels.
     */
    private static Climate.Sampler netherNativeSamplerFor(Climate.Sampler callerSampler) {
        return NETHER_SAMPLER_BY_CALLER_SAMPLER.get(callerSampler);
    }

    /**
     * Pure dispatch decision, deliberately factored out and independent of
     * any real {@code Climate.Sampler}/{@code ServerLevel} instance so it is
     * unit-testable with plain stand-in objects and no Minecraft bootstrap
     * at all (see {@code NetherFloorNetherClimateDispatchTest}): below the
     * seam, prefer a real Nether-native sampler when one is available;
     * otherwise (at/above the seam, or below it but genuinely unprimed) use
     * the caller's own sampler.
     */
    static <T> T choose(boolean belowSeam, T callerSampler, T netherNativeSamplerOrNull) {
        return belowSeam && netherNativeSamplerOrNull != null ? netherNativeSamplerOrNull : callerSampler;
    }

    /**
     * What {@link NetherFloorBiomeSource#getNoiseBiome} actually calls: the
     * real Nether-native sampler for {@code callerSampler}'s level when
     * {@code belowSeam} and primed, otherwise {@code callerSampler} itself
     * (unchanged at/above the seam, and a logged, non-fatal fallback if a
     * below-seam query somehow arrives unprimed).
     */
    public static Climate.Sampler nativeOrFallback(boolean belowSeam, Climate.Sampler callerSampler) {
        Climate.Sampler netherNative = belowSeam ? netherNativeSamplerFor(callerSampler) : null;
        if (belowSeam && netherNative == null && !loggedMissingPrime) {
            loggedMissingPrime = true;
            LOGGER.warn(
                    "MINECRAFT-609: below-seam biome query arrived for a nether_floor_overworld level whose "
                            + "Nether-native climate sampler was never primed (missing LevelEvent.Load, or a "
                            + "GameTest dynamic dimension that skipped NetherFloorNetherClimate#prime) -- "
                            + "falling back to the inherited Overworld sampler for this and any further "
                            + "unprimed query.");
        }
        return choose(belowSeam, callerSampler, netherNative);
    }
}
