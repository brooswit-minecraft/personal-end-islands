package com.brooswit.personalendislands;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.UUID;

public final class ModDataComponents {

    private static final DeferredRegister.DataComponents DATA_COMPONENT_TYPES =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, PersonalEndIslandsMod.MODID);

    /**
     * The crafter's UUID, bound server-side at craft time (see
     * {@link ScrollOfHomePortalItem#onCraftedBy}). Never present on a
     * stack that was never actually crafted (e.g. one obtained via
     * {@code /give}) -- {@link ScrollOfHomePortalItem#use} treats a
     * missing value as "this scroll has no bound destination", not as
     * any particular player.
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<UUID>> HOME_PORTAL_SCROLL_CRAFTER =
            DATA_COMPONENT_TYPES.registerComponentType(
                    "home_portal_scroll_crafter", builder -> builder.persistent(UUIDUtil.CODEC));

    private ModDataComponents() {
    }

    public static void register(IEventBus modEventBus) {
        DATA_COMPONENT_TYPES.register(modEventBus);
    }
}
