package com.brooswit.personalendislands;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * Deterministic one-dimension-per-player naming: {@code personalend:island_<uuid-no-dashes>}.
 * No registry/SavedData is needed to track who owns which dimension -- the
 * owner is recoverable directly from the dimension id.
 */
public final class IslandIds {

    private static final String NAMESPACE = "personalend";
    private static final String PREFIX = "island_";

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
        String hex = key.location().getPath().substring(PREFIX.length());
        String dashed = hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16)
                + "-" + hex.substring(16, 20) + "-" + hex.substring(20, 32);
        return UUID.fromString(dashed);
    }
}
