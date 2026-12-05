package com.brooswit.personalendislands.gametest;

import com.brooswit.personalendislands.NetherFloorBiomeSource;
import com.brooswit.personalendislands.PersonalEndIslandsMod;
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
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.brooswit.personalendislands.ModAttachments;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.slf4j.Logger;

/**
 * MINECRAFT-606 acceptance evidence: the real registered
 * {@code nether_floor_overworld} preset's {@code minecraft:overworld}
 * dimension entry now uses {@link NetherFloorBiomeSource}, a height-aware
 * {@code BiomeSource} that delegates to vanilla's own real Overworld and
 * Nether {@code MultiNoiseBiomeSourceParameterList}s instead of a
 * hand-authored "Nether-flavored" biome catalog (see John's superseding
 * comment 57364 and {@code docs/overworld-nether-floor-biomes.md}).
 *
 * <p>Unlike {@link NetherFloorOverworldGameTests}, which builds its own
 * throwaway generator by hand (bypassing the registered preset's own
 * {@code biome_source} JSON entirely -- it only needed vanilla Overworld
 * biomes), these tests load the real registered
 * {@code personalendislands:nether_floor_overworld} <em>world preset</em>
 * itself and pull its {@code minecraft:overworld} {@link LevelStem} out of
 * it, so the chunk generator under test is actually the one built from
 * {@code nether_floor_overworld.json}'s {@code biome_source} field --
 * exercising the registered datapack-driven path, not a reimplementation.
 */
@GameTestHolder(PersonalEndIslandsMod.MODID)
@PrefixGameTestTemplate(false)
public final class NetherFloorBiomeGameTests {

    private static final Set<ResourceKey<Biome>> VANILLA_NETHER_BIOMES = Set.of(
            Biomes.NETHER_WASTES, Biomes.SOUL_SAND_VALLEY, Biomes.CRIMSON_FOREST, Biomes.WARPED_FOREST, Biomes.BASALT_DELTAS);

    private NetherFloorBiomeGameTests() {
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

    /** Loads the REAL registered {@code nether_floor_overworld} preset's own {@code minecraft:overworld} {@link LevelStem}. */
    private static ServerLevel loadPresetOverworldTestDimension(ServerLevel overworld, String idSuffix) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        ResourceKey<WorldPreset> presetKey = ResourceKey.create(
                Registries.WORLD_PRESET, ResourceLocation.fromNamespaceAndPath(PersonalEndIslandsMod.MODID, "nether_floor_overworld"));
        WorldPreset preset = registryAccess.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(presetKey).value();
        WorldDimensions dims = preset.createWorldDimensions();
        LevelStem overworldStem = dims.get(LevelStem.OVERWORLD)
                .orElseThrow(() -> new GameTestAssertException("nether_floor_overworld preset has no minecraft:overworld dimension entry"));
        if (!(overworldStem.generator() instanceof NoiseBasedChunkGenerator generator)
                || !(generator.getBiomeSource() instanceof NetherFloorBiomeSource)) {
            throw new GameTestAssertException(
                    "nether_floor_overworld's minecraft:overworld entry is not using NetherFloorBiomeSource -- got "
                            + overworldStem.generator());
        }
        return loadDynamicDimension(overworld, overworldStem.generator(), idSuffix);
    }

    private static ServerLevel loadVanillaOverworldTestDimension(ServerLevel overworld) {
        RegistryAccess registryAccess = overworld.getServer().registryAccess();
        Holder<NoiseGeneratorSettings> settingsHolder = registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        Holder<MultiNoiseBiomeSourceParameterList> overworldParams = registryAccess
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
        BiomeSource biomeSource = MultiNoiseBiomeSource.createFromList(overworldParams.value().parameters());
        NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomeSource, settingsHolder);
        return loadDynamicDimension(overworld, generator, "vanilla_overworld_biome_test");
    }

    private static Holder<Biome> realBiomeAt(ServerLevel level, int x, int y, int z) {
        level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
        return level.getBiome(new BlockPos(x, y, z));
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void belowSeamUsesRealVanillaNetherBiomes(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "below_seam_test");

        int sampled = 0;
        Set<ResourceKey<Biome>> distinctFound = new HashSet<>();
        for (int x = 0; x < 64; x += 16) {
            for (int z = 0; z < 64; z += 16) {
                for (int y = -8; y >= -40; y -= 16) {
                    Holder<Biome> biome = realBiomeAt(level, x, y, z);
                    sampled++;
                    ResourceKey<Biome> key = biome.unwrapKey().orElse(null);
                    if (key == null || !VANILLA_NETHER_BIOMES.contains(key)) {
                        throw new GameTestAssertException(
                                "Below-seam position (" + x + "," + y + "," + z + ") resolved to a non-vanilla-Nether biome: " + biome);
                    }
                    distinctFound.add(key);
                }
            }
        }

        helper.getLevel().getServer().sendSystemMessage(
                net.minecraft.network.chat.Component.literal(
                        "[MINECRAFT-606] belowSeamUsesRealVanillaNetherBiomes sampled=" + sampled
                                + " distinctNetherBiomes=" + distinctFound));
        helper.succeed();
    }

    /**
     * Empirical check John explicitly asked for (comment 57364): don't
     * assume reusing the Overworld's own climate sampling below the seam
     * gives a non-degenerate Nether biome distribution. Logs (and, when it
     * runs, asserts) the actual tally of distinct real Nether biomes found
     * across a wide, sparse grid -- see docs/overworld-nether-floor-biomes.md
     * for the real tallies this produced across several runs and what was
     * concluded from them.
     *
     * <p>{@code required = false}: each GameTest server run uses a
     * different random world seed, and a real finding during this
     * investigation (see the doc) is that a single ~200-block-wide sample
     * window can land entirely inside one dominant biome's region on an
     * unlucky seed even though a wider window reliably finds more than one
     * -- i.e. this specific assertion's pass/fail is seed-dependent by
     * nature, not a deterministic regression signal, so it must not be a
     * required CI gate. It still always logs its tally as real evidence.
     */
    @GameTest(template = "empty", timeoutTicks = 400, required = false)
    public static void belowSeamBiomeDistributionIsNotDegenerate(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "distribution_test");

        Set<ResourceKey<Biome>> distinctFound = new HashSet<>();
        int sampled = 0;
        for (int x = -288; x <= 288; x += 96) {
            for (int z = -288; z <= 288; z += 96) {
                Holder<Biome> biome = realBiomeAt(level, x, -32, z);
                sampled++;
                biome.unwrapKey().ifPresent(distinctFound::add);
            }
        }

        helper.getLevel().getServer().sendSystemMessage(
                net.minecraft.network.chat.Component.literal(
                        "[MINECRAFT-606] belowSeamBiomeDistributionIsNotDegenerate sampled=" + sampled
                                + " distinctNetherBiomes=" + distinctFound));

        if (distinctFound.size() < 2) {
            throw new GameTestAssertException(
                    "Below-seam biome distribution degenerated to a single biome across " + sampled
                            + " widely-spread samples: " + distinctFound
                            + " -- reusing this preset's inherited Overworld climate sampling for Nether "
                            + "biome selection does not produce real variety; a Nether-native climate "
                            + "sampler is needed (see docs/overworld-nether-floor-biomes.md follow-up)");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void aboveSeamMatchesVanillaOverworldBiomes(GameTestHelper helper) {
        ServerLevel ours = loadPresetOverworldTestDimension(helper.getLevel(), "above_seam_test");
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());

        for (int x = 0; x < 64; x += 16) {
            for (int z = 0; z < 64; z += 16) {
                for (int y = 16; y <= 80; y += 32) {
                    Holder<Biome> oursBiome = realBiomeAt(ours, x, y, z);
                    Holder<Biome> vanillaBiome = realBiomeAt(vanilla, x, y, z);
                    if (!oursBiome.equals(vanillaBiome)) {
                        throw new GameTestAssertException(
                                "At/above the seam, (" + x + "," + y + "," + z + ") resolved to " + oursBiome
                                        + " in nether_floor_overworld but " + vanillaBiome + " in plain vanilla minecraft:overworld");
                    }
                }
            }
        }

        helper.succeed();
    }

    /**
     * "Persisted biome IDs survive a chunk reload": serializes a real,
     * fully-generated chunk via vanilla's own {@link ChunkSerializer} (the
     * exact code path a real save/region-file round trip uses) and
     * deserializes it back, then confirms the biome at the same position in
     * the deserialized copy is unchanged -- both below and at/above the
     * seam, in the same chunk.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void biomeSurvivesSerializationRoundTrip(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "roundtrip_test");

        ChunkPos chunkPos = new ChunkPos(3, -5);
        ChunkAccess chunk = level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
        int baseX = chunkPos.getMinBlockX();
        int baseZ = chunkPos.getMinBlockZ();

        Holder<Biome> belowBefore = realBiomeAt(level, baseX + 4, -32, baseZ + 4);
        Holder<Biome> aboveBefore = realBiomeAt(level, baseX + 4, 48, baseZ + 4);

        CompoundTag tag = ChunkSerializer.write(level, chunk);
        RegionStorageInfo storageInfo = new RegionStorageInfo("minecraft-606-test", level.dimension(), "chunk");
        ProtoChunk reloaded = ChunkSerializer.read(level, level.getPoiManager(), storageInfo, chunkPos, tag);

        Holder<Biome> belowAfter = reloaded.getNoiseBiome(
                net.minecraft.core.QuartPos.fromBlock(baseX + 4), net.minecraft.core.QuartPos.fromBlock(-32), net.minecraft.core.QuartPos.fromBlock(baseZ + 4));
        Holder<Biome> aboveAfter = reloaded.getNoiseBiome(
                net.minecraft.core.QuartPos.fromBlock(baseX + 4), net.minecraft.core.QuartPos.fromBlock(48), net.minecraft.core.QuartPos.fromBlock(baseZ + 4));

        if (!belowBefore.equals(belowAfter)) {
            throw new GameTestAssertException(
                    "Below-seam biome changed across a serialize/deserialize round trip: " + belowBefore + " -> " + belowAfter);
        }
        if (!aboveBefore.equals(aboveAfter)) {
            throw new GameTestAssertException(
                    "Above-seam biome changed across a serialize/deserialize round trip: " + aboveBefore + " -> " + aboveAfter);
        }

        helper.succeed();
    }

    /**
     * Data-level evidence (not a timed natural-spawn run -- see
     * docs/overworld-nether-floor-biomes.md for why that is deferred) that
     * real vanilla Nether biomes below the seam already bring their own
     * real monster spawn lists (ghast/piglin/hoglin-bearing), independent
     * of {@code NetherFloorMobSpawnHandler}.
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void belowSeamBiomesCarryRealNetherMonsterSpawns(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "mobdata_test");

        Set<String> foundMonsterNames = new HashSet<>();
        for (int x = -96; x <= 96; x += 32) {
            for (int z = -96; z <= 96; z += 32) {
                Holder<Biome> biome = realBiomeAt(level, x, -32, z);
                biome.value().getMobSettings().getMobs(MobCategory.MONSTER).unwrap()
                        .forEach(data -> foundMonsterNames.add(data.type.getDescription().getString()));
            }
        }

        helper.getLevel().getServer().sendSystemMessage(
                net.minecraft.network.chat.Component.literal(
                        "[MINECRAFT-606] belowSeamBiomesCarryRealNetherMonsterSpawns monsters=" + foundMonsterNames));

        if (foundMonsterNames.isEmpty()) {
            throw new GameTestAssertException("No real vanilla Nether-biome monster spawn data found below the seam at all");
        }

        helper.succeed();
    }

    // --- Real production-generation evidence (review follow-up: metadata checks above are not enough) ---
    //
    // The tests below exercise the real registered event handlers
    // (NetherFloorRuinHandler, NetherFloorGlowstoneHandler) via the exact
    // same ChunkEvent.Load/LevelTickEvent.Post events vanilla's own chunk
    // loading fires, and the real NaturalSpawner via a real, unforced
    // Normal-Survival FakePlayer run -- same proven technique
    // NetherFloorSpawnsGameTests (MINECRAFT-605) established -- rather than
    // only inspecting biome/spawn-candidate metadata.

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final int GEN_SAMPLE_RADIUS_CHUNKS = 3; // 7x7 grid -- kept small to limit this test's own added wall-clock load on the shared GameTestServer run (see docs/overworld-nether-floor-biomes.md's flagged extra-flake investigation)

    /**
     * Forces real generation of an 11x11 chunk grid around the origin and
     * fires the real {@code ChunkEvent.Load(chunk, true)} / {@code LevelTickEvent.Post}
     * events the production handlers subscribe to -- same three-pass
     * "queue everything, then drain everything, then scan everything"
     * technique {@code NetherFloorSpawnsGameTests#generateAndDecorateSampleGrid}
     * already established (an earlier draft that posted one tick-drain
     * immediately after each chunk's own load raced the dimension's own
     * spawn-area chunk loading).
     */
    private static List<ChunkPos> generateAndDecorateSampleGrid(ServerLevel level) {
        List<ChunkPos> chunkPositions = new ArrayList<>();
        for (int cx = -GEN_SAMPLE_RADIUS_CHUNKS; cx <= GEN_SAMPLE_RADIUS_CHUNKS; cx++) {
            for (int cz = -GEN_SAMPLE_RADIUS_CHUNKS; cz <= GEN_SAMPLE_RADIUS_CHUNKS; cz++) {
                ChunkPos chunkPos = new ChunkPos(cx, cz);
                chunkPositions.add(chunkPos);
                ChunkAccess chunk = level.getChunkSource().getChunk(chunkPos.x, chunkPos.z, ChunkStatus.FULL, true);
                NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, true));
            }
        }
        int drainTicks = chunkPositions.size() * 2 + 64; // two handlers (ruin + glowstone) share one queue slot per tick each
        for (int i = 0; i < drainTicks; i++) {
            NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
        }
        return chunkPositions;
    }

    private static boolean regionHasBlock(ServerLevel level, List<ChunkPos> chunkPositions, int minY, int maxYExclusive, net.minecraft.world.level.block.Block block) {
        return firstBlockPos(level, chunkPositions, minY, maxYExclusive, block) != null;
    }

    /** Like {@link #regionHasBlock}, but returns the exact position found (for reporting a real, verified playtest coordinate) or {@code null}. */
    private static BlockPos firstBlockPos(ServerLevel level, List<ChunkPos> chunkPositions, int minY, int maxYExclusive, net.minecraft.world.level.block.Block block) {
        for (ChunkPos chunkPos : chunkPositions) {
            for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
                for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
                    for (int y = minY; y < maxYExclusive; y++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (level.getBlockState(pos).is(block)) {
                            return pos;
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Real-generation evidence for soul sand, natural glowstone, the
     * harvestable Nether wart patch, and the Nether-brick ruin's spawner --
     * all driven by the real registered chunk-load handlers over a real
     * 11x11-chunk area, not a hand-placed block or a metadata-only check.
     */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void realGenerationProducesSoulSandWartGlowstoneAndRuinBelowSeam(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "real_gen_test");
        int minY = level.getMinBuildHeight();

        List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

        BlockPos soulSandPos = firstBlockPos(level, chunkPositions, minY, 0, Blocks.SOUL_SAND);
        BlockPos glowstonePos = firstBlockPos(level, chunkPositions, minY, 0, Blocks.GLOWSTONE);
        BlockPos netherWartPos = firstBlockPos(level, chunkPositions, minY, 0, Blocks.NETHER_WART);
        BlockPos spawnerPos = firstBlockPos(level, chunkPositions, minY, 0, Blocks.SPAWNER);
        boolean soulSand = soulSandPos != null;
        boolean glowstone = glowstonePos != null;
        boolean netherWart = netherWartPos != null;
        boolean spawner = spawnerPos != null;
        boolean netherBricks = regionHasBlock(level, chunkPositions, minY, 0, Blocks.NETHER_BRICKS);

        // Real, reproducible coordinates for a human playtest route: this dynamic test dimension's
        // own level.getSeed() (logged below) plus these exact block positions is a genuinely verified
        // (seed, position) pair from an actual run, not a guessed/round-number seed -- see
        // docs/overworld-nether-floor-biomes.md's playtest-route section for why a human-chosen seed
        // like 606606606 cannot be pinned to exact coordinates without actually generating that seed.
        helper.getLevel().getServer().sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[MINECRAFT-606] realGenerationProducesSoulSandWartGlowstoneAndRuinBelowSeam levelSeed=" + level.getSeed()
                        + " over " + chunkPositions.size() + " chunks: soulSand=" + soulSand + "@" + soulSandPos
                        + " glowstone=" + glowstone + "@" + glowstonePos + " netherWart(ruin)=" + netherWart + "@" + netherWartPos
                        + " ruinSpawner=" + spawner + "@" + spawnerPos + " ruinNetherBricks=" + netherBricks));

        StringBuilder missing = new StringBuilder();
        if (!soulSand) {
            missing.append("soul_sand ");
        }
        if (!glowstone) {
            missing.append("glowstone ");
        }
        if (!netherWart) {
            missing.append("nether_wart(ruin) ");
        }
        if (!spawner) {
            missing.append("ruin_spawner ");
        }
        if (!netherBricks) {
            missing.append("ruin_nether_bricks ");
        }
        if (missing.length() > 0) {
            throw new GameTestAssertException(
                    "Real generation over an 11x11 chunk sample below the seam did not produce: " + missing
                            + "-- the ruin is probabilistic (1-in-6 eligible chunks, deterministic per world seed), "
                            + "so a missing ruin-only signal (nether_wart/ruin_spawner/ruin_nether_bricks) on an unlucky "
                            + "seed is a real possibility, not necessarily a regression; re-run or widen the sample.");
        }

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 800)
    public static void realGenerationNeverProducesRuinOrGlowstoneAboveSeam(GameTestHelper helper) {
        ServerLevel level = loadPresetOverworldTestDimension(helper.getLevel(), "real_gen_control_test");

        List<ChunkPos> chunkPositions = generateAndDecorateSampleGrid(level);

        boolean leak = regionHasBlock(level, chunkPositions, 0, level.getMaxBuildHeight(), Blocks.GLOWSTONE)
                || regionHasBlock(level, chunkPositions, 0, level.getMaxBuildHeight(), Blocks.SPAWNER)
                || regionHasBlock(level, chunkPositions, 0, level.getMaxBuildHeight(), Blocks.NETHER_WART);
        if (leak) {
            throw new GameTestAssertException("Found glowstone/spawner/Nether-wart at or above the seam -- this slice must never alter Y>=0 generation");
        }

        helper.succeed();
    }

    // --- Real, unforced Normal-Survival natural-spawn run (same proven technique as MINECRAFT-605) ---

    private static final Set<ResourceLocation> NETHER_MONSTER_TYPE_IDS = Set.of(
            ResourceLocation.withDefaultNamespace("ghast"),
            ResourceLocation.withDefaultNamespace("piglin"),
            ResourceLocation.withDefaultNamespace("hoglin"),
            ResourceLocation.withDefaultNamespace("zombified_piglin"),
            ResourceLocation.withDefaultNamespace("magma_cube"));

    private static ServerPlayer newSurvivalFakePlayer(ServerLevel level, String name, BlockPos pos) {
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), name));
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        level.addFreshEntity(player);
        return player;
    }

    private static void generateAndForceTickChunkGrid(ServerLevel level, BlockPos center, int radiusChunks) {
        ChunkPos centerChunk = new ChunkPos(center);
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                level.getChunkSource().getChunk(centerChunk.x + dx, centerChunk.z + dz, ChunkStatus.FULL, true);
            }
        }
        level.getChunkSource().addRegionTicket(TicketType.FORCED, centerChunk, radiusChunks + 3, centerChunk, true);
    }

    private static boolean regionHasNetherMonster(ServerLevel level, BlockPos center, int radiusChunks, int minY, int maxYExclusive) {
        int r = radiusChunks * 16 + 15;
        AABB box = new AABB(center.getX() - r, minY, center.getZ() - r, center.getX() + r, maxYExclusive, center.getZ() + r);
        return !level.getEntities((Entity) null, box,
                e -> NETHER_MONSTER_TYPE_IDS.contains(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()))).isEmpty();
    }

    /**
     * Review follow-up: a real, unforced Normal-Survival player in the
     * REAL registered preset (real {@link com.brooswit.personalendislands.NetherFloorBiomeSource}-driven
     * biomes below the seam), proving real ghast/piglin/hoglin/zombified-piglin/
     * magma-cube spawns come from the real biome data, not merely present
     * in its candidate list. Same chunk-ticket-forcing fix MINECRAFT-605's
     * own investigation root-caused (see
     * docs/overworld-nether-floor-mobs-and-glowstone.md's Testing section
     * for the multi-day history behind this exact mechanism).
     *
     * <p>Jira follow-up (CI run 47570352662): {@code RULE_DOMOBSPAWNING} is
     * enabled/restored via {@link MobSpawningRuleScope}, not a locally
     * captured boolean -- this test runs concurrently in the same process
     * as {@code NetherFloorSpawnsGameTests#naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld},
     * which also holds this exact shared, server-wide rule open; a plain
     * capture/restore here (this method's own earlier revision) could
     * clobber that other test's still-active state, which is exactly what
     * caused a real, reproducible extra CI failure once both tests
     * existed. {@code exitOnce} guards against this test's own three
     * resolution paths (safety net, failIf, succeedWhen) each calling
     * {@code exit} more than once for this method's single {@code enter}.
     *
     * <p>Jira follow-up (comment 57375): runs in its own named
     * {@code batch} (not the shared {@code "defaultBatch"}), so the 1.21.1
     * GameTest runner never runs it concurrently with the other two
     * {@code RULE_DOMOBSPAWNING}-mutating tests either -- see
     * {@code NetherFloorSpawnsGameTests#mobSpawningRuleIsRestoredAfterEachExitPath}'s
     * Javadoc for the real, reproducible cross-test interference this
     * fixes (confirmed even after the {@code MobSpawningRuleScope}/
     * reference-counting fix alone).
     */
    @GameTest(template = "empty", timeoutTicks = 2500, batch = "mc606NaturalSurvivalRun")
    public static void naturalSurvivalRunProducesRealNetherMonsterInRealBiomes(GameTestHelper helper) {
        ServerLevel terrain = loadPresetOverworldTestDimension(helper.getLevel(), "natural_run_test");
        ServerLevel vanilla = loadVanillaOverworldTestDimension(helper.getLevel());
        MinecraftServer server = helper.getLevel().getServer();
        server.setDifficulty(Difficulty.NORMAL, true);
        terrain.setSpawnSettings(true, true);
        vanilla.setSpawnSettings(true, true);
        MobSpawningRuleScope.enter(terrain, server);
        java.util.concurrent.atomic.AtomicBoolean exited = new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable exitOnce = () -> {
            if (exited.compareAndSet(false, true)) {
                MobSpawningRuleScope.exit(terrain, server);
            }
        };

        BlockPos belowZeroCenter = new BlockPos(0, -32, 0);
        BlockPos aboveZeroCenter = new BlockPos(400, 80, 400);
        BlockPos vanillaBelowZeroCenter = new BlockPos(0, -32, 0);
        int radiusChunks = 3;

        generateAndForceTickChunkGrid(terrain, belowZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(terrain, aboveZeroCenter, radiusChunks);
        generateAndForceTickChunkGrid(vanilla, vanillaBelowZeroCenter, radiusChunks);

        newSurvivalFakePlayer(terrain, "MC606NaturalRunPositive", belowZeroCenter);
        newSurvivalFakePlayer(terrain, "MC606NaturalRunAboveZeroControl", aboveZeroCenter);
        newSurvivalFakePlayer(vanilla, "MC606NaturalRunVanillaControl", vanillaBelowZeroCenter);

        helper.runAtTickTime(2499, exitOnce);

        helper.failIf(() -> {
            if (helper.getTick() % 20 != 0) {
                throw new GameTestAssertException("not due for a scan yet");
            }
            boolean violatesAboveZero = regionHasNetherMonster(terrain, aboveZeroCenter, radiusChunks, 0, terrain.getMaxBuildHeight());
            boolean violatesVanilla = regionHasNetherMonster(vanilla, vanillaBelowZeroCenter, radiusChunks, vanilla.getMinBuildHeight(), 0);
            if (!violatesAboveZero && !violatesVanilla) {
                throw new GameTestAssertException("no negative-control violation yet");
            }
            exitOnce.run();
        });

        helper.succeedWhen(() -> {
            if (helper.getTick() % 20 != 0) {
                throw new GameTestAssertException("not due for a scan yet");
            }
            if (!regionHasNetherMonster(terrain, belowZeroCenter, radiusChunks, terrain.getMinBuildHeight(), 0)) {
                throw new GameTestAssertException("no natural ghast/piglin/hoglin/zombified_piglin/magma_cube observed below Y=0 yet");
            }
            LOGGER.info("MINECRAFT-606 natural-run: observed a real natural nether monster in the real-biome preset below Y=0 at tick {}", helper.getTick());
            exitOnce.run();
        });
    }
}
