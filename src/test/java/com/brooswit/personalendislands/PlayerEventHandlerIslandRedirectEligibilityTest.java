package com.brooswit.personalendislands;

import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-615: a "no-boot" check of
 * {@link PlayerEventHandler#isEligibleForIslandRedirect} -- plain JUnit,
 * no {@code @GameTest}, no server, no {@code ServerPlayer}/
 * {@code PlayerTickEvent.Pre} at all. {@code Level.OVERWORLD} is a plain
 * {@code ResourceKey} constant (already established, e.g. in
 * {@code IslandIdsTest}, as safely loadable with zero bootstrap), so this
 * pure eligibility decision -- Overworld, feet Y>=0, and actual Nether
 * portal contact -- can be driven directly with injected values instead
 * of a real touching-block scan.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether
 * {@code findTouchingBlock} actually detects a real Nether portal block
 * against a real player bounding box, and whether
 * {@code onPlayerTickPre} actually wins the race against vanilla's own
 * portal-dwell timer (see that method's own class Javadoc).
 */
class PlayerEventHandlerIslandRedirectEligibilityTest {

    @Test
    void overworldAtFeetYZeroWhileTouchingAPortalIsEligible() {
        assertTrue(PlayerEventHandler.isEligibleForIslandRedirect(Level.OVERWORLD, 0.0, true),
                "feet exactly at Y=0 in the Overworld while touching a Nether portal must redirect");
    }

    @Test
    void overworldJustBelowFeetYZeroWhileTouchingAPortalIsNotEligible() {
        assertFalse(PlayerEventHandler.isEligibleForIslandRedirect(Level.OVERWORLD, -0.0001, true),
                "feet just below Y=0 must never redirect, even while touching a Nether portal");
    }

    @Test
    void overworldAboveFeetYZeroWithoutTouchingAPortalIsNotEligible() {
        assertFalse(PlayerEventHandler.isEligibleForIslandRedirect(Level.OVERWORLD, 64.0, false),
                "merely being in the Overworld above Y=0 is not enough without actual portal contact");
    }

    @Test
    void actualPortalContactOutsideTheOverworldIsNeverEligible() {
        assertFalse(PlayerEventHandler.isEligibleForIslandRedirect(Level.NETHER, 64.0, true),
                "a Nether portal built on an island or in the real Nether must stay on its normal route");
        assertFalse(PlayerEventHandler.isEligibleForIslandRedirect(Level.END, 64.0, true),
                "a Nether portal in the real End must stay on its normal route");
    }
}
