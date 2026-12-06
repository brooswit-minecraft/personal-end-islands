package com.brooswit.personalendislands;

import net.minecraft.core.QuartPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-608, John's comment 57456/57458: a "no-boot" check of the
 * seam contour's branch arithmetic -- plain JUnit, no {@code @GameTest},
 * no server or GameTestServer, no registry/modlauncher bootstrap at all,
 * no Minecraft runtime whatsoever. Exercises
 * {@link NetherFloorOverworldPreset#seamHeightFromContinentalness} and
 * {@link NetherFloorOverworldPreset#isBelowSeamGivenContinentalness} with
 * directly injected continentalness values instead of searching a real
 * seed for a column that happens to land on the discriminating side.
 *
 * <p>Both methods under test live on {@code NetherFloorOverworldPreset},
 * deliberately NOT on {@code NetherFloorBiomeSource}: that class's static
 * {@code CODEC} field transitively triggers {@code BuiltInRegistries}/
 * {@code FeatureFlags} static init the instant the class is loaded.
 * Confirmed locally, in order: referencing it fails with "Not
 * bootstrapped" from vanilla's own {@code Bootstrap.checkBootstrapCalled};
 * calling vanilla's own (otherwise legitimately no-full-game-boot)
 * {@code Bootstrap.bootStrap()} first then fails on a
 * {@code LoadingModList.get()} NPE, because NeoForge's own feature-flag
 * loader expects to run inside its modlauncher boot sequence, which a bare
 * JUnit process never enters. {@code QuartPos} and
 * {@code NetherFloorOverworldPreset} (only cheap, non-registry-touching
 * {@code ResourceKey} constants) have no such static initializer, so this
 * class alone is safely loadable with zero bootstrap.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine, confirmed
 * above to be out of reach for a bare JUnit process in this project):
 * whether the real, registered {@code minecraft:overworld/continents}
 * density function actually produces a particular value at a particular
 * world position, and whether world x=15 and x=16 (the chunk-boundary
 * columns) really do get sampled at their respective quart-cell anchors
 * (block x=12 and x=16) during real chunk generation the way
 * {@code NetherFloorBiomeSource#isBelowSeam} intends. This test only
 * confirms the quart-rounding utility behaves as assumed and that the
 * formula correctly discriminates the new contour from the old flat-Y=0
 * rule once a continentalness value is already known.
 */
class NetherFloorSeamArithmeticTest {

    @Test
    void seamHeightFromContinentalnessScalesAndClamps() {
        assertEquals(0.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(0.0));
        assertEquals(6.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(1.0));
        assertEquals(-6.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(-1.0));
        assertEquals(1.5, NetherFloorOverworldPreset.seamHeightFromContinentalness(0.25));
        assertEquals(-4.5, NetherFloorOverworldPreset.seamHeightFromContinentalness(-0.75));

        // Out-of-range continentalness samples must still clamp to the
        // documented +/-SEAM_AMPLITUDE_BLOCKS bound, never scale past it.
        assertEquals(6.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(2.0));
        assertEquals(-6.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(-2.0));
    }

    @Test
    void isBelowSeamGivenContinentalnessDiscriminatesRaisedContourFromFlatRule() {
        // continentalness=+0.25 -> seam=+1.5. At world y=0 (quart anchor 0),
        // the NEW contour rule says Nether (0 < 1.5); the OLD flat-Y=0 rule
        // would have said Overworld (y=0 is never < 0). This is exactly the
        // injected-value version of the discriminating check
        // materialTracksLocalSeamOnPositiveAndNegativeContours already runs
        // against a real, searched-for column.
        int quartYAtWorldZero = QuartPos.fromBlock(0);
        assertTrue(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(0.25, quartYAtWorldZero));
    }

    @Test
    void isBelowSeamGivenContinentalnessDiscriminatesLoweredContourFromFlatRule() {
        // continentalness=-0.75 -> seam=-4.5. At world y=-4 (quart anchor
        // -4), the NEW contour rule says Overworld (-4 < -4.5 is false); the
        // OLD flat-Y=0 rule would have said Nether (y=-4 is always < 0).
        int quartYAtWorldMinusFour = QuartPos.fromBlock(-4);
        assertFalse(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(-0.75, quartYAtWorldMinusFour));
    }

    @Test
    void chunkBoundaryWorldXMapsToExpectedQuartAnchors() {
        // The x=15/x=16 chunk-boundary columns NetherFloorBiomeSource#isBelowSeam
        // actually samples continentalness at are each column's own
        // quart-cell anchor, not the raw world X -- world x=15 (quart cell
        // 3) anchors to block x=12; world x=16 (quart cell 4, exactly on a
        // quart boundary already) anchors to itself, block x=16. Confirms
        // the rounding utility behaves as every seam/biome check in this
        // mod assumes -- see class Javadoc for what this does NOT confirm.
        assertEquals(12, QuartPos.toBlock(QuartPos.fromBlock(15)));
        assertEquals(16, QuartPos.toBlock(QuartPos.fromBlock(16)));
    }
}
