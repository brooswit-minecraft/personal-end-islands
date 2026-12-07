package com.brooswit.personalendislands;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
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
        ChunkAccess chunk = event.getChunk();
        if (chunk.getData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED)) {
            return;
        }
        if (event.isNewChunk()) {
            // The only moment this is ever set true -- never on an ordinary
            // later load of an already-existing chunk. Durable (see
            // ModAttachments' Javadoc), so losing the in-memory queue below
            // to an unload/restart before decorate() runs never loses this
            // signal: the next load still sees it true and still runs the
            // route-(2) cleanup, rather than silently skipping it forever.
            chunk.setData(ModAttachments.NETHER_FLOOR_GLOWSTONE_NATIVE_CLEANUP_PENDING, Boolean.TRUE);
        }
        ChunkPos pos = chunk.getPos();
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

    /**
     * MINECRAFT-612 review follow-up (John, comments 57522/57525/57526/
     * 57536; Wroosbit 57534; opus self-review 57533): glowstone above a
     * column's own local seam can come from TWO distinct routes. (1)
     * This handler's own {@link Feature#GLOWSTONE_BLOB} call: vanilla's
     * {@code GlowstoneFeature} grows a cluster at offsets {@code dx,dz =
     * nextInt(8) - nextInt(8)} (range [-7, 7]) and {@code dy = -nextInt(12)}
     * (range [-11, 0] -- never upward), so a block up to 7 blocks away
     * from an origin that was safely below ITS OWN column's seam can
     * still land at/above a DIFFERENT, nearby (possibly cross-chunk)
     * column's seam. (2) Real vanilla Nether biomes decorate themselves
     * with their OWN registered {@code glowstone_extra} placed feature
     * during ordinary chunk generation, entirely independent of this
     * handler; confirmed from the real registered vanilla data that
     * feature's own {@code height_range} placement modifier spans nearly
     * this dimension's entire height before its own zoomed/blended biome
     * filter narrows it down, so there is no fixed margin above the seam
     * that bounds where it can land.
     *
     * <p>John's scope decision (comment 57536) rejected deleting glowstone
     * after the fact entirely -- a bounding-box or full-chunk scan can
     * still misattribute a write, and a persistent cleanup flag is extra
     * state to get wrong. Route (1) is now write-time PREVENTION instead
     * of write-then-clean: {@link #placeGlowstoneBelowSeam} passes
     * {@link Feature#GLOWSTONE_BLOB} a {@link #seamGuardedLevel}-wrapped
     * {@code WorldGenLevel} whose every {@code setBlock} call -- the
     * origin's own write AND each grown cell, vanilla's {@code GlowstoneFeature}
     * never calls anything else to place a block -- is checked against
     * that exact destination column's own seam before being allowed
     * through at all. A rejected write is never written in the first
     * place, so there is nothing to ever delete, no bounding box, no
     * flag, and a cross-chunk destination is covered automatically (the
     * wrapper has no notion of chunk boundaries at all, it only ever
     * checks the literal destination position against its own column).
     *
     * <p>Route (2) cannot be fixed the same way: real vanilla Nether
     * biomes' own {@code glowstone_extra} decoration runs entirely
     * inside vanilla's own chunk-generation pipeline, which builds and
     * passes its OWN {@code WorldGenRegion} to every registered feature
     * -- this handler has no call site there to substitute a guarded
     * level into, and NeoForge 21.1 fires no event around that pipeline
     * step to intercept or wrap it (confirmed: {@code WorldGenRegion#setBlock}
     * is plain vanilla logic with no mod hook). Short of a Mixin into
     * vanilla's own chunk generator -- a materially larger change than
     * this ticket's scope -- the best available fix for route (2) stays
     * the durable, isNewChunk-gated whole-chunk sweep below,
     * {@link #cleanupVanillaGlowstoneAboveSeamInChunk}; flagged on the
     * ticket as a scope question for route (2) specifically, not
     * re-litigated here.
     */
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
            placeGlowstoneBelowSeam(level, origin, random);
        }
        if (chunk.getData(ModAttachments.NETHER_FLOOR_GLOWSTONE_NATIVE_CLEANUP_PENDING)) {
            cleanupVanillaGlowstoneAboveSeamInChunk(level, chunkPos);
            chunk.setData(ModAttachments.NETHER_FLOOR_GLOWSTONE_NATIVE_CLEANUP_PENDING, Boolean.FALSE);
        }
        chunk.setData(ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED, Boolean.TRUE);
        chunk.setUnsaved(true);
    }

    /**
     * Route (1) fix: invokes {@link Feature#GLOWSTONE_BLOB} through
     * {@link #seamGuardedLevel}, so every block it writes -- the origin
     * and each grown cell -- is checked against its own destination
     * column's seam at the moment of the write, never after. Nothing
     * this call did not itself just decide to write is ever touched.
     */
    private static void placeGlowstoneBelowSeam(ServerLevel level, BlockPos origin, RandomSource random) {
        WorldGenLevel guarded = seamGuardedLevel(level);
        Feature.GLOWSTONE_BLOB.place(FeatureConfiguration.NONE, guarded, level.getChunkSource().getGenerator(), random, origin);
    }

    /**
     * A {@link WorldGenLevel} that delegates every call to {@code level}
     * unchanged except {@code setBlock}: a write whose target block state
     * is glowstone and whose destination position is at/above that exact
     * column's own {@link NetherFloorOverworldPreset#seamHeight} is
     * silently dropped (returns {@code false}, matching
     * {@code LevelWriter#setBlock}'s own "did not place" contract)
     * instead of being delegated. A {@link Proxy} over the interface --
     * not a hand-written delegate -- because {@code WorldGenLevel}'s own
     * supertype chain ({@code ServerLevelAccessor}, {@code LevelAccessor},
     * etc.) is dozens of methods; every one of them still reaches the
     * real {@code level}'s own concrete implementation via reflection,
     * only {@code setBlock} is ever actually intercepted.
     */
    private static WorldGenLevel seamGuardedLevel(ServerLevel level) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("setBlock")
                    && args != null && args.length >= 2
                    && args[0] instanceof BlockPos pos
                    && args[1] instanceof BlockState state
                    && state.is(Blocks.GLOWSTONE)) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, pos.getX(), pos.getZ());
                if (pos.getY() >= seam) {
                    return false;
                }
            }
            return method.invoke(level, args);
        };
        return (WorldGenLevel) Proxy.newProxyInstance(
                NetherFloorGlowstoneHandler.class.getClassLoader(), new Class<?>[] {WorldGenLevel.class}, handler);
    }

    /**
     * Route (2) fix: strips any glowstone real vanilla Nether biomes'
     * OWN native decoration placed at/above a column's seam, scanning
     * every column in this chunk from its own seam up to the real
     * dimension ceiling -- no fixed margin, since that route's placement
     * modifier has none to assume (see this method's caller's Javadoc).
     * Only ever called when {@link ModAttachments#NETHER_FLOOR_GLOWSTONE_NATIVE_CLEANUP_PENDING}
     * is true -- never for a chunk merely missing the decorated flag --
     * so this can never delete a player's own glowstone from an already-
     * explored/edited chunk.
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
