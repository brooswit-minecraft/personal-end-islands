package com.brooswit.personalendislands.gametest;

import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.brooswit.personalendislands.PersonalEndIslandsMod;

import java.util.UUID;

/**
 * MINECRAFT-601 acceptance evidence: loads the real registered
 * {@code personalendislands:nether_floor_overworld} noise settings into an
 * actual, throwaway dynamic dimension and forces real chunk generation
 * (noise + surface rules + carvers, not just raw density sampling) -- this
 * exercises the registered worldgen data end to end, not a
 * re-implementation of it, and independent of whichever world type the
 * GameTest server itself was booted with.
 *
 * <p>INTEGRATION ASSUMPTION (flag before merging, see
 * docs/overworld-nether-floor-terrain.md item 1): the Y&gt;=0 branch of
 * {@code nether_floor_overworld.json}'s {@code surface_rule} is built by
 * splicing the real, extracted vanilla 1.21.1 {@code overworld.json}
 * (verified against an actual decompiled 1.21.1 client jar found in this
 * environment, not reconstructed from memory) -- see the doc for exactly
 * how it was derived and what to re-verify if the shared baseline's jar
 * differs.
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class NetherFloorOverworldGameTests {

    private NetherFloorOverworldGameTests() {
    }

    private static boolean isNetherFloorMaterial(BlockState state) {
        return state.is(Blocks.NETHERRACK) || state.is(Blocks.SOUL_SAND) || state.is(Blocks.BLACKSTONE);
    }

    /**
     * Loads a real, throwaway dynamic dimension running our actual
     * registered generator, and forces the chunk at (x>>4, z>>4) to fully
     * generate (noise + surface rules + carvers) so block queries reflect
     * real worldgen, not just raw density ({@link ChunkGenerator#getBaseColumn}
     * skips surface_rule entirely -- confirmed by this fixture initially
     * returning uniform {@code default_block} stone before this was fixed
     * to force real generation instead).
     */
    private static ServerLevel loadTerrainTestDimension(ServerLevel overworld) {
        MinecraftServer server = overworld.getServer();
        RegistryAccess registryAccess = server.registryAccess();

        ResourceKey<NoiseGeneratorSettings> settingsKey = ResourceKey.create(
                Registries.NOISE_SETTINGS, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        Holder<NoiseGeneratorSettings> settingsHolder =
                registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(settingsKey);

        Holder<MultiNoiseBiomeSourceParameterList> overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        BiomeSource biomeSource = MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());

        NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomeSource, settingsHolder);

        // A dynamic dimension needs its own DimensionType instance, same
        // pattern as PlayerEventHandler#cloneEndDimensionType.
        DimensionType overworldType = overworld.dimensionType();
        DimensionType clonedType = new DimensionType(
                overworldType.fixedTime(), overworldType.hasSkyLight(), overworldType.hasCeiling(),
                overworldType.ultraWarm(), overworldType.natural(), overworldType.coordinateScale(),
                overworldType.bedWorks(), overworldType.respawnAnchorWorks(), overworldType.minY(),
                overworldType.height(), overworldType.logicalHeight(), overworldType.infiniburn(),
                overworldType.effectsLocation(), overworldType.ambientLight(), overworldType.monsterSettings()
        );

        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                PersonalEndIslandsMod.MODID, "terrain_test_" + UUID.randomUUID().toString().replace("-", ""));
        ServerLevel level = DynamicDimensionRegistry.from(server).loadDynamicDimension(id, generator, clonedType);
        if (level == null) {
            throw new GameTestAssertException("Could not create a throwaway dynamic dimension for " + id);
        }
        return level;
    }

    private static BlockState realBlockAt(ServerLevel level, int x, int y, int z) {
        ChunkPos chunkPos = new ChunkPos(x >> 4, z >> 4);
        level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
        return level.getBlockState(new BlockPos(x, y, z));
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void belowZeroIsNetherFloorAboveZeroStaysVanilla(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        BlockState below = realBlockAt(level, 37, -1, -112);
        if (!isNetherFloorMaterial(below)) {
            throw new GameTestAssertException(
                    "Expected a Nether-floor material (netherrack/soul_sand/blackstone) at Y=-1, got " + below);
        }

        BlockState farBelow = realBlockAt(level, 37, -40, -112);
        if (!isNetherFloorMaterial(farBelow)) {
            throw new GameTestAssertException(
                    "Expected a Nether-floor material at Y=-40 (deep underground), got " + farBelow);
        }

        BlockState highAboveZero = realBlockAt(level, 37, 70, -112);
        if (isNetherFloorMaterial(highAboveZero)) {
            throw new GameTestAssertException(
                    "Y=70 (well above the boundary, underground stone) must preserve normal Overworld generation, got " + highAboveZero);
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void seamIsConsistentAcrossNeighboringChunks(GameTestHelper helper) {
        ServerLevel level = loadTerrainTestDimension(helper.getLevel());

        // x=15/x=16 straddles the chunk boundary (chunks are 16 blocks wide);
        // the Y>=0 boundary check keys only off world Y, so both sides of a
        // chunk seam must resolve identically at the same Y.
        BlockState leftOfSeam = realBlockAt(level, 15, -1, 200);
        BlockState rightOfSeam = realBlockAt(level, 16, -1, 200);

        if (!isNetherFloorMaterial(leftOfSeam) || !isNetherFloorMaterial(rightOfSeam)) {
            throw new GameTestAssertException(
                    "Chunk-seam columns at Y=-1 must both be Nether-floor material, got left=" + leftOfSeam + " right=" + rightOfSeam);
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void presetLeavesNetherAndEndOnVanillaSettings(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        RegistryAccess registryAccess = server.registryAccess();

        ResourceKey<WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        WorldPreset preset = registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        WorldDimensions dims = preset.createWorldDimensions();

        LevelStem netherStem = dims.get(LevelStem.NETHER)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:the_nether dimension entry"));
        LevelStem endStem = dims.get(LevelStem.END)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:the_end dimension entry"));

        if (!(netherStem.generator() instanceof NoiseBasedChunkGenerator netherGen) || !netherGen.stable(NoiseGeneratorSettings.NETHER)) {
            throw new GameTestAssertException("nether_floor_overworld's the_nether entry does not use vanilla minecraft:nether noise settings");
        }
        if (!(endStem.generator() instanceof NoiseBasedChunkGenerator endGen) || !endGen.stable(NoiseGeneratorSettings.END)) {
            throw new GameTestAssertException("nether_floor_overworld's the_end entry does not use vanilla minecraft:end noise settings");
        }

        helper.succeed();
    }
}
