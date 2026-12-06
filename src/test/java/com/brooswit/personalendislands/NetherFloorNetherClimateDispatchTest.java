package com.brooswit.personalendislands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * MINECRAFT-609: a "no-boot" check of {@link NetherFloorNetherClimate#choose},
 * the pure dispatch decision behind
 * {@link NetherFloorNetherClimate#nativeOrFallback} -- plain JUnit, no
 * {@code @GameTest}, no server, no registry/modlauncher bootstrap, and no
 * real {@code Climate.Sampler}/{@code ServerLevel} at all. Same motivation
 * and limitation as {@code NetherFloorSeamArithmeticTest}: referencing
 * {@code NetherFloorNetherClimate} itself is safe here (unlike
 * {@code NetherFloorBiomeSource}, it has no {@code CODEC} field and
 * touches no registry at class-load time), but this only confirms the
 * choose-which-sampler branch logic, not that the real engine actually
 * builds a correctly-seeded vanilla Nether {@code RandomState} -- that
 * needs the real engine, confirmed by this slice's GameTest coverage
 * instead (see {@code NetherFloorBiomeGameTests}).
 *
 * <p>{@code choose} is generic specifically so it can be exercised with
 * plain {@code String} stand-ins instead of real sampler instances.
 */
class NetherFloorNetherClimateDispatchTest {

    @Test
    void belowSeamAndPrimedUsesNetherNativeSampler() {
        assertEquals("nether", NetherFloorNetherClimate.choose(true, "caller", "nether"));
    }

    @Test
    void belowSeamButUnprimedFallsBackToCallerSampler() {
        assertEquals("caller", NetherFloorNetherClimate.choose(true, "caller", null));
    }

    @Test
    void atOrAboveSeamAlwaysUsesCallerSamplerEvenIfNetherNativeIsAvailable() {
        // Confirms the "unchanged at/above the seam" guarantee: an available
        // Nether-native sampler must never be picked above the seam, only below it.
        assertEquals("caller", NetherFloorNetherClimate.choose(false, "caller", "nether"));
    }

    @Test
    void atOrAboveSeamWithNoNetherNativeAlsoUsesCallerSampler() {
        assertEquals("caller", NetherFloorNetherClimate.choose(false, "caller", null));
    }

    @Test
    void returnsTheExactCallerInstanceWhenFallingBack() {
        Object caller = new Object();
        assertSame(caller, NetherFloorNetherClimate.choose(true, caller, null));
        assertSame(caller, NetherFloorNetherClimate.choose(false, caller, new Object()));
    }
}
