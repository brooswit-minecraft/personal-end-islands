package com.brooswit.personalendislands;

import com.mojang.logging.LogUtils;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import dev.galacticraft.dynamicdimensions.api.event.DynamicDimensionLoadCallback;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Opens every island that already exists in the world while the server
 * starts.
 *
 * <p>This has to happen before anybody logs in. The game picks the dimension
 * a returning player was saved in before it fires {@code PlayerLoggedInEvent},
 * and puts them in the Overworld, at their island coordinates, when that
 * dimension isn't open. Opening the island from the login event is too late
 * for its owner, and never happens at all for a visitor whose host is away.
 * It is also too late for the client, which learns the dimension types of a
 * server while it connects.
 *
 * <p>Nothing here generates, changes or deletes terrain. An island is one
 * more open dimension with no chunks loaded until somebody is on it.
 */
public final class IslandLoader {

    private static final Logger LOGGER = LogUtils.getLogger();

    private IslandLoader() {
    }

    /** A {@link DynamicDimensionLoadCallback}: runs once per server start, after the world's own dimensions are open. */
    public static void openExistingIslands(MinecraftServer server, DynamicDimensionLoadCallback.DynamicDimensionLoader loader) {
        List<UUID> owners = findIslandOwners(IslandIds.islandsFolder(server.getWorldPath(LevelResource.ROOT)));
        if (owners.isEmpty()) {
            return;
        }
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        if (vanillaEnd == null) {
            LOGGER.warn("This world has no End, so {} existing islands stay closed", owners.size());
            return;
        }

        int opened = 0;
        for (UUID owner : owners) {
            ResourceLocation id = IslandIds.dimensionKey(owner).location();
            // The loader doesn't check this itself, and throws on an id that is taken.
            if (!DynamicDimensionRegistry.from(server).canCreateDimension(id)) {
                LOGGER.warn("Island {} is already open, leaving it as it is", id);
                continue;
            }
            try {
                loader.loadDynamicDimension(id, vanillaEnd.getChunkSource().getGenerator(),
                        PlayerEventHandler.cloneEndDimensionType(vanillaEnd.dimensionType()));
                opened++;
            } catch (RuntimeException e) {
                // One island that won't open must not keep the server, or the other islands, down.
                LOGGER.error("Could not open island {}", id, e);
            }
        }
        LOGGER.info("Opened {} of {} existing islands", opened, owners.size());
    }

    /** The owners of the islands saved in this folder. Anything that isn't exactly an island folder is ignored. */
    static List<UUID> findIslandOwners(Path islandsFolder) {
        if (!Files.isDirectory(islandsFolder)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(islandsFolder)) {
            return entries
                    .filter(Files::isDirectory)
                    .map(entry -> IslandIds.ownerOfFolder(entry.getFileName().toString()))
                    .flatMap(Optional::stream)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            LOGGER.error("Could not list the existing islands in {}", islandsFolder, e);
            return List.of();
        }
    }
}
