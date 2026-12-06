package com.brooswit.personalendislands;

import com.mojang.logging.LogUtils;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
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
 * <p><b>Caching, keyed by the {@link NetherFloorBiomeSource} INSTANCE, not
 * by any {@code Climate.Sampler} -- a real bug John found and this revision
 * fixes:</b> an earlier revision of this class cached by the CALLER's own
 * {@code Climate.Sampler} instance ({@code level.getChunkSource().randomState().sampler()}),
 * reasoning that every real caller within one level always passes that
 * exact object. That reasoning is wrong for the one call site that matters
 * most -- real fresh-chunk generation. Confirmed directly in this
 * environment's own decompiled sources:
 * {@code NoiseBasedChunkGenerator#doFill} calls
 * {@code chunk.fillBiomesFromNoise(biomeResolver, noiseChunk.cachedClimateSampler(random.router(), spawnTarget))} --
 * {@code NoiseChunk#cachedClimateSampler} constructs a BRAND NEW
 * {@code Climate.Sampler}, wrapping the router's density functions with
 * {@code NoiseChunk}'s own per-chunk memoizing {@code wrap} visitor, a
 * DIFFERENT object every time from {@code randomState.sampler()}. So the
 * sampler {@link NetherFloorBiomeSource#getNoiseBiome} actually receives
 * during real fresh generation never matched the one primed against,
 * silently falling back to the inherited sampler for every real chunk this
 * mod generates -- the one-shot fallback warning logged once early (from an
 * unrelated NeoForge dimension-validation pass) and then went silent,
 * masking that every subsequent real below-seam biome assignment was still
 * using the old, pre-MINECRAFT-609 approximation.
 *
 * <p>The fix: cache keyed by the {@code NetherFloorBiomeSource} instance
 * itself (passed explicitly by {@code getNoiseBiome}, which always has
 * {@code this}), not by any sampler. This is correct because, confirmed
 * directly ({@code WorldPreset#dimensions} is a plain {@code Map} field
 * populated once at registry-decode time; {@code createWorldDimensions()}
 * wraps that SAME map, never re-decoding), the registered preset's
 * {@code NetherFloorBiomeSource} is a REGISTRY-LEVEL SINGLETON for this
 * mod's entire server session -- one real production server (one seed, one
 * registry decode) has exactly one instance for its whole lifetime, and
 * {@link #prime} re-derives it the same way every time
 * ({@code level.getChunkSource().getGenerator()} -&gt;
 * {@code NoiseBasedChunkGenerator#getBiomeSource()}), so priming and
 * lookup always agree by construction -- no ephemeral per-chunk sampler
 * object ever enters the key. This also safely covers GameTest's own
 * shared-fixture-generator pattern (many throwaway dynamic dimensions
 * reusing the SAME registry-singleton generator/BiomeSource instance):
 * since they all additionally share this environment's one fixed
 * GameTestServer seed, one cached entry per instance stays correct for all
 * of them simultaneously. A real server that restarts with a different
 * seed re-decodes its registries fresh, producing a brand new
 * {@code NetherFloorBiomeSource} instance (and a fresh {@code LevelEvent.Load}
 * to re-prime it) -- never reusing a stale cache entry across different
 * seeds.
 *
 * <p>If a below-seam query ever arrives for a {@code NetherFloorBiomeSource}
 * instance this class was never primed for (a real coding error eagerly
 * guarded against here, not an expected production path -- see class
 * Javadoc above for why real play is always primed in time),
 * {@link #nativeOrFallback} falls back to the caller's own sampler, logging
 * once, rather than throwing out of worldgen -- the same
 * degraded-but-not-broken behavior MINECRAFT-606 shipped as its baseline.
 */
public final class NetherFloorNetherClimate {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Map<NetherFloorBiomeSource, Climate.Sampler> NETHER_SAMPLER_BY_BIOME_SOURCE = new ConcurrentHashMap<>();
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
     * The real {@link NetherFloorBiomeSource} instance backing {@code level}'s
     * generator, or {@code null} if {@code level} is not using this preset at
     * all (should not happen when called after
     * {@link NetherFloorOverworldPreset#isNetherFloorOverworld} already
     * confirmed it, but kept defensive since {@link #prime} is also called
     * directly by tests without that guard).
     */
    private static NetherFloorBiomeSource biomeSourceOf(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator
                        && generator.getBiomeSource() instanceof NetherFloorBiomeSource biomeSource
                ? biomeSource
                : null;
    }

    /**
     * Builds (if not already built) and caches the real vanilla-Nether-native
     * {@link Climate.Sampler} for {@code level}'s own {@link NetherFloorBiomeSource}
     * instance -- see class Javadoc for why this is the correct, stable cache
     * key (unlike any {@code Climate.Sampler} object) and why it is idempotent
     * and safe to call more than once for the same level/instance (the real
     * production path via {@link #onLevelLoad} and a GameTest's own direct
     * call cannot double-build).
     */
    public static void prime(ServerLevel level) {
        NetherFloorBiomeSource biomeSource = biomeSourceOf(level);
        if (biomeSource == null) {
            return;
        }
        NETHER_SAMPLER_BY_BIOME_SOURCE.computeIfAbsent(biomeSource, ignored -> buildForSeed(level.registryAccess(), level.getSeed()));
    }

    /**
     * Builds a real vanilla-Nether-native {@link Climate.Sampler} for an
     * arbitrary seed, independent of any {@link ServerLevel}'s own seed --
     * the same construction {@link #prime} uses for a real level's own
     * seed, factored out so a GameTest can cross-check an offline
     * prediction made for a DIFFERENT seed than this environment's fixed
     * GameTestServer seed, without needing to stand up a whole second
     * dimension at that seed (confirmed elsewhere that this environment's
     * dynamic-dimension APIs cannot be given a custom seed at all -- see
     * {@code NetherFloorBiomeGameTests#seed123OfflineNetherBiomePredictionsCrossCheck}).
     */
    public static Climate.Sampler buildForSeed(HolderLookup.Provider registries, long seed) {
        NoiseGeneratorSettings netherSettings =
                registries.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.NETHER).value();
        HolderGetter<NormalNoise.NoiseParameters> noises = registries.lookupOrThrow(Registries.NOISE);
        RandomState netherRandomState = RandomState.create(netherSettings, noises, seed);
        return netherRandomState.sampler();
    }

    /**
     * {@code null} if {@code biomeSource} was never primed via {@link #prime}
     * (or the {@link #onLevelLoad} hook) -- the normal "not this preset" case,
     * since this cache is only ever populated for {@code nether_floor_overworld}
     * levels' own {@link NetherFloorBiomeSource} instance.
     */
    private static Climate.Sampler netherNativeSamplerFor(NetherFloorBiomeSource biomeSource) {
        return NETHER_SAMPLER_BY_BIOME_SOURCE.get(biomeSource);
    }

    /**
     * Pure dispatch decision, deliberately factored out and independent of
     * any real {@code Climate.Sampler}/{@code ServerLevel}/
     * {@code NetherFloorBiomeSource} instance so it is unit-testable with
     * plain stand-in objects and no Minecraft bootstrap at all (see
     * {@code NetherFloorNetherClimateDispatchTest}): below the seam, prefer
     * a real Nether-native sampler when one is available; otherwise
     * (at/above the seam, or below it but genuinely unprimed) use the
     * caller's own sampler.
     */
    static <T> T choose(boolean belowSeam, T callerSampler, T netherNativeSamplerOrNull) {
        return belowSeam && netherNativeSamplerOrNull != null ? netherNativeSamplerOrNull : callerSampler;
    }

    /**
     * What {@link NetherFloorBiomeSource#getNoiseBiome} actually calls: the
     * real Nether-native sampler for {@code biomeSource}'s own registry-singleton
     * instance when {@code belowSeam} and primed, otherwise {@code callerSampler}
     * itself (unchanged at/above the seam, and a logged, non-fatal fallback if a
     * below-seam query somehow arrives unprimed). {@code biomeSource} is always
     * {@code this} from {@code getNoiseBiome}'s own call site -- see class
     * Javadoc for why that, not {@code callerSampler}, is the correct cache key.
     */
    public static Climate.Sampler nativeOrFallback(NetherFloorBiomeSource biomeSource, boolean belowSeam, Climate.Sampler callerSampler) {
        Climate.Sampler netherNative = belowSeam ? netherNativeSamplerFor(biomeSource) : null;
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
