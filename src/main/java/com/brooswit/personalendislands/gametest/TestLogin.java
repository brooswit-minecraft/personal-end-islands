package com.brooswit.personalendislands.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.Set;
import java.util.UUID;

/**
 * Logs a player in and out the way the server itself does it, for tests that
 * a {@link net.neoforged.neoforge.common.util.FakePlayer} cannot run.
 *
 * <p>{@link #logIn} calls the server's own {@code PlayerList#placeNewPlayer}:
 * it reads the player's saved file, picks the dimension they were saved in,
 * adds them to the world and fires {@code PlayerLoggedInEvent} at the end.
 * {@link #close} runs the server's own disconnect path, which fires
 * {@code PlayerLoggedOutEvent} and saves the player's file.
 *
 * <p>The connection is backed by an in-memory Netty channel, so sending a
 * player to another dimension works. A {@code FakePlayer} has no channel at
 * all, which is why the tests that cross dimensions used to fail.
 *
 * <p>Not covered: there is no client on the other end. Nothing is encoded,
 * rendered or answered, and the login handshake before
 * {@code placeNewPlayer} is not run.
 */
final class TestLogin implements AutoCloseable {

    /**
     * What a client with both libraries installed announces while it
     * connects. The server refuses to send a mod's packet to a client that
     * never announced its channel, and the libraries send these three.
     */
    private static final Set<ResourceLocation> LIBRARY_CHANNELS = Set.of(
            ResourceLocation.fromNamespaceAndPath("badpackets", "channel_sync"),
            ResourceLocation.fromNamespaceAndPath("dynamicdimensions", "create_dimension"),
            ResourceLocation.fromNamespaceAndPath("dynamicdimensions", "remove_dimension"));

    private final ServerPlayer player;

    private TestLogin(ServerPlayer player) {
        this.player = player;
    }

    static TestLogin logIn(MinecraftServer server, String name) {
        return logIn(server, name, UUID.randomUUID());
    }

    static TestLogin logIn(MinecraftServer server, String name, UUID id) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(id, name), false);
        ServerPlayer player = new ServerPlayer(server, server.overworld(), cookie.gameProfile(), cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isMemoryConnection() {
                return true;
            }
        };
        // Registers the connection as the channel's handler, which is what gives it a channel.
        new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        NetworkRegistry.onMinecraftRegister(connection, LIBRARY_CHANNELS);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        return new TestLogin(player);
    }

    ServerPlayer player() {
        return player;
    }

    /** Logs the player out, saving their file. */
    @Override
    public void close() {
        player.connection.onDisconnect(new DisconnectionDetails(Component.literal("Test finished")));
    }
}
