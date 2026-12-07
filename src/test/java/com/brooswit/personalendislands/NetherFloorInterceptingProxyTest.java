package com.brooswit.personalendislands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-612 review follow-up (John, comment 57551): a "no-boot" check
 * of {@link NetherFloorGlowstoneHandler#interceptingProxy} -- the exact,
 * reusable {@code java.lang.reflect.Proxy} mechanism
 * {@link NetherFloorGlowstoneHandler#seamGuardedLevel} wraps around a
 * real {@code WorldGenLevel} -- driven here against a throwaway,
 * Minecraft-free interface with a recording delegate and an injected
 * rejection predicate, so this is the real dispatch machinery under test,
 * not a reimplementation of it. {@code NetherFloorGlowstoneGuardTest}
 * already covers the pure accept/reject decision
 * ({@code shouldRejectWrite}) in isolation; this covers the OTHER half --
 * that a rejected call truly never reaches the delegate, and an allowed
 * one truly does -- which only the proxy/dispatch layer itself can prove.
 *
 * <p>{@code FakeWriter} and {@code RecordingFakeWriter} below are plain
 * Java, defined only for this test -- no {@code BlockPos}/{@code BlockState}/
 * registry dependency at all, so this class alone is safely loadable
 * with zero engine bootstrap, same reasoning every other no-boot test in
 * this project's class Javadoc gives.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether
 * {@code seamGuardedLevel} wires the real {@code WorldGenLevel}
 * interface, {@code BlockPos}/{@code BlockState} extraction and
 * {@code NetherFloorOverworldPreset#seamHeight} sampling into this same
 * proxy correctly, and whether {@code NetherFloorNoiseChunkGenerator}
 * actually installs it for real chunk generation. This only confirms
 * the generic intercept-or-forward dispatch itself behaves correctly
 * once a method name and a rejection predicate are already known.
 */
class NetherFloorInterceptingProxyTest {

    /** A tiny stand-in for the one method shape this test cares about: a "write" with a destination Y, carrying its own result. */
    private interface FakeWriter {
        boolean setBlock(int destinationY, boolean isGlowstone, int flags);

        boolean otherMethod();
    }

    private static final class RecordingFakeWriter implements FakeWriter {
        boolean setBlockReached;
        boolean otherMethodReached;

        @Override
        public boolean setBlock(int destinationY, boolean isGlowstone, int flags) {
            setBlockReached = true;
            return true;
        }

        @Override
        public boolean otherMethod() {
            otherMethodReached = true;
            return true;
        }
    }

    /** Same shape as {@code seamGuardedLevel}'s own predicate: reject iff glowstone and at/above the injected seam. */
    private static java.util.function.Predicate<Object[]> rejectGlowstoneAtOrAboveSeam(double seam) {
        return args -> (boolean) args[1] && NetherFloorGlowstoneHandler.shouldRejectWrite(true, (int) args[0], seam);
    }

    @Test
    void rejectedWriteNeverReachesTheDelegate() {
        RecordingFakeWriter recorder = new RecordingFakeWriter();
        FakeWriter guarded = NetherFloorGlowstoneHandler.interceptingProxy(
                FakeWriter.class, recorder, "setBlock", rejectGlowstoneAtOrAboveSeam(10.0));

        boolean result = guarded.setBlock(20, true, 3); // glowstone, at/above the injected seam

        assertFalse(result, "a rejected call's own return value must be false");
        assertFalse(recorder.setBlockReached, "the delegate must never be invoked for a rejected write");
    }

    @Test
    void allowedWriteReachesTheDelegateAndReturnsItsRealResult() {
        RecordingFakeWriter recorder = new RecordingFakeWriter();
        FakeWriter guarded = NetherFloorGlowstoneHandler.interceptingProxy(
                FakeWriter.class, recorder, "setBlock", rejectGlowstoneAtOrAboveSeam(10.0));

        boolean result = guarded.setBlock(5, true, 3); // glowstone, strictly below the injected seam

        assertTrue(result, "an allowed call must return the real delegate's own result");
        assertTrue(recorder.setBlockReached, "the delegate must actually be invoked for an allowed write");
    }

    @Test
    void nonGlowstoneWriteAtTheSameDestinationAlwaysReachesTheDelegate() {
        RecordingFakeWriter recorder = new RecordingFakeWriter();
        FakeWriter guarded = NetherFloorGlowstoneHandler.interceptingProxy(
                FakeWriter.class, recorder, "setBlock", rejectGlowstoneAtOrAboveSeam(10.0));

        guarded.setBlock(20, false, 3); // same destination Y as the rejected case above, but not glowstone

        assertTrue(recorder.setBlockReached, "a non-glowstone write at the exact same position must never be rejected");
    }

    @Test
    void aDifferentInterceptedMethodNameNeverReachesThePredicateAtAll() {
        RecordingFakeWriter recorder = new RecordingFakeWriter();
        FakeWriter guarded = NetherFloorGlowstoneHandler.interceptingProxy(
                FakeWriter.class, recorder, "setBlock", args -> {
                    throw new AssertionError("predicate must never run for a call to a different method name");
                });

        guarded.otherMethod();

        assertTrue(recorder.otherMethodReached, "only the named intercepted method is ever evaluated against the predicate");
    }
}
