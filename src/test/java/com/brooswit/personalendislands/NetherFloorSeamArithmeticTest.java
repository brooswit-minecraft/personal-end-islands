package com.brooswit.personalendislands;

import net.minecraft.core.QuartPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-608, John's comment 57456/57458 (extended by MINECRAFT-612 for
 * configurable bounds): a "no-boot" check of the seam contour's branch
 * arithmetic -- plain JUnit, no {@code @GameTest}, no server or
 * GameTestServer, no registry/modlauncher bootstrap at all, no Minecraft
 * runtime whatsoever. Exercises
 * {@link NetherFloorOverworldPreset#seamHeightFromContinentalness(double, double, double)},
 * {@link NetherFloorOverworldPreset#isBelowSeamGivenContinentalness(double, int, double, double)}
 * and {@link NetherFloorOverworldPreset#isValidBoundary} with directly
 * injected continentalness values and bounds instead of searching a real
 * seed for a column that happens to land on the discriminating side, or
 * reading live config.
 *
 * <p>All three live on {@code NetherFloorOverworldPreset}, deliberately
 * NOT on {@code NetherFloorBiomeSource}: that class's static {@code CODEC}
 * field transitively triggers {@code BuiltInRegistries}/{@code FeatureFlags}
 * static init the instant the class is loaded. Confirmed locally, in
 * order: referencing it fails with "Not bootstrapped" from vanilla's own
 * {@code Bootstrap.checkBootstrapCalled}; calling vanilla's own (otherwise
 * legitimately no-full-game-boot) {@code Bootstrap.bootStrap()} first then
 * fails on a {@code LoadingModList.get()} NPE, because NeoForge's own
 * feature-flag loader expects to run inside its modlauncher boot sequence,
 * which a bare JUnit process never enters. {@code QuartPos} and
 * {@code NetherFloorOverworldPreset} (only cheap, non-registry-touching
 * {@code ResourceKey} constants, plus the plain {@code Bounds} record)
 * have no such static initializer, so this class alone is safely loadable
 * with zero bootstrap. {@code NetherFloorBoundaryConfig} is deliberately
 * NOT referenced here either -- its {@code ModConfigSpec} does not need
 * Minecraft's registries, but this suite tests the pure arithmetic
 * independent of whether that stays true (see
 * {@code NetherFloorOverworldPreset} class Javadoc).
 *
 * <p><b>What this does NOT cover</b> (needs the real engine, confirmed
 * above to be out of reach for a bare JUnit process in this project):
 * whether the real, registered {@code minecraft:overworld/continents}
 * density function actually produces a particular value at a particular
 * world position, whether world x=15 and x=16 (the chunk-boundary
 * columns) really do get sampled at their respective quart-cell anchors
 * (block x=12 and x=16) during real chunk generation, and whether
 * {@link NetherFloorBoundaryConfig#currentBounds()} and the registered
 * {@code personalendislands:nether_floor_seam_gate} density function
 * actually wire this same arithmetic into real terrain generation. This
 * test only confirms the formula and its validation behave as intended
 * once a continentalness value and a pair of bounds are already known.
 */
class NetherFloorSeamArithmeticTest {

    @Test
    void seamHeightFromContinentalnessUsesDefaultBoundsAtEachExtreme() {
        // MINECRAFT-612 defaults: lowerY=-64, upperY=0 -- continentalness=-1
        // maps to the world floor, +1 to the old Y=0 midpoint, 0 to their
        // midpoint (-32), exactly John's "by default go between -64 and 0".
        double lowerY = NetherFloorOverworldPreset.DEFAULT_LOWER_Y;
        double upperY = NetherFloorOverworldPreset.DEFAULT_UPPER_Y;
        assertEquals(-64.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(-1.0, lowerY, upperY));
        assertEquals(0.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(1.0, lowerY, upperY));
        assertEquals(-32.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(0.0, lowerY, upperY));
    }

    @Test
    void seamHeightFromContinentalnessInterpolatesValidNondefaultBounds() {
        // A symmetric, nondefault pair: lowerY=-40, upperY=40.
        double lowerY = -40.0;
        double upperY = 40.0;
        assertEquals(-40.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(-1.0, lowerY, upperY));
        assertEquals(40.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(1.0, lowerY, upperY));
        assertEquals(0.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(0.0, lowerY, upperY));
        assertEquals(20.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(0.5, lowerY, upperY));

        // An asymmetric, nondefault pair: lowerY=-20, upperY=60.
        assertEquals(20.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(0.0, -20.0, 60.0));
    }

    @Test
    void seamHeightFromContinentalnessClampsOutOfRangeContinentalnessToConfiguredBoundsFirst() {
        // "Sealing priority": the configured bounds cap the seam even for
        // continentalness samples outside its normal [-1, 1] domain -- the
        // bound clamp always wins, the seam never scales past lowerY/upperY
        // no matter how extreme the (already out-of-spec) input is.
        double lowerY = -40.0;
        double upperY = 40.0;
        assertEquals(40.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(2.0, lowerY, upperY));
        assertEquals(-40.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(-2.0, lowerY, upperY));
        assertEquals(0.0, NetherFloorOverworldPreset.seamHeightFromContinentalness(1_000_000.0, lowerY, upperY) - upperY, 0.0);
    }

    @Test
    void seamHeightFromContinentalnessIsDeterministic() {
        // Same continentalness + bounds must always produce the same seam --
        // pure arithmetic, no hidden state -- and the mapping must vary
        // monotonically (never reverse direction) as continentalness rises.
        double lowerY = -64.0;
        double upperY = 0.0;
        double first = NetherFloorOverworldPreset.seamHeightFromContinentalness(0.3, lowerY, upperY);
        double second = NetherFloorOverworldPreset.seamHeightFromContinentalness(0.3, lowerY, upperY);
        assertEquals(first, second);

        double lower = NetherFloorOverworldPreset.seamHeightFromContinentalness(-0.5, lowerY, upperY);
        double middle = NetherFloorOverworldPreset.seamHeightFromContinentalness(0.0, lowerY, upperY);
        double higher = NetherFloorOverworldPreset.seamHeightFromContinentalness(0.5, lowerY, upperY);
        assertTrue(lower < middle);
        assertTrue(middle < higher);
    }

    @Test
    void isValidBoundaryAcceptsOrderedFiniteBoundsAndRejectsEverythingElse() {
        assertTrue(NetherFloorOverworldPreset.isValidBoundary(-64.0, 0.0));
        assertTrue(NetherFloorOverworldPreset.isValidBoundary(-40.0, 40.0));

        // Invalid: inverted, equal, or non-finite bounds must all be rejected.
        assertFalse(NetherFloorOverworldPreset.isValidBoundary(0.0, -64.0));
        assertFalse(NetherFloorOverworldPreset.isValidBoundary(-10.0, -10.0));
        assertFalse(NetherFloorOverworldPreset.isValidBoundary(Double.NaN, 0.0));
        assertFalse(NetherFloorOverworldPreset.isValidBoundary(-64.0, Double.POSITIVE_INFINITY));
    }

    @Test
    void isBelowSeamGivenContinentalnessDiscriminatesRaisedContourFromFlatRule() {
        // continentalness=+0.25 against the default (-64, 0) bounds ->
        // seam = -64 + 64 * 0.625 = -24. World y=-28 (a quart-cell-anchor-
        // exact value, no rounding ambiguity) sits below that seam.
        int quartYBelowSeam = QuartPos.fromBlock(-28);
        assertTrue(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(
                0.25, quartYBelowSeam, NetherFloorOverworldPreset.DEFAULT_LOWER_Y, NetherFloorOverworldPreset.DEFAULT_UPPER_Y));
    }

    @Test
    void isBelowSeamGivenContinentalnessDiscriminatesLoweredContourFromFlatRule() {
        // continentalness=-0.75 against the default (-64, 0) bounds ->
        // seam = -64 + 64 * 0.125 = -56. At world y=-60 (below that seam,
        // quart anchor -60), the rule says Overworld is false (i.e. below
        // seam is true); at y=-40 (above that seam) it must be false.
        int quartYAboveSeam = QuartPos.fromBlock(-40);
        assertFalse(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(
                -0.75, quartYAboveSeam, NetherFloorOverworldPreset.DEFAULT_LOWER_Y, NetherFloorOverworldPreset.DEFAULT_UPPER_Y));
        int quartYBelowSeam = QuartPos.fromBlock(-60);
        assertTrue(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(
                -0.75, quartYBelowSeam, NetherFloorOverworldPreset.DEFAULT_LOWER_Y, NetherFloorOverworldPreset.DEFAULT_UPPER_Y));
    }

    @Test
    void isBelowSeamGivenContinentalnessTracksNondefaultConfiguredBounds() {
        // With a nondefault (-20, 60) pair, continentalness=0.0 puts the
        // seam at y=20 (the pair's own midpoint) -- a column just below it
        // must read "below seam" even though that same column, under the
        // DEFAULT bounds, would read "above seam" (y=19 > seam=-32).
        int quartYAt19 = QuartPos.fromBlock(19);
        assertTrue(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(0.0, quartYAt19, -20.0, 60.0));
        assertFalse(NetherFloorOverworldPreset.isBelowSeamGivenContinentalness(
                0.0, quartYAt19, NetherFloorOverworldPreset.DEFAULT_LOWER_Y, NetherFloorOverworldPreset.DEFAULT_UPPER_Y));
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
