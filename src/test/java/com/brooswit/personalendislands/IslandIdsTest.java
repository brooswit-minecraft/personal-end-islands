package com.brooswit.personalendislands;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-607: a "no-boot" check of {@link IslandIds}'s dimension-id
 * contract -- plain JUnit, no {@code @GameTest}, no server, no registry
 * bootstrap at all. {@code IslandIds} only builds a {@link ResourceKey}
 * from a namespace/path string and a fixed {@code Registries.DIMENSION}
 * constant (never touches {@code BuiltInRegistries} or any mutable
 * registry state), which is why this loads with zero engine bootstrap.
 *
 * <p>Previously this exact contract (every island dimension id round-trips
 * back to its owning player's UUID, and only an {@code IslandIds}-minted
 * key is ever recognized as an island) was only exercised indirectly, deep
 * inside the boot-heavy {@code IslandGameTests#twoPlayersGetSeparateIslands}
 * GameTest fixture -- which also needs a real player login and
 * dynamic-dimension creation just to reach this one pure assertion. This isolates the id scheme itself.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether a
 * dynamic dimension is actually created/loaded for a key minted this way,
 * or whether production code (e.g. {@code PlayerEventHandler}) actually
 * calls {@link IslandIds#dimensionKey(UUID)} consistently for the same
 * player across joins.
 */
class IslandIdsTest {

    @Test
    void dimensionKeyRoundTripsBackToTheSameOwnerUuid() {
        UUID owner = UUID.randomUUID();
        ResourceKey<Level> key = IslandIds.dimensionKey(owner);

        assertTrue(IslandIds.isIslandDimension(key), "a key minted by IslandIds must be recognized as an island dimension");
        assertEquals(owner, IslandIds.ownerOf(key), "ownerOf must decode back to exactly the UUID dimensionKey was minted with");
    }

    @Test
    void dimensionKeyIsDeterministicAndDistinctPerPlayer() {
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        assertEquals(IslandIds.dimensionKey(playerA), IslandIds.dimensionKey(playerA), "the same player must always mint the same island key");
        assertFalse(IslandIds.dimensionKey(playerA).equals(IslandIds.dimensionKey(playerB)), "two different players must never share an island key");
    }

    @Test
    void vanillaDimensionsAreNeverRecognizedAsIslands() {
        assertFalse(IslandIds.isIslandDimension(Level.OVERWORLD), "the real Overworld must never be treated as a personal island");
        assertFalse(IslandIds.isIslandDimension(Level.END), "the real End must never be treated as a personal island");
        assertFalse(IslandIds.isIslandDimension(Level.NETHER), "the real Nether must never be treated as a personal island");
    }

    @Test
    void anIslandFolderNameLeadsBackToItsOwner() {
        UUID owner = UUID.randomUUID();
        assertEquals(Optional.of(owner), IslandIds.ownerOfFolder(IslandIds.dimensionKey(owner).location().getPath()));
    }

    /** Server start opens a dimension for every name this accepts, so anything unusual has to be ignored. */
    @Test
    void otherFolderNamesAreNotIslands() {
        String hex = "7a0f3c521f7e4c119d0e5b1c6f0a0001";
        assertEquals(Optional.of(UUID.fromString("7a0f3c52-1f7e-4c11-9d0e-5b1c6f0a0001")), IslandIds.ownerOfFolder("island_" + hex));
        for (String name : new String[]{
                "", "island_", hex, "island_not-a-player",
                "island_" + hex.substring(1),
                "island_" + hex + "0",
                "island_" + hex.toUpperCase(),
                "Island_" + hex,
                "island_" + hex + ".bak",
                "backup_island_" + hex,
                "island_7a0f3c52-1f7e-4c11-9d0e-5b1c6f0a0001",
                "island_" + hex.replace('7', 'g'),
        }) {
            assertEquals(Optional.empty(), IslandIds.ownerOfFolder(name), "'" + name + "' must not be treated as an island");
        }
    }
}
