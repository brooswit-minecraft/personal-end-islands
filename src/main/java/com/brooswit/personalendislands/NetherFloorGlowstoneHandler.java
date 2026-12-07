package com.brooswit.personalendislands;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Natural glowstone clusters below this column's local seam
 * ({@link NetherFloorOverworldPreset#seamHeight}, MINECRAFT-608) in the
 * opt-in {@code nether_floor_overworld} preset ({@link NetherFloorOverworldPreset}),
 * placed by directly invoking vanilla's own {@link Feature#GLOWSTONE_BLOB}
 * (the real feature {@code minecraft:nether_wastes} decorates with) instead
 * of reimplementing cluster growth. A datapack biome-feature addition was
 * not an option: this preset's Overworld dimension reuses vanilla
 * Overworld biome IDs, so adding the feature to any of those biomes would
 * leak glowstone into every normal Overworld world sharing them.
 *
 * <p>Decoration is deferred from {@link ChunkEvent.Load} to a later
 * {@link LevelTickEvent.Post} for that level: NeoForge's own Javadoc on
 * {@code ChunkEvent.Load} warns the backing chunk may not yet be promoted
 * to {@code ChunkStatus.FULL} when that event fires, and placing blocks
 * immediately risks a chunk-loading deadlock.
 *
 * <p>Review follow-up (comment 57332): an earlier head tracked pending
 * decoration purely in a volatile, in-memory queue keyed off
 * {@code ChunkEvent.Load#isNewChunk()}. Since vanilla only ever reports a
 * chunk as new the one time it's first generated, a chunk that unloaded
 * (or a server that stopped) before its turn in the one-per-tick drain
 * came up would never be reconsidered -- permanently skipping required
 * decoration, and the GameTest coverage at the time force-drained the
 * queue synchronously, so it never exercised that gap. Whether a chunk
 * still needs decorating is now read from {@link ModAttachments#NETHER_FLOOR_GLOWSTONE_DECORATED},
 * a durable per-chunk attachment serialized with the chunk itself (see its
 * Javadoc) rather than from the one-shot "is this new" event flag:
 * {@code onChunkLoad} re-checks it on every load, new or not, so a chunk
 * that was queued but never actually decorated before shutdown is simply
 * re-queued the next time it loads, retried until it actually succeeds.
 * The in-memory per-level queue below still exists -- it is still needed
 * to defer the actual block placement safely past the chunk-load-deadlock
 * window -- but losing its contents (a restart, say) no longer loses any
 * decoration permanently, only delays it to the chunk's next load.
 *
 * <p>Pending chunks (and the durable-flag re-check above) are tracked
 * per-{@link ServerLevel}, not as a single shared structure of bare
 * positions: the GameTest fixtures for this slice run a throwaway dynamic
 * dimension on our registered settings alongside the real game's own
 * Overworld in the same server, and two different levels can easily share
 * the same chunk coordinates.
 */
public final class NetherFloorGlowstoneHandler {

    /** Keeps generated positions off the world's bottom few layers, same margin vanilla's own placement windows use. */
    private static final int MIN_Y_MARGIN = 4;
    private static final int MAX_ATTEMPTS_PER_CHUNK = 10;

    /**
     * MINECRAFT-612 review follow-up (John, comment 57522): glowstone
     * above a column's own local seam can come from TWO distinct routes,
     * not just this handler's own placement. (1) This handler's own
     * {@link Feature#GLOWSTONE_BLOB} call: vanilla's {@code GlowstoneFeature}
     * grows a cluster at offsets {@code dx,dz = nextInt(8) - nextInt(8)}
     * (range [-7, 7]) and {@code dy = -nextInt(12)} (range [-11, 0] --
     * never upward), so a block up to 7 blocks away from an origin that
     * was safely below ITS OWN column's seam can still land at/above a
     * DIFFERENT, nearby column's seam if the seam's local slope is steep
     * enough -- plausible now that MINECRAFT-612's much wider default
     * (-64, 0) range lets the seam swing far more per block than the old
     * fixed +/-6 amplitude did. (2) Real vanilla Nether biomes
     * ({@code minecraft:nether_wastes} included) decorate themselves with
     * their OWN registered glowstone feature during ordinary chunk
     * generation, entirely independent of this handler, and that
     * placement has no notion of our seam at all. Both routes place the
     * exact same block ({@code minecraft:glowstone}) via the exact same
     * underlying vanilla feature, so they can't be told apart after the
     * fact by anything about the block itself -- only by where it ended
     * up relative to its own column's seam. Confirmed on hosted CI (run
     * 47734726907): glowstone at {@code (93,-34,46)}, at/above that exact
     * column's seam of {@code -34.033}, with no way to attribute it to
     * one route over the other from the CI evidence alone.
     *
     * <p>{@link #cleanupGlowstoneAboveSeamInChunk} is the fix that covers
     * both routes at once, rather than only cleaning up this handler's own
     * placement region: once per chunk, after this handler's own attempts
     * finish (by which point vanilla's own FEATURES decoration -- the
     * other route -- has already run too, since the chunk is already
     * {@code ChunkStatus.FULL}), scan every column in the chunk and strip
     * any glowstone sitting at/above ITS OWN column's local seam,
     * regardless of which route placed it.
     */
    private static final int ABOVE_SEAM_CLEANUP_MARGIN = 16;

    private static final Map<ServerLevel, Queue<ChunkPos>> PENDING = new ConcurrentHashMap<>();
    /** Guards against queuing the same not-yet-decorated chunk twice while it is already pending in {@link #PENDING}. */
    private static final Map<ServerLevel, Set<ChunkPos>> QUEUED = new ConcurrentHashMap<>();

    private NetherFloorGlowstoneHandler() {
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            return;
        }
        if (event.getChunk().getData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED)) {
            return;
        }
        ChunkPos pos = event.getChunk().getPos();
        Set<ChunkPos> queued = QUEUED.computeIfAbsent(level, l -> ConcurrentHashMap.newKeySet());
        if (queued.add(pos)) {
            PENDING.computeIfAbsent(level, l -> new ConcurrentLinkedQueue<>()).add(pos);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            return;
        }
        Queue<ChunkPos> queue = PENDING.get(level);
        ChunkPos pos = queue == null ? null : queue.poll();
        if (pos == null) {
            return;
        }
        Set<ChunkPos> queued = QUEUED.get(level);
        if (queued != null) {
            queued.remove(pos);
        }
        // The chunk may have unloaded again since it was queued: its durable attachment is still
        // false, so the next real load re-queues it rather than losing the decoration silently.
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk != null && !chunk.getData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED)) {
            decorate(level, chunk);
        }
    }

    /**
     * MINECRAFT-608: the exclusive Y ceiling a glowstone attempt at this
     * column may land below -- this column's own local seam, not a fixed
     * Y=0 (see {@link NetherFloorOverworldPreset#seamHeight}). Returned as
     * the number of candidate Y values in {@code [minY, seamY)}, i.e. 0 or
     * negative means no eligible Y at all at this column.
     *
     * <p>Public and separated from the per-chunk random attempt loop
     * specifically so a GameTest can assert this exact computation tracks
     * a raised/lowered local seam deterministically, without depending on
     * {@code decorate}'s own per-attempt random draws actually landing in
     * the (sometimes very narrow) eligible band -- see
     * {@code NetherFloorSpawnsGameTests#glowstoneCeilingRangeTracksLocalSeamDeterministically}.
     */
    public static int belowSeamRange(ServerLevel level, int x, int z, int minY) {
        int seamY = (int) Math.floor(NetherFloorOverworldPreset.seamHeight(level, x, z));
        return seamY - minY;
    }

    private static void decorate(ServerLevel level, LevelChunk chunk) {
        ChunkPos chunkPos = chunk.getPos();
        RandomSource random = RandomSource.create();
        int minY = level.getMinBuildHeight() + MIN_Y_MARGIN;
        int attempts = random.nextInt(MAX_ATTEMPTS_PER_CHUNK);
        for (int i = 0; i < attempts; i++) {
            int x = chunkPos.getMinBlockX() + random.nextInt(16);
            int z = chunkPos.getMinBlockZ() + random.nextInt(16);
            int belowSeamRange = belowSeamRange(level, x, z, minY);
            if (belowSeamRange <= 0) {
                continue;
            }
            int y = minY + random.nextInt(belowSeamRange);
            BlockPos origin = new BlockPos(x, y, z);
            Feature.GLOWSTONE_BLOB.place(FeatureConfiguration.NONE, level, level.getChunkSource().getGenerator(), random, origin);
        }
        cleanupGlowstoneAboveSeamInChunk(level, chunkPos);
        chunk.setData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED, Boolean.TRUE);
        chunk.setUnsaved(true);
    }

    /**
     * Strips any glowstone sitting at/above its own column's local seam,
     * anywhere in this chunk -- covers both placement routes (this
     * handler's own blob calls, and real vanilla Nether biomes' own
     * native glowstone decoration) at once; see {@link #ABOVE_SEAM_CLEANUP_MARGIN}'s
     * Javadoc. Only scans the Y range actually at risk per column (from
     * that column's own seam up to {@link #ABOVE_SEAM_CLEANUP_MARGIN}
     * blocks above it -- comfortably wider than either route's own known
     * vertical reach), not the whole world height.
     */
    private static void cleanupGlowstoneAboveSeamInChunk(ServerLevel level, ChunkPos chunkPos) {
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = chunkPos.getMinBlockX() + dx;
                int z = chunkPos.getMinBlockZ() + dz;
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                int startY = (int) Math.ceil(seam);
                int endY = startY + ABOVE_SEAM_CLEANUP_MARGIN;
                for (int y = startY; y <= endY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (level.getBlockState(pos).is(Blocks.GLOWSTONE)) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }
}
