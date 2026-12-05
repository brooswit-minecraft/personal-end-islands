package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registers {@link NetherFloorBiomeSource}'s codec into vanilla's own
 * {@code worldgen/biome_source} registry (the registry backing
 * {@code BiomeSource.CODEC}'s {@code dispatchStable}), the same registry
 * vanilla's {@code minecraft:multi_noise} / {@code minecraft:the_end}
 * biome source types live in -- this is what lets
 * {@code nether_floor_overworld.json}'s world preset reference
 * {@code "type": "personalendislands:nether_floor_biome_source"}.
 */
public final class ModBiomeSources {

    private static final DeferredRegister<MapCodec<? extends BiomeSource>> BIOME_SOURCES =
            DeferredRegister.create(Registries.BIOME_SOURCE, PersonalEndIslandsMod.MODID);

    public static final DeferredHolder<MapCodec<? extends BiomeSource>, MapCodec<NetherFloorBiomeSource>> NETHER_FLOOR_BIOME_SOURCE =
            BIOME_SOURCES.register("nether_floor_biome_source", () -> NetherFloorBiomeSource.CODEC);

    private ModBiomeSources() {
    }

    public static void register(IEventBus modEventBus) {
        BIOME_SOURCES.register(modEventBus);
    }
}
