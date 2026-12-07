package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registers {@link NetherFloorSeamGateDensityFunction}'s codec into
 * vanilla's own {@code worldgen/density_function_type} registry (the
 * registry backing the same dispatch vanilla's own density function types
 * like {@code minecraft:clamp} live in), the same registration pattern
 * {@link ModBiomeSources} already uses for the biome-source registry --
 * this is what lets {@code nether_floor_overworld.json}'s
 * {@code final_density.input} reference
 * {@code "type": "personalendislands:nether_floor_seam_gate"}.
 */
public final class ModDensityFunctions {

    private static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITY_FUNCTION_TYPES =
            DeferredRegister.create(Registries.DENSITY_FUNCTION_TYPE, PersonalEndIslandsMod.MODID);

    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<NetherFloorSeamGateDensityFunction>> NETHER_FLOOR_SEAM_GATE =
            DENSITY_FUNCTION_TYPES.register("nether_floor_seam_gate", () -> NetherFloorSeamGateDensityFunction.DATA_CODEC);

    private ModDensityFunctions() {
    }

    public static void register(IEventBus modEventBus) {
        DENSITY_FUNCTION_TYPES.register(modEventBus);
    }
}
