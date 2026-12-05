package com.brooswit.personalendislands;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/**
 * Identifies a {@link ServerLevel} running the registered
 * {@code personalendislands:nether_floor_overworld} noise settings (the
 * opt-in World Type added by MINECRAFT-601), and the below-Y=0 band within
 * it where that terrain actually becomes Nether-like.
 *
 * <p>This preset's {@code minecraft:overworld} dimension entry reuses
 * vanilla Overworld biome IDs ({@code biome_source.preset: "minecraft:overworld"}
 * in {@code nether_floor_overworld.json}), so a biome check alone cannot
 * distinguish it from a normal Overworld. Keying off the generator's noise
 * settings identity instead -- the same check
 * {@code NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings}
 * already uses via {@link NoiseBasedChunkGenerator#stable} -- naturally
 * protects normal Overworld worlds, the real Nether/End (different
 * settings keys), and personal islands (a different, non-noise chunk
 * generator) without needing a dimension-key check that would also make
 * this untestable via the throwaway dynamic-dimension GameTest pattern
 * MINECRAFT-601 established.
 */
public final class NetherFloorOverworldPreset {

    public static final ResourceKey<NoiseGeneratorSettings> SETTINGS_KEY = ResourceKey.create(
            Registries.NOISE_SETTINGS,
            ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));

    private NetherFloorOverworldPreset() {
    }

    public static boolean isNetherFloorOverworld(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator
                && generator.stable(SETTINGS_KEY);
    }

    public static boolean isActiveBelowZero(ServerLevel level, int y) {
        return y < 0 && isNetherFloorOverworld(level);
    }
}
