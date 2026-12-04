package com.brooswit.personalendislands;

import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

/**
 * Suppresses hostile mobs on personal islands only -- vanilla End/Overworld/
 * Nether spawning, global difficulty, and passive/neutral mobs are untouched.
 * Checks the entity type's {@link MobCategory#MONSTER}, not an
 * {@code instanceof Monster} class check: Ghast and Slime are registered as
 * {@code MobCategory.MONSTER} (vanilla's own hostile classification, the
 * same one {@code NaturalSpawner} uses for its hostile spawn cap) without
 * actually extending the {@code Monster} class, so an {@code instanceof}
 * check would have missed them.
 *
 * <p>No exemption by spawn type -- every hostile spawn on an island is
 * blocked, spawn egg or command included. {@link FinalizeSpawnEvent} never
 * sees an entity that is placed directly without going through
 * {@code Mob#finalizeSpawn} at all -- notably one already present in saved
 * chunk data when a dimension loads (not a spawn, a load) -- so a hostile
 * that existed before this suppression shipped, or that reaches the island
 * through a path this mod doesn't otherwise control, is not retroactively
 * removed by this handler.
 */
public final class IslandMobSpawnHandler {

    private IslandMobSpawnHandler() {
    }

    @SubscribeEvent
    public static void onFinalizeMobSpawn(FinalizeSpawnEvent event) {
        if (event.getEntity().getType().getCategory() != MobCategory.MONSTER) {
            return;
        }
        if (!IslandIds.isIslandDimension(event.getLevel().getLevel().dimension())) {
            return;
        }
        event.setSpawnCancelled(true);
    }
}
