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
     * Vanilla's own {@code GlowstoneFeature} cluster-growth reach from its
     * origin: {@code dx,dz = nextInt(8) - nextInt(8)} (range [-7, 7]),
     * {@code dy = -nextInt(12)} (range [-11, 0]). Defines the exact
     * bounding box {@link #cleanupGlowstoneAboveSeamNearOrigin} scopes
     * its cleanup to.
     */
    private static final int BLOB_HORIZONTAL_REACH = 7;
    private static final int BLOB_VERTICAL_REACH = 11;

    private static final Map<ServerLevel, Queue<ChunkPos>> PENDING = new ConcurrentHashMap<>();
    /** Guards against queuing the same not-yet-decorated chunk twice while it is already pending in {@link #PENDING}. */
    private static final Map<ServerLevel, Set<ChunkPos>> QUEUED = new ConcurrentHashMap<>();
    /**
     * MINECRAFT-612 review follow-up (John, comment 57526): chunks queued
     * here only because {@link ModAttachments#NETHER_FLOOR_GLOWSTONE_DECORATED}
     * happens to be false -- a pre-existing, already-explored/possibly
     * player-edited chunk saved before this attachment existed included
     * -- must never have the whole-chunk above-seam cleanup run against
     * them: that sweep can delete a player's own glowstone. Only a chunk
     * actually observed as {@code isNewChunk()} at queue time (this run,
     * never yet seen by a player) is safe for that broader sweep. Tracked
     * separately from {@link #QUEUED}/{@link #PENDING} because those exist
     * for the (safe, purely additive, already-accepted-as-retrofit-safe)
     * glowstone placement attempts themselves, which still run either way.
     */
    private static final Map<ServerLevel, Set<ChunkPos>> FRESH = new ConcurrentHashMap<>();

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
        if (event.isNewChunk()) {
            FRESH.computeIfAbsent(level, l -> ConcurrentHashMap.newKeySet()).add(pos);
        }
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
            Set<ChunkPos> fresh = FRESH.get(level);
            boolean isFresh = fresh != null && fresh.remove(pos);
            decorate(level, chunk, isFresh);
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

    /**
     * MINECRAFT-612 review follow-up (John, comments 57522/57525/57526):
     * glowstone above a column's own local seam can come from TWO
     * distinct routes. (1) This handler's own {@link Feature#GLOWSTONE_BLOB}
     * call: vanilla's {@code GlowstoneFeature} grows a cluster at offsets
     * {@code dx,dz = nextInt(8) - nextInt(8)} (range [-7, 7]) and
     * {@code dy = -nextInt(12)} (range [-11, 0] -- never upward), so a
     * block up to 7 blocks away from an origin that was safely below ITS
     * OWN column's seam can still land at/above a DIFFERENT, nearby
     * (possibly cross-chunk) column's seam. (2) Real vanilla Nether biomes
     * decorate themselves with their OWN registered {@code glowstone_extra}
     * placed feature during ordinary chunk generation, entirely
     * independent of this handler; confirmed from the real registered
     * vanilla data that feature's own {@code height_range} placement
     * modifier spans nearly this dimension's entire height before its own
     * zoomed/blended biome filter narrows it down, so there is no fixed
     * margin above the seam that bounds where it can land.
     *
     * <p>A single whole-chunk, margin-free sweep (an earlier head) covered
     * both routes but created a worse problem (John, comment 57526): run
     * from {@code onChunkLoad}/{@code onLevelTick} for ANY chunk lacking
     * the decorated flag -- including a chunk saved before that flag
     * existed, already explored and possibly edited by a player -- it
     * could delete a player's own glowstone, and a sweep that only runs
     * once per chunk can miss a neighboring chunk's blob growing into an
     * already-swept chunk afterward.
     *
     * <p>Each route is now handled with its own narrowly-scoped fix
     * instead: route (1) is cleaned up immediately, scoped to exactly the
     * bounding box THIS attempt's own call could have touched ({@link
     * #cleanupGlowstoneAboveSeamNearOrigin}) -- the moment-of-placement
     * check doubles as the cross-chunk-destination check, since the box
     * is centered on the origin, not clipped to one chunk, and runs again
     * for every later attempt (including a neighboring chunk's own, whose
     * box can overlap this chunk's columns) rather than relying on a
     * single pass over one chunk. Route (2) only ever runs as a whole-
     * chunk-to-ceiling sweep ({@link #cleanupVanillaGlowstoneAboveSeamInChunk})
     * when {@code isFresh} -- this chunk was observed as an actual
     * {@code ChunkEvent.Load#isNewChunk()} this run, never yet possibly
     * explored or edited by a player -- so it can never touch a
     * retrofit-queued pre-existing chunk's content, player-placed or not.
     */
    private static void decorate(ServerLevel level, LevelChunk chunk, boolean isFresh) {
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
            cleanupGlowstoneAboveSeamNearOrigin(level, origin);
        }
        if (isFresh) {
            cleanupVanillaGlowstoneAboveSeamInChunk(level, chunkPos);
        }
        chunk.setData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED, Boolean.TRUE);
        chunk.setUnsaved(true);
    }

    /**
     * Route (1) fix: strips any glowstone this handler's OWN just-completed
     * {@link Feature#GLOWSTONE_BLOB} call grew at/above its own column's
     * seam, scoped to exactly the bounding box that call could have
     * touched (its documented [-7, 7] horizontal / [-11, 0] vertical
     * reach from {@code origin}) -- never any block outside that freshly-
     * written region, so this can never remove pre-existing or player-
     * placed content. Runs immediately after every attempt, including one
     * whose box crosses into a neighboring chunk, so a cross-chunk
     * destination is covered at the moment of placement rather than
     * relying on a later, single per-chunk pass.
     */
    private static void cleanupGlowstoneAboveSeamNearOrigin(ServerLevel level, BlockPos origin) {
        int minX = origin.getX() - BLOB_HORIZONTAL_REACH;
        int maxX = origin.getX() + BLOB_HORIZONTAL_REACH;
        int minZ = origin.getZ() - BLOB_HORIZONTAL_REACH;
        int maxZ = origin.getZ() + BLOB_HORIZONTAL_REACH;
        int maxY = origin.getY();
        int minY = origin.getY() - BLOB_VERTICAL_REACH;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                int startY = Math.max(minY, (int) Math.ceil(seam));
                for (int y = startY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (level.getBlockState(pos).is(Blocks.GLOWSTONE)) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    /**
     * Route (2) fix: strips any glowstone real vanilla Nether biomes'
     * OWN native decoration placed at/above a column's seam, scanning
     * every column in this chunk from its own seam up to the real
     * dimension ceiling -- no fixed margin, since that route's placement
     * modifier has none to assume (see this method's caller's Javadoc).
     * Only ever called for a chunk confirmed {@code isFresh} -- never for
     * one merely missing the decorated flag -- so this can never delete
     * a player's own glowstone from an already-explored/edited chunk.
     */
    private static void cleanupVanillaGlowstoneAboveSeamInChunk(ServerLevel level, ChunkPos chunkPos) {
        int maxY = level.getMaxBuildHeight() - 1;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = chunkPos.getMinBlockX() + dx;
                int z = chunkPos.getMinBlockZ() + dz;
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                int startY = (int) Math.ceil(seam);
                for (int y = startY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (level.getBlockState(pos).is(Blocks.GLOWSTONE)) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }
}
