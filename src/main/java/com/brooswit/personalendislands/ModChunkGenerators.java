package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registers {@link NetherFloorNoiseChunkGenerator}'s codec into vanilla's
 * own {@code worldgen/chunk_generator} registry (the registry backing
 * the same dispatch vanilla's own {@code minecraft:noise} chunk generator
 * type lives in), the same registration pattern {@link ModBiomeSources}
 * and {@link ModDensityFunctions} already use for their own registries --
 * this is what lets {@code nether_floor_overworld.json}'s world preset
 * reference {@code "type": "personalendislands:nether_floor_noise"}.
 */
public final class ModChunkGenerators {

    private static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
            DeferredRegister.create(Registries.CHUNK_GENERATOR, PersonalEndIslandsMod.MODID);

    public static final DeferredHolder<MapCodec<? extends ChunkGenerator>, MapCodec<NetherFloorNoiseChunkGenerator>> NETHER_FLOOR_NOISE =
            CHUNK_GENERATORS.register("nether_floor_noise", () -> NetherFloorNoiseChunkGenerator.CODEC);

    private ModChunkGenerators() {
    }

    public static void register(IEventBus modEventBus) {
        CHUNK_GENERATORS.register(modEventBus);
    }
}
