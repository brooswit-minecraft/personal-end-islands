package com.brooswit.personalendislands;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

@Mod(PersonalEndIslandsMod.MODID)
public class PersonalEndIslandsMod {

    public static final String MODID = "personalendislands";

    public PersonalEndIslandsMod(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.SERVER, NetherFloorBoundaryConfig.SPEC);
        ModAttachments.register(modEventBus);
        ModBiomeSources.register(modEventBus);
        ModDensityFunctions.register(modEventBus);
        ModChunkGenerators.register(modEventBus);
        ModStructureTypes.register(modEventBus);
        NeoForge.EVENT_BUS.register(PlayerEventHandler.class);
        NeoForge.EVENT_BUS.register(IslandMobSpawnHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorMobSpawnHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorGlowstoneHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorBedrockFloorHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorZombificationHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorNetherClimate.class);
        DevOnlyTravelProbeCommand.register(modEventBus);
    }
}
