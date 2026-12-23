package com.brooswit.personalendislands;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Deterministic one-dimension-per-player naming: {@code personalend:island_<uuid-no-dashes>}.
 * No registry/SavedData is needed to track who owns which dimension -- the
 * owner is recoverable directly from the dimension id.
 */
public final class IslandIds {

    private static final String NAMESPACE = "personalend";
    private static final String PREFIX = "island_";
    private static final Pattern FOLDER_NAME = Pattern.compile(PREFIX + "[0-9a-f]{32}");

    private IslandIds() {
    }

    public static ResourceKey<Level> dimensionKey(UUID playerId) {
        ResourceLocation location = ResourceLocation.fromNamespaceAndPath(NAMESPACE, PREFIX + playerId.toString().replace("-", ""));
        return ResourceKey.create(Registries.DIMENSION, location);
    }

    public static boolean isIslandDimension(ResourceKey<Level> key) {
        ResourceLocation location = key.location();
        return NAMESPACE.equals(location.getNamespace()) && location.getPath().startsWith(PREFIX);
    }

    /** Only valid when {@link #isIslandDimension(ResourceKey)} is true. */
    public static UUID ownerOf(ResourceKey<Level> key) {
        return ownerOfPath(key.location().getPath());
    }

    /** Where the game saves island dimensions: one folder per island. */
    public static Path islandsFolder(Path worldFolder) {
        return worldFolder.resolve("dimensions").resolve(NAMESPACE);
    }

    /**
     * The owner of the island saved in a folder with this name, or nothing
     * when the name isn't exactly one that {@link #dimensionKey(UUID)} makes.
     */
    public static Optional<UUID> ownerOfFolder(String folderName) {
        return FOLDER_NAME.matcher(folderName).matches() ? Optional.of(ownerOfPath(folderName)) : Optional.empty();
    }

    private static UUID ownerOfPath(String path) {
        String hex = path.substring(PREFIX.length());
        String dashed = hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16)
                + "-" + hex.substring(16, 20) + "-" + hex.substring(20, 32);
        return UUID.fromString(dashed);
    }
}
