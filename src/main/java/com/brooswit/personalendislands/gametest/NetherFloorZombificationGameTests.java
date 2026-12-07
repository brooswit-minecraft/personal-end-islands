package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.NetherFloorOverworldPreset;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * MINECRAFT-606 follow-up (Jira comment 57372): piglin/hoglin -&gt;
 * zombified-piglin/zoglin conversion is dimension-based
 * ({@code !level().dimensionType().piglinSafe()}), not light/daylight
 * -based as an earlier report speculated. Since this preset's
 * {@code minecraft:overworld} entry is still a real, non-piglin-safe
 * Overworld dimension, a naturally spawned hoglin below Y=0 here WOULD
 * start converting after vanilla's real 300-tick delay without
 * {@code NetherFloorZombificationHandler}. These tests exercise the real
 * production conversion code path directly (repeated real
 * {@code Entity#tick()} calls on a real {@code Hoglin}, not a
 * reimplementation of vanilla's conversion timer) and confirm:
 * suppressed below the seam in this preset, but completely normal at/above
 * it in the same preset and in an ordinary vanilla {@code minecraft:overworld}
 * dimension.
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class NetherFloorZombificationGameTests {

    private NetherFloorZombificationGameTests() {
    }

    private static DimensionType cloneDimensionType(DimensionType source) {
        return new DimensionType(
                source.fixedTime(), source.hasSkyLight(), source.hasCeiling(),
                source.ultraWarm(), source.natural(), source.coordinateScale(),
                source.bedWorks(), source.respawnAnchorWorks(), source.minY(),
                source.height(), source.logicalHeight(), source.infiniburn(),
                source.effectsLocation(), source.ambientLight(), source.monsterSettings()
        );
    }

    private static ServerLevel loadDynamicDimension(ServerLevel overworld, ChunkGenerator generator, String idSuffix) {
        MinecraftServer server = overworld.getServer();
        DimensionType clonedType = cloneDimensionType(overworld.dimensionType());
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                PersonalEndIslandsMod.MODID, idSuffix + "_" + UUID.randomUUID().toString().replace("-", ""));
        ServerLevel level = DynamicDimensionRegistry.from(server).loadDynamicDimension(id, generator, clonedType);
        if (level == null) {
            throw new GameTestAssertException("Could not create a throwaway dynamic dimension for " + id);
        }
        return level;
    }

    private static ServerLevel loadPresetOverworldTestDimension(ServerLevel overworld, String idSuffix) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        ResourceKey<WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        WorldPreset preset = registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        WorldDimensions dims = preset.createWorldDimensions();
        LevelStem overworldStem = dims.get(LevelStem.OVERWORLD)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:overworld dimension entry"));
        return loadDynamicDimension(overworld, overworldStem.generator(), idSuffix);
    }

    private static ServerLevel loadVanillaOverworldTestDimension(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        Holder<NoiseGeneratorSettings> settingsHolder = registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        var overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        var biomeSource = net.minecraft.world.level.biome.MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());
        var generator = new net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator(biomeSource, settingsHolder);
        return loadDynamicDimension(overworld, generator, "zombification_vanilla_test");
    }

    private static Hoglin spawnAdultHoglin(ServerLevel level, BlockPos pos) {
        level.getChunkSource().getChunk(pos.getX() >> 4, pos.getZ() >> 4, ChunkStatus.FULL, true);
        Hoglin hoglin = EntityType.HOGLIN.create(level);
        if (hoglin == null) {
            throw new GameTestAssertException("Could not create a Hoglin");
        }
        hoglin.setBaby(false);
        hoglin.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        level.addFreshEntity(hoglin);
        return hoglin;
    }

    /** More than vanilla's real 300-tick CONVERSION_TIME, driven directly via real {@code Entity#tick()} calls -- not a reimplementation of the timer. */
    private static void tickRepeatedly(net.minecraft.world.entity.Entity entity, int ticks) {
        for (int i = 0; i < ticks; i++) {
            entity.tick();
        }
    }

    /**
     * MINECRAFT-612: a fixed (0,-20,0) probe assumed the old fixed +/-6
     * seam amplitude, where Y=-20 was guaranteed below ANY column's seam.
     * The default bounds now span the full (-64, 0) range, so column
     * (0,0)'s own seam can sit anywhere in it -- find a column with real
     * below-seam room instead of assuming a fixed probe stays valid
     * everywhere.
     */
    private static BlockPos findRobustBelowSeamProbe(ServerLevel level, int marginBelowSeam) {
        int minY = level.getMinBuildHeight();
        for (int x = 0; x < 512; x += 16) {
            for (int z = 0; z < 512; z += 16) {
                double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
                int y = (int) Math.floor(seam) - marginBelowSeam;
                if (y >= minY + 4) {
                    return new BlockPos(x, y, z);
                }
            }
        }
        throw new GameTestAssertException(
                "No column found with at least " + marginBelowSeam + " blocks of below-seam room in a 512x512 sample");
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void hoglinBelowSeamDoesNotConvertButDoesAboveAndInVanillaOverworld(GameTestHelper helper) {
        ServerLevel preset = loadPresetOverworldTestDimension(helper.getLevel(), "zombification_preset_test");
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        try {
            BlockPos belowSeamProbe = findRobustBelowSeamProbe(preset, 20);
            if (!NetherFloorOverworldPreset.isActiveBelowZero(preset, belowSeamProbe.getX(), belowSeamProbe.getY(), belowSeamProbe.getZ())) {
                throw new GameTestAssertException("Test setup invalid: " + belowSeamProbe + " is not reported as below the seam in the preset test dimension");
            }

            Hoglin belowSeam = spawnAdultHoglin(preset, belowSeamProbe);
            Hoglin aboveSeam = spawnAdultHoglin(preset, new BlockPos(0, 80, 0));
            Hoglin vanillaOverworld = spawnAdultHoglin(vanilla, new BlockPos(0, 80, 0));

            tickRepeatedly(belowSeam, 320);
            tickRepeatedly(aboveSeam, 320);
            tickRepeatedly(vanillaOverworld, 320);

            if (belowSeam.isRemoved()) {
                throw new GameTestAssertException(
                        "A hoglin below Y=0 in the nether_floor_overworld preset converted to a Zoglin after 320 ticks -- "
                                + "NetherFloorZombificationHandler must suppress this below the seam");
            }
            if (!aboveSeam.isRemoved()) {
                throw new GameTestAssertException(
                        "A hoglin at Y=80 (above the seam) in the SAME preset did not convert after 320 ticks -- "
                                + "the zombification suppression must not leak above the seam");
            }
            if (!vanillaOverworld.isRemoved()) {
                throw new GameTestAssertException(
                        "A hoglin in a normal minecraft:overworld generator did not convert after 320 ticks -- "
                                + "ordinary Overworld worlds must be completely unaffected by this slice");
            }
        } finally {
            // Unload deferred a few real ticks -- see NetherFloorSpawnsGameTests#succeedAfterUnload's
            // Javadoc for the real POI/SectionStorage deadlock (comment 57385) unloading in the
            // same tick as this test's own chunk-generation/entity work could otherwise cause.
        }

        MinecraftServer server = helper.getLevel().getServer();
        helper.runAtTickTime(helper.getTick() + 5, () -> {
            DynamicDimensionRegistry.from(server).unloadDynamicDimension(
                    preset.dimension().location(), dev.galacticraft.dynamicdimensions.api.PlayerRemover.DEFAULT);
            DynamicDimensionRegistry.from(server).unloadDynamicDimension(
                    vanilla.dimension().location(), dev.galacticraft.dynamicdimensions.api.PlayerRemover.DEFAULT);
            helper.succeed();
        });
    }
}
