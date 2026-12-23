package com.brooswit.personalendislands;

import com.brooswit.personalendislands.gametest.RestartCheckGameTests;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

@Mod(PersonalEndIslandsMod.MODID)
public class PersonalEndIslandsMod {

    public static final String MODID = "personalendislands";

    public PersonalEndIslandsMod(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.SERVER, HomePortalConfig.SPEC);
        ModDataComponents.register(modEventBus);
        ModItems.register(modEventBus);
        modEventBus.addListener(RestartCheckGameTests::register);
        NeoForge.EVENT_BUS.register(PlayerEventHandler.class);
        NeoForge.EVENT_BUS.register(IslandMobSpawnHandler.class);
    }
}
