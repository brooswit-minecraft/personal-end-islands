package com.brooswit.personalendislands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-612 review follow-up (John 57536; Wroosbit/opus 57545/57546):
 * a "no-boot" check of {@link NetherFloorGlowstoneHandler#shouldRejectWrite} --
 * the pure decision both the route (1) {@code ServerLevel}-based guard
 * and the route (2) {@code WorldGenRegion}-based guard (via
 * {@link NetherFloorNoiseChunkGenerator#applyBiomeDecoration}) funnel
 * every {@code setBlock} call through. Plain JUnit, no {@code @GameTest},
 * no server, no {@code BlockPos}/{@code BlockState}/registry dependency
 * at all -- {@code NetherFloorGlowstoneHandler} has no static field that
 * touches the engine (only plain constants and {@code ConcurrentHashMap}
 * fields), so this class alone is safely loadable with zero bootstrap,
 * same reasoning {@code NetherFloorSeamArithmeticTest}'s class Javadoc
 * gives for {@code NetherFloorOverworldPreset}.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether
 * {@link NetherFloorGlowstoneHandler#seamGuardedLevel}'s {@code Proxy}
 * actually dispatches a real {@code setBlock} call to this decision
 * correctly for both a real {@code ServerLevel} and a real
 * {@code WorldGenRegion}, and whether {@code NetherFloorNoiseChunkGenerator}
 * is actually wired up as this preset's registered generator type. This
 * only confirms the decision itself -- once a glowstone flag, a
 * destination Y and a destination seam are already known -- behaves as
 * both routes need.
 */
class NetherFloorGlowstoneGuardTest {

    @Test
    void rejectsGlowstoneAtOrAboveItsDestinationSeam() {
        assertTrue(NetherFloorGlowstoneHandler.shouldRejectWrite(true, 10, 10.0), "at the seam exactly");
        assertTrue(NetherFloorGlowstoneHandler.shouldRejectWrite(true, 11, 10.0), "above the seam");
        assertTrue(NetherFloorGlowstoneHandler.shouldRejectWrite(true, 300, -32.0), "far above a deeply negative seam");
    }

    @Test
    void allowsGlowstoneStrictlyBelowItsDestinationSeam() {
        assertFalse(NetherFloorGlowstoneHandler.shouldRejectWrite(true, 9, 10.0));
        assertFalse(NetherFloorGlowstoneHandler.shouldRejectWrite(true, -40, -32.0));
    }

    @Test
    void neverRejectsANonGlowstoneWriteRegardlessOfPosition() {
        // Unrelated features/blocks (and, on the route-2 call site, any
        // other vanilla decoration) must never be touched by this guard --
        // only the exact block state glowstone is ever in scope.
        assertFalse(NetherFloorGlowstoneHandler.shouldRejectWrite(false, 100, -32.0), "far above seam, but not glowstone");
        assertFalse(NetherFloorGlowstoneHandler.shouldRejectWrite(false, 10, 10.0), "exactly at seam, but not glowstone");
        assertFalse(NetherFloorGlowstoneHandler.shouldRejectWrite(false, Integer.MAX_VALUE, Double.NEGATIVE_INFINITY), "extreme values, but not glowstone");
    }

    @Test
    void crossChunkDestinationUsesItsOwnSeamNotTheOriginColumnsSeam() {
        // A blob origin safely below ITS OWN column's seam can still grow
        // a block into a different, possibly cross-chunk column whose own
        // seam sits elsewhere -- the real leak this ticket exists to fix
        // (John 57522). The guard must judge each write against its OWN
        // destination column's seam, not whatever seam happened to gate
        // the origin: the same Y that is safely below the origin's seam
        // can still be at/above a different destination column's own,
        // lower seam, and must be rejected there.
        double originColumnSeam = -10.0;
        int grownBlockY = -20; // safely below the origin's own seam (-20 < -10)
        assertFalse(NetherFloorGlowstoneHandler.shouldRejectWrite(true, grownBlockY, originColumnSeam),
                "sanity: this Y is fine against the origin's own seam");

        double crossChunkDestinationSeam = -30.0; // a different, lower-seam column up to 7 blocks away
        assertTrue(NetherFloorGlowstoneHandler.shouldRejectWrite(true, grownBlockY, crossChunkDestinationSeam),
                "the exact same Y must be rejected against a lower destination seam");
    }
}
