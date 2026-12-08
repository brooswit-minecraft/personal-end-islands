package com.brooswit.personalendislands;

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

import java.util.Optional;

/**
 * Reusable (never consumed). Used away from home, it sends the holder to
 * their own private island's spawn and remembers exactly where they were
 * (both as this visit's fountain-return origin and as this Tomb's own
 * round-trip target -- see {@link PlayerEventHandler}'s class doc for why
 * those are tracked separately). Used again while already on that same
 * island, it instead takes the holder back to wherever that last
 * successful homeward trip departed from.
 *
 * <p>Never overwrites either remembered location on a failed/no-op
 * attempt: both {@link PlayerEventHandler#rememberVisitOrigin} and
 * {@link PlayerEventHandler#rememberTombReturn} are only called after
 * {@code changeDimension} actually returns a non-null entity.
 */
public final class TombOfHomePortalItem extends Item {

    public TombOfHomePortalItem(Item.Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player playerEntity, InteractionHand hand) {
        ItemStack stack = playerEntity.getItemInHand(hand);
        if (level.isClientSide || !(playerEntity instanceof ServerPlayer player)) {
            return InteractionResultHolder.pass(stack);
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return InteractionResultHolder.fail(stack);
        }

        if (isOnOwnIsland(player)) {
            return useFromOwnIsland(player, stack);
        }
        return useAwayFromIsland(player, server, stack);
    }

    private static boolean isOnOwnIsland(ServerPlayer player) {
        ResourceKey<Level> dimension = player.level().dimension();
        return IslandIds.isIslandDimension(dimension) && IslandIds.ownerOf(dimension).equals(player.getUUID());
    }

    private static InteractionResultHolder<ItemStack> useAwayFromIsland(ServerPlayer player, MinecraftServer server, ItemStack stack) {
        ServerLevel island = PlayerEventHandler.ensureIslandLoaded(server, player.getUUID());
        if (island == null) {
            return InteractionResultHolder.fail(stack);
        }
        ResourceKey<Level> departureDimension = player.level().dimension();
        Vec3 departurePos = player.position();
        DimensionTransition dt = new DimensionTransition(
                island, IslandGenerator.spawnPos(), Vec3.ZERO, player.getYRot(), player.getXRot(), DimensionTransition.PLAY_PORTAL_SOUND);
        boolean traveled = player.changeDimension(dt) != null;
        if (traveled) {
            PlayerEventHandler.rememberVisitOrigin(player, departureDimension, departurePos);
            PlayerEventHandler.rememberTombReturn(player, departureDimension, departurePos);
            return InteractionResultHolder.success(stack);
        }
        return InteractionResultHolder.fail(stack);
    }

    private static InteractionResultHolder<ItemStack> useFromOwnIsland(ServerPlayer player, ItemStack stack) {
        Optional<DimensionTransition> tombReturn = PlayerEventHandler.resolveTombReturn(player);
        if (tombReturn.isEmpty()) {
            player.displayClientMessage(Component.translatable("item.personalendislands.tomb_of_home_portal.no_return"), true);
            return InteractionResultHolder.fail(stack);
        }
        boolean traveled = player.changeDimension(tombReturn.get()) != null;
        return traveled ? InteractionResultHolder.success(stack) : InteractionResultHolder.fail(stack);
    }
}
