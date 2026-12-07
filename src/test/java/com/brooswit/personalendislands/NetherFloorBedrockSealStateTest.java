package com.brooswit.personalendislands;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-612 review follow-up: a "no-boot" check of
 * {@link NetherFloorBedrockFloorHandler}'s durable seal-pending state
 * machine and its floor-column enumeration -- plain JUnit, no
 * {@code @GameTest}, no server, no {@code ChunkAccess}/{@code ServerLevel}/
 * registry dependency at all. {@link NetherFloorBedrockFloorHandler#shouldMarkPendingAndQueue}
 * and {@link NetherFloorBedrockFloorHandler#floorColumns} are the two pure
 * halves of that handler extracted specifically so this state machine --
 * new chunk -> pending, retry after an interrupted seal (unload/restart),
 * no retrofit onto a pre-feature or already-sealed chunk, and every one
 * of the 256 floor cells per chunk -- can be exercised with injected
 * values instead of booting a real dynamic dimension.
 *
 * <p>{@code BlockPos} and {@code ChunkPos} are plain coordinate math with
 * no static registry/bootstrap dependency (same reasoning
 * {@code NetherFloorSeamArithmeticTest}'s class Javadoc gives for
 * {@code QuartPos}), so this class alone is safely loadable with zero
 * engine bootstrap.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether
 * {@code ChunkEvent.Load}/{@code ModAttachments}/{@code ServerLevel} wire
 * these pure decisions up correctly in a real chunk-loading sequence, and
 * whether {@code sealFloor} actually places bedrock over real air/lava at
 * those 256 positions. This only confirms the decision logic and the
 * column enumeration themselves are correct once the relevant booleans/
 * positions are already known.
 */
class NetherFloorBedrockSealStateTest {

    @Test
    void freshlyGeneratedChunkAlwaysQueuesRegardlessOfExistingFlag() {
        // isNewChunk=true is the only moment a chunk is ever marked
        // pending -- the existing (always-default-false) flag value must
        // not matter.
        assertTrue(NetherFloorBedrockFloorHandler.shouldMarkPendingAndQueue(true, false));
        assertTrue(NetherFloorBedrockFloorHandler.shouldMarkPendingAndQueue(true, true));
    }

    @Test
    void chunkWithAnInterruptedPendingSealIsRetriedOnItsNextLoad() {
        // A prior attempt was queued (isNewChunk fired once, flag set true)
        // but never completed -- unload or server stop before its one-
        // per-tick turn. The NEXT load of that same chunk is no longer
        // "new", but the durable flag is still true: this must still
        // queue a retry, exactly the fix for the review-found gap where
        // an in-memory-only queue would have silently dropped it.
        assertTrue(NetherFloorBedrockFloorHandler.shouldMarkPendingAndQueue(false, true));
    }

    @Test
    void preFeatureOrAlreadySealedChunkIsNeverTouched() {
        // isNewChunk=false and the durable flag is still at its default
        // false: either a chunk generated before this feature existed
        // (never explicitly set true), or one already successfully
        // sealed (flipped back to false). Both must never be queued --
        // this is the "no blanket existing-world rewrite" guarantee.
        assertFalse(NetherFloorBedrockFloorHandler.shouldMarkPendingAndQueue(false, false));
    }

    @Test
    void floorColumnsEnumeratesExactly256DistinctPositionsAtTheRequestedFloorY() {
        ChunkPos chunkPos = new ChunkPos(3, -5);
        int floorY = -64;
        List<BlockPos> columns = NetherFloorBedrockFloorHandler.floorColumns(chunkPos, floorY);

        assertEquals(256, columns.size());
        assertEquals(256, new HashSet<>(columns).size(), "all 256 positions must be distinct");
        for (BlockPos pos : columns) {
            assertEquals(floorY, pos.getY());
            assertTrue(pos.getX() >= chunkPos.getMinBlockX() && pos.getX() <= chunkPos.getMaxBlockX());
            assertTrue(pos.getZ() >= chunkPos.getMinBlockZ() && pos.getZ() <= chunkPos.getMaxBlockZ());
        }
    }

    @Test
    void floorColumnsOfAdjacentChunksNeverOverlap() {
        // No world column is ever shared between two chunks -- the basis
        // for the handler's "no special chunk-seam handling needed" claim.
        // A direct check against two chunks that actually share a border.
        ChunkPos chunkA = new ChunkPos(10, 10);
        ChunkPos chunkB = new ChunkPos(11, 10);

        Set<BlockPos> columnsA = new HashSet<>(NetherFloorBedrockFloorHandler.floorColumns(chunkA, -64));
        Set<BlockPos> columnsB = new HashSet<>(NetherFloorBedrockFloorHandler.floorColumns(chunkB, -64));

        Set<BlockPos> intersection = new HashSet<>(columnsA);
        intersection.retainAll(columnsB);
        assertTrue(intersection.isEmpty(), "adjacent chunks must never share a floor column");
    }
}
