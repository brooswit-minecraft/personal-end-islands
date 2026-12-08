package com.brooswit.personalendislands;

import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-615: a "no-boot" check of
 * {@link PlayerEventHandler#isEligibleForBedFallback} -- plain JUnit, no
 * {@code @GameTest}, no server, no {@code ServerPlayer} at all.
 * {@code Level.OVERWORLD}/{@code Level.NETHER} are plain
 * {@code ResourceKey} constants (already established, e.g. in
 * {@code IslandIdsTest}, as safely loadable with zero bootstrap), so this
 * pure eligibility decision -- the fountain's bed-then-world-spawn
 * fallback is Overworld-only, never a charged Nether respawn anchor --
 * can be driven directly with an injected respawn dimension.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether
 * {@code resolveBedOrOverworldSpawn} actually reads a real player's
 * saved respawn position/bed state correctly, and -- the policy this
 * test exists to pin -- that routing through this fallback never reads
 * or spends a real charged respawn anchor's charge as a side effect
 * (covered instead by the Zippy playtest checklist's "unchanged Nether
 * anchor charge/respawn on fallback" case, since consuming a real
 * anchor's charge needs the real engine to observe).
 */
class PlayerEventHandlerBedFallbackEligibilityTest {

    @Test
    void anOverworldRespawnDimensionIsEligibleForTheBedFallback() {
        assertTrue(PlayerEventHandler.isEligibleForBedFallback(Level.OVERWORLD),
                "an Overworld respawn dimension (a real bed) must be eligible for the fountain's bed fallback");
    }

    @Test
    void aChargedNetherRespawnAnchorIsNeverEligibleForTheBedFallback() {
        assertFalse(PlayerEventHandler.isEligibleForBedFallback(Level.NETHER),
                "a charged Nether respawn anchor must never be treated as a bed fallback -- "
                        + "the fountain exit must fall through to Overworld world spawn instead");
    }

    @Test
    void anEndRespawnDimensionIsNeverEligibleForTheBedFallback() {
        assertFalse(PlayerEventHandler.isEligibleForBedFallback(Level.END),
                "an End respawn dimension must never be treated as a bed fallback");
    }
}
