package com.brooswit.personalendislands;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MINECRAFT-615: a "no-boot" check of
 * {@link IslandMobSpawnHandler#shouldCancelSpawn} -- plain JUnit, no
 * {@code @GameTest}, no server, no {@code FinalizeSpawnEvent}/entity/
 * {@code ServerLevel} at all. {@code MobCategory} is a plain enum with no
 * static {@code BuiltInRegistries}/{@code FeatureFlags} dependency, and
 * {@link IslandIds} is already established (see {@code IslandIdsTest}) as
 * safely loadable with zero bootstrap, so this pure decision -- "cancel
 * iff the category is {@code MobCategory.MONSTER} AND the dimension is a
 * personal island" -- can be driven directly with injected values.
 *
 * <p>The category is passed directly rather than constructing a real
 * Slime/Ghast entity: referencing vanilla's own {@code EntityType}
 * constants touches {@code BuiltInRegistries} at class-load time and
 * fails outside NeoForge's modlauncher boot sequence (same limitation
 * {@code NetherFloorOverworldPresetDatapackContractTest}'s class Javadoc
 * documents for other Minecraft classes). {@link IslandMobSpawnHandler}'s
 * own class Javadoc is the authority that vanilla classifies Slime and
 * Ghast as {@code MobCategory.MONSTER} despite neither extending the
 * {@code Monster} class -- this test exercises exactly the category-based
 * check that makes that classification (not an {@code instanceof} check)
 * the thing that matters.
 *
 * <p><b>What this does NOT cover</b> (needs the real engine): whether a
 * real Slime/Ghast/other hostile entity's {@code EntityType} actually
 * reports {@code MobCategory.MONSTER} at runtime, whether
 * {@code FinalizeSpawnEvent} is actually dispatched for a spawn-egg or
 * command-placed hostile, and whether cancelling the event truly prevents
 * the entity from appearing in a real world.
 */
class IslandMobSpawnHandlerTest {

    private static ResourceKey<Level> islandDimension() {
        return IslandIds.dimensionKey(UUID.randomUUID());
    }

    @Test
    void monsterCategoryOnAPersonalIslandIsCancelled() {
        assertTrue(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.MONSTER, islandDimension()),
                "a MONSTER-category spawn on a personal island must be cancelled");
    }

    @Test
    void monsterCategoryIncludesSlimeAndGhastLikeClassificationAndIsStillCancelledOnAnIsland() {
        // Slime/Ghast are registered as MobCategory.MONSTER without
        // extending the Monster class (IslandMobSpawnHandler's own class
        // Javadoc) -- this is the exact category value their EntityType
        // reports, so exercising it here proves the island suppression
        // reaches them even though an instanceof Monster check would not.
        assertTrue(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.MONSTER, islandDimension()),
                "the category-based check must cancel a Slime/Ghast-style MONSTER-category spawn on an island");
    }

    @Test
    void monsterCategoryOnTheRealEndIsNeverCancelled() {
        assertFalse(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.MONSTER, Level.END),
                "vanilla End spawning must stay untouched -- only a personal island dimension is suppressed");
    }

    @Test
    void monsterCategoryOnTheRealOverworldOrNetherIsNeverCancelled() {
        assertFalse(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.MONSTER, Level.OVERWORLD),
                "vanilla Overworld spawning must stay untouched");
        assertFalse(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.MONSTER, Level.NETHER),
                "vanilla Nether spawning must stay untouched");
    }

    @Test
    void nonMonsterCategoryOnAnIslandIsNeverCancelled() {
        assertFalse(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.CREATURE, islandDimension()),
                "passive/neutral (non-MONSTER) categories must never be suppressed, even on an island");
        assertFalse(IslandMobSpawnHandler.shouldCancelSpawn(MobCategory.AMBIENT, islandDimension()),
                "ambient (non-MONSTER) categories must never be suppressed, even on an island");
    }
}
