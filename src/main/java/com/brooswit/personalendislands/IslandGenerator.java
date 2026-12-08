package com.brooswit.personalendislands;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.EndPodiumFeature;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.phys.Vec3;

/**
 * Deterministic, idempotent block placement for a personal island: a flat
 * platform plus the real vanilla End-exit-fountain structure (the bedrock
 * podium + active starfield portal that appears after the dragon dies),
 * placed directly via {@link EndPodiumFeature} rather than anything
 * hand-built. Its interior IS real {@code END_PORTAL} blocks -- vanilla's
 * own teleport handling for those is intercepted in
 * {@link PlayerEventHandler#onTravelToDimension}, so this never falls
 * through to vanilla End travel/credits despite looking identical.
 */
public final class IslandGenerator {

    public static final BlockPos ORIGIN = new BlockPos(0, 64, 0);
    public static final int PLATFORM_RADIUS = 12;
    public static final BlockPos EXIT_FOUNTAIN_LOCATION = ORIGIN.offset(5, 1, 0);

    private IslandGenerator() {
    }

    /** The one spawn point used by first join, death respawn, and every Tomb/Scroll arrival onto this island. */
    public static Vec3 spawnPos() {
        return Vec3.atBottomCenterOf(ORIGIN.above(1));
    }

    public static void generate(ServerLevel islandLevel, BlockPos origin) {
        buildPlatform(islandLevel, origin);
        buildExitFountain(islandLevel);
    }

    private static void buildPlatform(ServerLevel level, BlockPos origin) {
        BlockState endStone = Blocks.END_STONE.defaultBlockState();
        int r = PLATFORM_RADIUS;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz <= r * r) {
                    level.setBlock(origin.offset(dx, 0, dz), endStone, 3);
                }
            }
        }
    }

    /** Same feature, same call shape vanilla's own EndDragonFight#spawnExitPortal uses, just always active. */
    private static void buildExitFountain(ServerLevel level) {
        new EndPodiumFeature(true).place(
                FeatureConfiguration.NONE, level, level.getChunkSource().getGenerator(), RandomSource.create(), EXIT_FOUNTAIN_LOCATION
        );
    }
}
