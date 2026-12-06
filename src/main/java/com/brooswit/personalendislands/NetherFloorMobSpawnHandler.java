package com.brooswit.personalendislands;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.util.List;

/**
 * Below this column's local seam ({@link NetherFloorOverworldPreset#seamHeight}) in the opt-in
 * {@code nether_floor_overworld} preset ({@link NetherFloorOverworldPreset}),
 * widens the hostile-mob candidate list at a spawn attempt to also include
 * real vanilla {@code minecraft:nether_wastes}'s own registered monster
 * spawns -- read live from the biome registry rather than transcribed, so
 * it always matches whatever that biome's actual spawn list is. This is
 * NeoForge's own position-aware spawn-candidate event (suggested in review
 * comment 57325): it only ever adds candidates to the list NaturalSpawner
 * already built for the vanilla Overworld biome at that position; every
 * other vanilla placement check (light level, space, per-category spawn
 * caps, ...) still runs unchanged afterward.
 */
public final class NetherFloorMobSpawnHandler {

    private NetherFloorMobSpawnHandler() {
    }

    @SubscribeEvent
    public static void onPotentialSpawns(LevelEvent.PotentialSpawns event) {
        if (event.getMobCategory() != MobCategory.MONSTER) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        var pos = event.getPos();
        if (!NetherFloorOverworldPreset.isActiveBelowZero(level, pos.getX(), pos.getY(), pos.getZ())) {
            return;
        }
        for (MobSpawnSettings.SpawnerData data : netherWastesMonsterSpawns(level)) {
            event.addSpawnerData(data);
        }
    }

    private static List<MobSpawnSettings.SpawnerData> netherWastesMonsterSpawns(ServerLevel level) {
        Holder<Biome> netherWastes = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.NETHER_WASTES);
        return netherWastes.value().getMobSettings().getMobs(MobCategory.MONSTER).unwrap();
    }
}
