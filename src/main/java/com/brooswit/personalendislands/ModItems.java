package com.brooswit.personalendislands;

import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {

    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(PersonalEndIslandsMod.MODID);

    public static final DeferredItem<TombOfHomePortalItem> TOMB_OF_HOME_PORTAL = ITEMS.registerItem(
            "tomb_of_home_portal", TombOfHomePortalItem::new, new Item.Properties().stacksTo(1));

    public static final DeferredItem<ScrollOfHomePortalItem> SCROLL_OF_HOME_PORTAL = ITEMS.registerItem(
            "scroll_of_home_portal", ScrollOfHomePortalItem::new, new Item.Properties().stacksTo(1));

    private ModItems() {
    }

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
    }
}
