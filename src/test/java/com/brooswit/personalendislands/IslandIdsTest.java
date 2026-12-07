package com.brooswit.personalendislands;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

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
 * registry state), same reasoning {@code NetherFloorSeamArithmeticTest}'s
 * class Javadoc gives for why {@code QuartPos} and
 * {@code NetherFloorOverworldPreset} are safely loadable with zero
 * bootstrap.
 *
 * <p>Previously this exact contract (every island dimension id round-trips
 * back to its owning player's UUID, and only an {@code IslandIds}-minted
 * key is ever recognized as an island) was only exercised indirectly, deep
 * inside the boot-heavy {@code IslandGameTests#twoPlayersGetSeparateIslands}
 * GameTest fixture -- which also needs a real {@code FakePlayer},
 * {@code PlayerLoggedInEvent} dispatch and dynamic-dimension creation just
 * to reach this one pure assertion. This isolates the id scheme itself.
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
}
