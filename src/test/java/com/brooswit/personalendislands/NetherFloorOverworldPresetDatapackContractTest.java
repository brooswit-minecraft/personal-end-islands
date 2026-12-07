package com.brooswit.personalendislands;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * MINECRAFT-614: a "no-boot" migration of
 * {@code NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings}
 * -- plain JUnit, no {@code @GameTest}, no server, no
 * {@code RegistryAccess}/{@code BuiltInRegistries} bootstrap at all.
 *
 * <p>The original GameTest asserted this same contract the expensive way:
 * boot a {@code GameTestServer}, resolve the registered {@code WorldPreset}
 * via {@code server.registryAccess()}, and check its Nether/End
 * {@code LevelStem}s are backed by vanilla's own
 * {@code NoiseGeneratorSettings.NETHER}/{@code END}. That needs a real,
 * loaded registry -- confirmed elsewhere in this suite
 * ({@code NetherFloorSeamArithmeticTest}'s class Javadoc) that merely
 * referencing a Minecraft class whose static initializer touches
 * {@code BuiltInRegistries}/{@code FeatureFlags} fails outside NeoForge's
 * own modlauncher boot sequence, with no cheap workaround available to a
 * bare JUnit process.
 *
 * <p>The underlying contract this ticket actually cares about --
 * "our custom world preset leaves the Nether and End dimensions on
 * vanilla's own generator settings, unmodified" -- is just as directly
 * verifiable from this preset's own registered datapack JSON (the exact
 * same file the real registry loads from, not a copy): the
 * {@code minecraft:the_nether} and {@code minecraft:the_end} dimension
 * entries' {@code generator.settings} fields are literal
 * {@code minecraft:nether}/{@code minecraft:end} resource-location
 * strings. Reading that JSON needs zero Minecraft/NeoForge classes at
 * all -- only {@code com.google.gson}, a plain third-party library with
 * no ties to Minecraft's {@code Bootstrap}/registry system.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether
 * NeoForge's datapack loader actually accepts this JSON as well-formed,
 * whether {@code minecraft:nether}/{@code minecraft:end} still resolve to
 * the same vanilla {@code NoiseGeneratorSettings} at runtime (vanilla
 * could not realistically repoint those built-in ids elsewhere, but this
 * test takes that as given rather than proving it live), and whether the
 * Overworld entry's own generator/biome-source routing (unrelated to this
 * ticket's Nether/End contract) is correct -- that's covered by
 * {@code NetherFloorSeamArithmeticTest} and the other no-boot suites, and
 * by real-engine generation checks on the Zippy checklist.
 */
class NetherFloorOverworldPresetDatapackContractTest {

    private static final String RESOURCE_PATH =
            "/data/personalendislands/worldgen/world_preset/nether_floor_overworld.json";

    private static JsonObject loadPresetJson() throws IOException {
        try (InputStream in = NetherFloorOverworldPresetDatapackContractTest.class.getResourceAsStream(RESOURCE_PATH)) {
            assertNotNull(in, "could not find " + RESOURCE_PATH + " on the test classpath");
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static JsonObject dimension(JsonObject preset, String dimensionId) {
        JsonObject dimensions = preset.getAsJsonObject("dimensions");
        assertNotNull(dimensions, "preset JSON has no \"dimensions\" object");
        JsonObject dimension = dimensions.getAsJsonObject(dimensionId);
        assertNotNull(dimension, "preset JSON has no \"" + dimensionId + "\" dimension entry");
        return dimension;
    }

    private static String generatorSettings(JsonObject dimension) {
        JsonObject generator = dimension.getAsJsonObject("generator");
        assertNotNull(generator, "dimension entry has no \"generator\" object");
        return generator.get("settings").getAsString();
    }

    @Test
    void netherDimensionUsesVanillaNetherNoiseSettings() throws IOException {
        JsonObject preset = loadPresetJson();
        assertEquals("minecraft:nether", generatorSettings(dimension(preset, "minecraft:the_nether")),
                "nether_floor_overworld's the_nether entry must stay on vanilla's own minecraft:nether noise settings");
    }

    @Test
    void endDimensionUsesVanillaEndNoiseSettings() throws IOException {
        JsonObject preset = loadPresetJson();
        assertEquals("minecraft:end", generatorSettings(dimension(preset, "minecraft:the_end")),
                "nether_floor_overworld's the_end entry must stay on vanilla's own minecraft:end noise settings");
    }

    @Test
    void netherAndEndDimensionsUseVanillasOwnNoiseGeneratorType() throws IOException {
        JsonObject preset = loadPresetJson();
        assertEquals("minecraft:noise", dimension(preset, "minecraft:the_nether").getAsJsonObject("generator").get("type").getAsString(),
                "the_nether must use vanilla's own minecraft:noise generator type, not a custom one");
        assertEquals("minecraft:noise", dimension(preset, "minecraft:the_end").getAsJsonObject("generator").get("type").getAsString(),
                "the_end must use vanilla's own minecraft:noise generator type, not a custom one");
    }
}
