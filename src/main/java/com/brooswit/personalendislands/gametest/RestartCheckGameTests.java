package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.IslandGenerator;
import com.brooswit.personalendislands.IslandIds;
import com.brooswit.personalendislands.PlayerEventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * A real restart, in two server processes that share one world folder.
 *
 * <p>{@code runRestartCheckPrepare} starts a server on a fresh throwaway
 * world, logs players in and out, and shuts down.
 * {@code runRestartCheckVerify} starts a second server on the same folder and
 * checks what those players find when they log back in. Nothing in memory
 * survives between the two, so this covers what an unload and reload inside
 * one process cannot.
 *
 * <p>These classes carry no {@code @GameTestHolder}: they only make sense in
 * order, on a shared world, so {@link #register} adds one phase at a time and
 * only when a run asks for it. The normal game test run never sees them.
 */
public final class RestartCheckGameTests {

    private static final String PHASE_PROPERTY = "personalendislands.restartCheck";
    private static final String NAMESPACE = "personalendislands_restart";

    // Fixed ids: the second process has to log the same players back in.
    private static final UUID OWNER = UUID.fromString("7a0f3c52-1f7e-4c11-9d0e-5b1c6f0a0001");
    private static final UUID HOST = UUID.fromString("7a0f3c52-1f7e-4c11-9d0e-5b1c6f0a0002");
    private static final UUID VISITOR = UUID.fromString("7a0f3c52-1f7e-4c11-9d0e-5b1c6f0a0003");
    private static final UUID TRAVELLER = UUID.fromString("7a0f3c52-1f7e-4c11-9d0e-5b1c6f0a0004");

    private static final BlockPos MARKER = IslandGenerator.ORIGIN.offset(3, 5, 3);
    private static final BlockPos DUG_OUT = IslandGenerator.ORIGIN.offset(-4, 0, 0);
    private static final Vec3 OWNER_SPOT = new Vec3(-6.5, 65, 2.5);
    private static final Vec3 VISITOR_SPOT = new Vec3(-2.5, 65, -5.5);
    private static final Vec3 TRAVELLER_SPOT = new Vec3(1000.5, 100, -1000.5);

    private static final String STRAY_FOLDER = "island_not-a-player";
    private static final String STRAY_FILE = "keep-me.txt";

    private RestartCheckGameTests() {
    }

    /** Mod bus listener; does nothing unless a restart check run set the phase. */
    public static void register(RegisterGameTestsEvent event) {
        String phase = System.getProperty(PHASE_PROPERTY, "");
        switch (phase) {
            case "" -> {
            }
            case "prepare" -> event.register(Prepare.class);
            case "verify" -> event.register(Verify.class);
            default -> throw new IllegalArgumentException("Unknown " + PHASE_PROPERTY + " phase: " + phase);
        }
    }

    /** First process: leave three players in three different places, then shut down. */
    @PrefixGameTestTemplate(false)
    public static final class Prepare {

        private Prepare() {
        }

        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 400)
        public static void prepareOwnerLogsOutOnTheirIsland(GameTestHelper helper) {
            MinecraftServer server = helper.getLevel().getServer();
            requireFreshWorld(server, OWNER);
            try (TestLogin login = TestLogin.logIn(server, "RestartOwner", OWNER)) {
                ServerPlayer owner = login.player();
                requireDimension(owner, IslandIds.dimensionKey(OWNER), "First join");
                ServerLevel island = owner.serverLevel();
                requireBlock(island, DUG_OUT, true);
                island.setBlockAndUpdate(MARKER, Blocks.GOLD_BLOCK.defaultBlockState());
                island.setBlockAndUpdate(DUG_OUT, Blocks.AIR.defaultBlockState());
                moveTo(owner, island, OWNER_SPOT);
            }
            helper.runAfterDelay(10, helper::succeed);
        }

        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 400)
        public static void prepareVisitorLogsOutOnSomeoneElsesIsland(GameTestHelper helper) {
            MinecraftServer server = helper.getLevel().getServer();
            requireFreshWorld(server, HOST);
            try (TestLogin hostLogin = TestLogin.logIn(server, "RestartHost", HOST);
                 TestLogin visitorLogin = TestLogin.logIn(server, "RestartVisitor", VISITOR)) {
                ServerPlayer host = hostLogin.player();
                ServerPlayer visitor = visitorLogin.player();
                requireDimension(host, IslandIds.dimensionKey(HOST), "First join");
                visitor.setGameMode(GameType.SURVIVAL);
                moveTo(visitor, host.serverLevel(), VISITOR_SPOT);
                PlayerEventHandler.onPlayerTickPost(new PlayerTickEvent.Post(visitor));
                requireMode(visitor, GameType.ADVENTURE, "While visiting, before the restart");
            }
            helper.runAfterDelay(10, helper::succeed);
        }

        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 400)
        public static void prepareTravellerLogsOutInTheOverworld(GameTestHelper helper) {
            MinecraftServer server = helper.getLevel().getServer();
            requireFreshWorld(server, TRAVELLER);
            try (TestLogin login = TestLogin.logIn(server, "RestartTraveler", TRAVELLER)) {
                ServerPlayer traveller = login.player();
                requireDimension(traveller, IslandIds.dimensionKey(TRAVELLER), "First join");
                moveTo(traveller, server.overworld(), TRAVELLER_SPOT);
            }
            helper.runAfterDelay(10, helper::succeed);
        }

        /** A folder that sits next to the islands but isn't one. */
        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 200)
        public static void prepareStrayFolderNextToTheIslands(GameTestHelper helper) throws IOException {
            Path stray = islandsFolder(helper.getLevel().getServer()).resolve(STRAY_FOLDER);
            Files.createDirectories(stray);
            Files.writeString(stray.resolve(STRAY_FILE), "not an island");
            helper.succeed();
        }
    }

    /** Second process, same world folder: everyone is where they logged out and nothing was rebuilt. */
    @PrefixGameTestTemplate(false)
    public static final class Verify {

        private Verify() {
        }

        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 400)
        public static void ownerComesBackToTheirIslandAfterRestart(GameTestHelper helper) {
            MinecraftServer server = helper.getLevel().getServer();
            try (TestLogin login = TestLogin.logIn(server, "RestartOwner", OWNER)) {
                ServerPlayer owner = login.player();
                requireAt(owner, IslandIds.dimensionKey(OWNER), OWNER_SPOT);
                ServerLevel island = owner.serverLevel();
                if (!island.getBlockState(MARKER).is(Blocks.GOLD_BLOCK)) {
                    throw new GameTestAssertException("The block the owner placed is gone, found " + island.getBlockState(MARKER));
                }
                requireBlock(island, DUG_OUT, false);
                requireBlock(island, IslandGenerator.ORIGIN, true);
            }
            helper.runAfterDelay(10, helper::succeed);
        }

        /** The visitor logs in alone, so nothing but the restart itself can have opened the host's island. */
        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 400)
        public static void visitorComesBackToTheHostsIslandAfterRestart(GameTestHelper helper) {
            MinecraftServer server = helper.getLevel().getServer();
            try (TestLogin login = TestLogin.logIn(server, "RestartVisitor", VISITOR)) {
                ServerPlayer visitor = login.player();
                requireAt(visitor, IslandIds.dimensionKey(HOST), VISITOR_SPOT);
                requireMode(visitor, GameType.ADVENTURE, "Back on the host's island after the restart");
                moveTo(visitor, server.overworld(), TRAVELLER_SPOT);
                PlayerEventHandler.onPlayerTickPost(new PlayerTickEvent.Post(visitor));
                requireMode(visitor, GameType.SURVIVAL, "After leaving the host's island");
            }
            helper.runAfterDelay(10, helper::succeed);
        }

        /** The control: this one never depended on an island being open. */
        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 400)
        public static void travellerStaysInTheOverworldAfterRestart(GameTestHelper helper) {
            MinecraftServer server = helper.getLevel().getServer();
            try (TestLogin login = TestLogin.logIn(server, "RestartTraveler", TRAVELLER)) {
                requireAt(login.player(), Level.OVERWORLD, TRAVELLER_SPOT);
            }
            helper.runAfterDelay(10, helper::succeed);
        }

        @GameTest(templateNamespace = NAMESPACE, template = "empty", timeoutTicks = 200)
        public static void strayFolderIsLeftAloneAfterRestart(GameTestHelper helper) throws IOException {
            Path file = islandsFolder(helper.getLevel().getServer()).resolve(STRAY_FOLDER).resolve(STRAY_FILE);
            if (!Files.isRegularFile(file) || !Files.readString(file).equals("not an island")) {
                throw new GameTestAssertException("A folder that isn't an island was changed: " + file);
            }
            helper.succeed();
        }
    }

    private static Path islandsFolder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("dimensions").resolve("personalend");
    }

    /** Guards the check itself: leftovers from an earlier run would make the second process pass for nothing. */
    private static void requireFreshWorld(MinecraftServer server, UUID player) {
        Path island = islandsFolder(server).resolve(IslandIds.dimensionKey(player).location().getPath());
        if (Files.exists(island)) {
            throw new GameTestAssertException("The throwaway world was not fresh, it already has " + island);
        }
    }

    private static void moveTo(ServerPlayer player, ServerLevel level, Vec3 pos) {
        player.teleportTo(level, pos.x, pos.y, pos.z, 0.0F, 0.0F);
        requireAt(player, level.dimension(), pos);
    }

    private static void requireAt(ServerPlayer player, ResourceKey<Level> dimension, Vec3 pos) {
        requireDimension(player, dimension, "Expected at " + pos);
        if (player.position().distanceTo(pos) > 0.01) {
            throw new GameTestAssertException(player.getScoreboardName() + " is at " + player.position() + " in "
                    + dimension.location() + ", expected " + pos);
        }
    }

    private static void requireDimension(ServerPlayer player, ResourceKey<Level> dimension, String when) {
        if (!player.level().dimension().equals(dimension)) {
            throw new GameTestAssertException(when + ": " + player.getScoreboardName() + " is in "
                    + player.level().dimension().location() + " at " + player.position() + ", expected " + dimension.location());
        }
    }

    private static void requireMode(ServerPlayer player, GameType mode, String when) {
        GameType actual = player.gameMode.getGameModeForPlayer();
        if (actual != mode) {
            throw new GameTestAssertException(when + ": " + player.getScoreboardName() + " is in " + actual.getName()
                    + " mode, expected " + mode.getName());
        }
    }

    private static void requireBlock(ServerLevel island, BlockPos pos, boolean endStone) {
        boolean found = island.getBlockState(pos).is(Blocks.END_STONE);
        if (found != endStone) {
            throw new GameTestAssertException("Expected " + (endStone ? "end stone" : "the dug out hole") + " at " + pos
                    + ", found " + island.getBlockState(pos));
        }
    }
}
