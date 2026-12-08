package com.brooswit.personalendislands;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Bound to its crafter at craft time ({@link #onCraftedBy}, server-side,
 * including a bulk/shift-click craft -- vanilla calls this once per
 * resulting stack), then freely transferable: any holder who uses it is
 * sent to the CRAFTER's island spawn, never their own. Consumes exactly
 * one on a successful trip, never on a failed one. This is deliberately
 * the only route onto a foreign island in this mod -- there is no Nether
 * portal or Eye of Ender equivalent.
 */
public final class ScrollOfHomePortalItem extends Item {

    public ScrollOfHomePortalItem(Item.Properties properties) {
        super(properties);
    }

    @Override
    public void onCraftedBy(ItemStack stack, Level level, Player player) {
        super.onCraftedBy(stack, level, player);
        if (level.isClientSide) {
            return;
        }
        stack.set(ModDataComponents.HOME_PORTAL_SCROLL_CRAFTER.get(), player.getUUID());
        stack.set(DataComponents.CUSTOM_NAME,
                Component.translatable("item.personalendislands.scroll_of_home_portal.named", player.getName()));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player playerEntity, InteractionHand hand) {
        ItemStack stack = playerEntity.getItemInHand(hand);
        if (level.isClientSide || !(playerEntity instanceof ServerPlayer player)) {
            return InteractionResultHolder.pass(stack);
        }
        UUID crafterId = stack.get(ModDataComponents.HOME_PORTAL_SCROLL_CRAFTER.get());
        if (crafterId == null) {
            player.displayClientMessage(Component.translatable("item.personalendislands.scroll_of_home_portal.unbound"), true);
            return InteractionResultHolder.fail(stack);
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return InteractionResultHolder.fail(stack);
        }

        ResourceKey<Level> currentDimension = player.level().dimension();
        if (IslandIds.isIslandDimension(currentDimension) && IslandIds.ownerOf(currentDimension).equals(crafterId)) {
            player.displayClientMessage(Component.translatable("item.personalendislands.scroll_of_home_portal.already_there"), true);
            return InteractionResultHolder.fail(stack);
        }

        ServerLevel targetIsland = PlayerEventHandler.ensureIslandLoaded(server, crafterId);
        if (targetIsland == null) {
            return InteractionResultHolder.fail(stack);
        }
        Vec3 departurePos = player.position();
        DimensionTransition dt = new DimensionTransition(
                targetIsland, IslandGenerator.spawnPos(), Vec3.ZERO, player.getYRot(), player.getXRot(), DimensionTransition.PLAY_PORTAL_SOUND);
        boolean traveled = player.changeDimension(dt) != null;
        if (traveled) {
            PlayerEventHandler.rememberVisitOrigin(player, currentDimension, departurePos);
            stack.shrink(1);
            return InteractionResultHolder.success(stack);
        }
        return InteractionResultHolder.fail(stack);
    }
}
