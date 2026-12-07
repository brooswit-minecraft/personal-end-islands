package com.brooswit.personalendislands;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * MINECRAFT-612: John found "big holes out of the bottom to the void" in
 * the opt-in {@code nether_floor_overworld} preset ({@link NetherFloorOverworldPreset}).
 * {@code nether_floor_overworld.json}'s {@code surface_rule} already has an
 * unconditional vanilla-Nether-style bedrock-floor rule (a
 * {@code vertical_gradient} with {@code true_at_and_below: above_bottom 0}
 * -- the lowest buildable Y layer is always bedrock whenever a surface
 * rule actually runs there). The holes come from columns where it never
 * runs at all: surface rules only ever replace material on blocks the
 * noise density function already decided to make solid, so wherever a
 * cave, lava pocket, or aquifer carves all the way down to the world floor
 * -- entirely plausible with this preset's Nether-style {@code base_3d_noise}
 * terrain below the seam -- that bottom layer is left as whatever the
 * carver/fluid left it (air or lava), never bedrock. This handler is the
 * guaranteed, unconditional seal surface rules can't provide: it forces
 * every column's lowest buildable Y block to bedrock after the chunk has
 * fully generated (noise, surface rules, carvers and decoration all
 * already run), independent of what carving, aquifers or lava left there.
 *
 * <p><b>Why a full per-chunk sweep needs no special chunk-seam handling:</b>
 * every column in every chunk is sealed independently as that chunk
 * generates; no world column is ever shared between two chunks, so
 * sealing each chunk's own 16x16 columns in full already seals every seam
 * between adjacent chunks with no extra cross-chunk logic.
 *
 * <p><b>Durable and retryable, without ever retrofitting a pre-feature
 * chunk (review follow-up on this ticket):</b> an earlier head queued the
 * seal purely in an in-memory, one-per-tick-drained queue, keyed off
 * {@link ChunkEvent.Load#isNewChunk()}. Since vanilla only reports a chunk
 * as new the one time it is first generated, a chunk that unloaded (or a
 * server that stopped) before its turn in that drain came up would never
 * be reconsidered -- permanently leaving its floor open, which review
 * correctly flagged as unacceptable for this required safety guarantee
 * (unlike the former MINECRAFT-606 ruin handler's accepted "rare,
 * non-essential structure" trade-off of the same shape, before it was
 * removed by MINECRAFT-613).
 *
 * <p>The fix uses {@link ModAttachments#NETHER_FLOOR_BEDROCK_SEAL_PENDING},
 * a durable per-chunk flag serialized with the chunk itself, but with the
 * OPPOSITE default polarity {@link NetherFloorGlowstoneHandler}'s own
 * durable attachment uses: {@code false} ("nothing to do") by default, so
 * a chunk generated before this feature existed -- which never has this
 * attachment explicitly set to anything -- is never touched, no matter how
 * many times it is reloaded. Only an actual {@code isNewChunk()}
 * generation event ever sets it {@code true} ("seal pending") in the
 * first place; {@link #onChunkLoad} re-queues any chunk whose durable flag
 * is already {@code true} on every subsequent load too (new or not), so a
 * seal that was queued but lost before its tick turn (chunk unload, server
 * stop) is retried the next time that same chunk loads, rather than
 * silently dropped. The flag flips back to {@code false} only once the
 * seal has actually been applied.
 *
 * <p>Decoration is still deferred from {@link ChunkEvent.Load} to a later
 * {@link LevelTickEvent.Post}, same chunk-loading-deadlock reasoning as
 * {@link NetherFloorGlowstoneHandler} (and the former MINECRAFT-606 ruin
 * handler, before it was removed by MINECRAFT-613).
 */
public final class NetherFloorBedrockFloorHandler {

    private static final Map<ServerLevel, Queue<ChunkPos>> PENDING = new ConcurrentHashMap<>();
    private static final Map<ServerLevel, Set<ChunkPos>> QUEUED = new ConcurrentHashMap<>();

    private NetherFloorBedrockFloorHandler() {
    }

    /**
     * Pure state-transition core of {@link #onChunkLoad}, with no
     * {@code ChunkAccess}/registry/engine dependency at all -- lets the
     * durable seal-pending state machine be unit tested with injected
     * booleans (no server/GameTestServer boot). See
     * {@code NetherFloorBedrockSealStateTest} for the full new/pending/
     * already-sealed/no-retrofit matrix.
     *
     * @param isNewChunk      {@code ChunkEvent.Load#isNewChunk()} -- true only the one time this chunk is first generated.
     * @param currentlyPending the chunk's current {@link ModAttachments#NETHER_FLOOR_BEDROCK_SEAL_PENDING} value.
     * @return the durable flag's new value, and whether this load should (re-)queue a seal attempt (always identical: queue iff the flag ends up true).
     */
    public static boolean shouldMarkPendingAndQueue(boolean isNewChunk, boolean currentlyPending) {
        // isNewChunk: freshly generated, always needs sealing regardless of
        // the (irrelevant, default-false) existing flag value.
        // !isNewChunk && currentlyPending: a prior attempt was queued but
        // never completed (unload/restart before its tick turn) -- retry.
        // !isNewChunk && !currentlyPending: a pre-feature chunk, or one
        // already successfully sealed -- never touched (no retrofit).
        return isNewChunk || currentlyPending;
    }

    /**
     * Pure enumeration of the 256 world-column floor positions a single
     * chunk's {@link #sealFloor} sweeps, with no level/registry dependency
     * -- lets "every one of the 256 cells, regardless of chunk position"
     * be unit tested without booting Minecraft. Chunks never share a
     * world column, so sealing every chunk's own 256 columns in full
     * already seals every seam between neighbors with no extra logic --
     * see {@code NetherFloorBedrockSealStateTest} for a direct check of
     * that disjointness between two adjacent chunks.
     */
    public static List<BlockPos> floorColumns(ChunkPos chunkPos, int floorY) {
        List<BlockPos> columns = new ArrayList<>(256);
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                columns.add(new BlockPos(chunkPos.getMinBlockX() + dx, floorY, chunkPos.getMinBlockZ() + dz));
            }
        }
        return columns;
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        boolean currentlyPending = chunk.getData(ModAttachments.NETHER_FLOOR_BEDROCK_SEAL_PENDING);
        boolean shouldQueue = shouldMarkPendingAndQueue(event.isNewChunk(), currentlyPending);
        if (!shouldQueue) {
            return;
        }
        if (event.isNewChunk()) {
            // The only moment a chunk is ever marked pending: never on an
            // ordinary later load of an already-existing (pre-feature or
            // already-sealed) chunk.
            chunk.setData(ModAttachments.NETHER_FLOOR_BEDROCK_SEAL_PENDING, Boolean.TRUE);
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
        // The chunk may have unloaded again since it was queued: its durable
        // flag is still true, so the next real load re-queues it rather than
        // losing the seal silently.
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk != null && chunk.getData(ModAttachments.NETHER_FLOOR_BEDROCK_SEAL_PENDING)) {
            sealFloor(level, chunk);
        }
    }

    private static void sealFloor(ServerLevel level, LevelChunk chunk) {
        int floorY = level.getMinBuildHeight();
        for (BlockPos floor : floorColumns(chunk.getPos(), floorY)) {
            if (!level.getBlockState(floor).is(Blocks.BEDROCK)) {
                level.setBlock(floor, Blocks.BEDROCK.defaultBlockState(), 3);
            }
        }
        chunk.setData(ModAttachments.NETHER_FLOOR_BEDROCK_SEAL_PENDING, Boolean.FALSE);
        chunk.setUnsaved(true);
    }
}
