package com.brooswit.personalendislands;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pools.DimensionPadding;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasBinding;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;

/**
 * MINECRAFT-613: a dimension-gated wrapper around vanilla {@code
 * JigsawStructure} (a {@code final} class -- subclassing is not possible,
 * unlike {@link NetherFloorRuinedPortalNetherStructure}'s direct subclass
 * of {@code RuinedPortalStructure}). Per Jira comment 57569 ("verify the
 * new starts cannot run in the real Nether, it shares the same biomes"):
 * this structure's own {@code biomes} field reuses vanilla's real {@code
 * #minecraft:has_structure/bastion_remnant} tag (the same real Nether
 * biome holders the real Nether itself carries), so a biome check alone
 * cannot distinguish this preset from the real Nether -- the same
 * reasoning {@link NetherFloorFortressStructure} already documents.
 *
 * <p>Decodes the identical field set vanilla's own {@code
 * JigsawStructure#CODEC} does (same field names, same optional defaults),
 * constructs a private, unmodified vanilla {@link JigsawStructure} with
 * those exact fields, and delegates {@code findGenerationPoint} to it
 * after the one dimension gate -- 100% of vanilla's own jigsaw
 * placement/pool/template logic ({@code JigsawPlacement}) is reused
 * unmodified; only placement eligibility is restricted.
 */
public final class NetherFloorBastionRemnantStructure extends Structure {

    public static final MapCodec<NetherFloorBastionRemnantStructure> CODEC = RecordCodecBuilder.<NetherFloorBastionRemnantStructure>mapCodec(
                    instance -> instance.group(
                                    settingsCodec(instance),
                                    StructureTemplatePool.CODEC.fieldOf("start_pool").forGetter(s -> s.startPool),
                                    ResourceLocation.CODEC.optionalFieldOf("start_jigsaw_name").forGetter(s -> s.startJigsawName),
                                    Codec.intRange(0, 20).fieldOf("size").forGetter(s -> s.maxDepth),
                                    HeightProvider.CODEC.fieldOf("start_height").forGetter(s -> s.startHeight),
                                    Codec.BOOL.fieldOf("use_expansion_hack").forGetter(s -> s.useExpansionHack),
                                    Heightmap.Types.CODEC.optionalFieldOf("project_start_to_heightmap").forGetter(s -> s.projectStartToHeightmap),
                                    Codec.intRange(1, 128).fieldOf("max_distance_from_center").forGetter(s -> s.maxDistanceFromCenter),
                                    Codec.list(PoolAliasBinding.CODEC).optionalFieldOf("pool_aliases", List.of()).forGetter(s -> s.poolAliases),
                                    DimensionPadding.CODEC
                                            .optionalFieldOf("dimension_padding", JigsawStructure.DEFAULT_DIMENSION_PADDING)
                                            .forGetter(s -> s.dimensionPadding),
                                    LiquidSettings.CODEC
                                            .optionalFieldOf("liquid_settings", JigsawStructure.DEFAULT_LIQUID_SETTINGS)
                                            .forGetter(s -> s.liquidSettings))
                            .apply(instance, NetherFloorBastionRemnantStructure::new))
            .validate(NetherFloorBastionRemnantStructure::verifyRange);

    private final Holder<StructureTemplatePool> startPool;
    private final Optional<ResourceLocation> startJigsawName;
    private final int maxDepth;
    private final HeightProvider startHeight;
    private final boolean useExpansionHack;
    private final Optional<Heightmap.Types> projectStartToHeightmap;
    private final int maxDistanceFromCenter;
    private final List<PoolAliasBinding> poolAliases;
    private final DimensionPadding dimensionPadding;
    private final LiquidSettings liquidSettings;
    private final JigsawStructure delegate;

    public NetherFloorBastionRemnantStructure(
            Structure.StructureSettings settings,
            Holder<StructureTemplatePool> startPool,
            Optional<ResourceLocation> startJigsawName,
            int maxDepth,
            HeightProvider startHeight,
            boolean useExpansionHack,
            Optional<Heightmap.Types> projectStartToHeightmap,
            int maxDistanceFromCenter,
            List<PoolAliasBinding> poolAliases,
            DimensionPadding dimensionPadding,
            LiquidSettings liquidSettings) {
        super(settings);
        this.startPool = startPool;
        this.startJigsawName = startJigsawName;
        this.maxDepth = maxDepth;
        this.startHeight = startHeight;
        this.useExpansionHack = useExpansionHack;
        this.projectStartToHeightmap = projectStartToHeightmap;
        this.maxDistanceFromCenter = maxDistanceFromCenter;
        this.poolAliases = poolAliases;
        this.dimensionPadding = dimensionPadding;
        this.liquidSettings = liquidSettings;
        this.delegate = new JigsawStructure(
                settings, startPool, startJigsawName, maxDepth, startHeight, useExpansionHack,
                projectStartToHeightmap, maxDistanceFromCenter, poolAliases, dimensionPadding, liquidSettings);
    }

    private static com.mojang.serialization.DataResult<NetherFloorBastionRemnantStructure> verifyRange(NetherFloorBastionRemnantStructure structure) {
        int adaptationMargin = switch (structure.terrainAdaptation()) {
            case NONE -> 0;
            case BURY, BEARD_THIN, BEARD_BOX, ENCAPSULATE -> 12;
        };
        return structure.maxDistanceFromCenter + adaptationMargin > 128
                ? com.mojang.serialization.DataResult.error(() -> "Structure size including terrain adaptation must not exceed 128")
                : com.mojang.serialization.DataResult.success(structure);
    }

    @Override
    public Optional<Structure.GenerationStub> findGenerationPoint(Structure.GenerationContext context) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator generator)
                || !generator.stable(NetherFloorOverworldPreset.SETTINGS_KEY)) {
            return Optional.empty();
        }
        return delegate.findGenerationPoint(context);
    }

    @Override
    public StructureType<?> type() {
        return ModStructureTypes.NETHER_FLOOR_BASTION_REMNANT.get();
    }
}
