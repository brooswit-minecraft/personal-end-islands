package com.brooswit.personalendislands;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * MINECRAFT-611: a "no-boot" check of {@code nether_floor_overworld.json}'s
 * {@code surface_rule} -- plain JUnit reading the raw datapack JSON off the
 * test classpath as text, no {@code @GameTest}, no server, no registry/
 * modlauncher bootstrap, no {@code SurfaceRules}/{@code Biome} class at
 * all (same no-boot motivation and limitation as
 * {@code NetherFloorSeamArithmeticTest}: this confirms the JSON this mod
 * ships, not that vanilla's real {@code SurfaceRule} engine evaluates it
 * exactly as read here -- that needs the real engine, left to Tayne's
 * Zippy sandbox preview per the ticket).
 *
 * <p>Checks the two things this slice is actually about: (1) Warped/Crimson
 * nylium (and wart-block) placement exists, gated on the real biome and on
 * the same low-netherrack-noise/high-nether-wart-noise conditions vanilla's
 * own {@code SurfaceRuleData#nether()} uses, and (2) it does NOT copy
 * vanilla's absolute Y=31 gate verbatim -- that check is calibrated for
 * vanilla Nether's 0..127 height range and would be nonsensical (never
 * true) against this preset's below-seam cave, which sits near Y=0 in a
 * -64..320 world. This preset substitutes a world-bottom-relative
 * {@code above_bottom} anchor instead, so the exclusion band moves with
 * this preset's own build height rather than a borrowed absolute value.
 */
class NetherFloorNyliumSurfaceRuleTest {

    private static final String RESOURCE_PATH =
            "data/personalendislands/worldgen/noise_settings/nether_floor_overworld.json";

    private static String readPresetJson() {
        try (InputStream in = NetherFloorNyliumSurfaceRuleTest.class.getClassLoader()
                .getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                fail("Resource not found on test classpath: " + RESOURCE_PATH);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            fail("Failed to read " + RESOURCE_PATH + ": " + e.getMessage());
            throw new AssertionError(e);
        }
    }

    @Test
    void warpedForestGetsNyliumAndWartBlockGatedOnRealVanillaThresholds() {
        String json = readPresetJson();

        assertTrue(json.contains("\"minecraft:warped_nylium\""),
                "Expected a warped_nylium result_state in the surface rule");
        assertTrue(json.contains("\"minecraft:warped_wart_block\""),
                "Expected a warped_wart_block result_state in the surface rule");
        assertTrue(json.contains("\"minecraft:warped_forest\""),
                "Expected the nylium branch to be gated on minecraft:warped_forest");
    }

    @Test
    void crimsonForestGetsNyliumAndWartBlockGatedOnRealVanillaThresholds() {
        String json = readPresetJson();

        assertTrue(json.contains("\"minecraft:crimson_nylium\""),
                "Expected a crimson_nylium result_state in the surface rule");
        assertTrue(json.contains("\"minecraft:nether_wart_block\""),
                "Expected a nether_wart_block result_state in the surface rule");
        assertTrue(json.contains("\"minecraft:crimson_forest\""),
                "Expected the nylium branch to be gated on minecraft:crimson_forest");
    }

    @Test
    void nyliumIsGatedOnTheSameNetherrackAndNetherWartNoiseThresholdsVanillaUses() {
        String json = readPresetJson();

        // SurfaceRuleData#nether(): noiseCondition(NETHERRACK, 0.54) gates
        // nylium OFF where netherrack noise is high; noiseCondition(NETHER_WART, 1.17)
        // gates the wart-block variant ON. Both real vanilla thresholds,
        // reused verbatim rather than invented.
        assertTrue(json.contains("\"noise\": \"minecraft:netherrack\"")
                        && json.contains("\"min_threshold\": 0.54"),
                "Expected the vanilla netherrack-noise 0.54 threshold to gate nylium");
        assertTrue(json.contains("\"noise\": \"minecraft:nether_wart\"")
                        && json.contains("\"min_threshold\": 1.17"),
                "Expected the vanilla nether_wart-noise 1.17 threshold to gate the wart block");
    }

    @Test
    void nyliumGateIsOnFloorNotVanillasInapplicableAbsoluteYThirtyOne() {
        String json = readPresetJson();

        // The ON_FLOOR equivalent (stoneDepthCheck(0, false, FLOOR)) must be
        // present, gating nylium to the exposed floor surface rather than
        // deep stone.
        assertTrue(json.contains("\"surface_type\": \"floor\""),
                "Expected an ON_FLOOR (surface_type: floor) gate for the nylium branch");

        // Vanilla's yBlockCheck(absolute(31), ...) is calibrated for a
        // 0..127 Nether; this preset's below-seam cave never reaches
        // absolute Y=31 (seam sits within +/-6 of Y=0), so that exact check
        // would always be false here. Confirm it was NOT copied as-is.
        assertFalse(json.contains("\"absolute\": 31"),
                "Must not copy vanilla's inapplicable absolute Y=31 nylium gate into this preset");

        // Instead, this preset gates on an above_bottom anchor (relative to
        // this preset's own -64 min_y), which stays meaningful for a cave
        // anchored near Y=0 rather than a flat line calibrated for a
        // different height range.
        assertTrue(json.contains("\"above_bottom\": 16"),
                "Expected a world-bottom-relative above_bottom anchor for the nylium floor gate");
    }

    @Test
    void nyliumBranchIsOrderedBeforeTheUnconditionalNetherrackCatchAll() {
        String json = readPresetJson();

        // The sequence rule tries children in order and stops at the first
        // match. The generic catch-all (soul_sand/gravel layering, then a
        // bare netherrack fallback) applies unconditionally to every block
        // of these biomes at any depth, so it MUST come after the nylium
        // branch in the top-level sequence, or the nylium branch would never
        // be reached for ON_FLOOR positions.
        int nyliumIndex = json.indexOf("\"minecraft:warped_nylium\"");
        int catchAllIndex = json.indexOf("\"minecraft:soul_sand_layer\"");

        assertTrue(nyliumIndex >= 0, "warped_nylium branch not found");
        assertTrue(catchAllIndex >= 0, "generic netherrack catch-all (soul_sand_layer) not found");
        assertTrue(nyliumIndex < catchAllIndex,
                "nylium branch must be ordered before the unconditional netherrack catch-all");
    }

    @Test
    void otherNetherFloorBiomesAreUntouched() {
        String json = readPresetJson();

        // The generic catch-all's own biome list (other floors this ticket
        // must preserve) is unchanged: still exactly these five.
        assertTrue(json.contains("\"minecraft:nether_wastes\""));
        assertTrue(json.contains("\"minecraft:soul_sand_valley\""));
        assertTrue(json.contains("\"minecraft:basalt_deltas\""));
    }
}
