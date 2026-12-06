package com.brooswit.personalendislands;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(PersonalEndIslandsMod.MODID)
public class PersonalEndIslandsMod {

    public static final String MODID = "personalendislands";

    public PersonalEndIslandsMod(IEventBus modEventBus) {
        ModAttachments.register(modEventBus);
        ModBiomeSources.register(modEventBus);
        NeoForge.EVENT_BUS.register(PlayerEventHandler.class);
        NeoForge.EVENT_BUS.register(IslandMobSpawnHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorMobSpawnHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorGlowstoneHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorRuinHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorZombificationHandler.class);
        NeoForge.EVENT_BUS.register(NetherFloorDiagnosticsLogger.class);
    }
}
