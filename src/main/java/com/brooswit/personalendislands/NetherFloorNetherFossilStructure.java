package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.structures.NetherFossilPieces;

/**
 * MINECRAFT-613: a preset-local repositioning of vanilla
 * {@code NetherFossilStructure}. Per Jira comment 57567: vanilla's own
 * {@code findGenerationPoint} descends its sampled {@code height} down to
 * {@code chunkGenerator().getSeaLevel()} looking for a floor, and returns
 * empty immediately if the sample is already at or below sea level --
 * {@code this.height}'s own JSON range is not sea-level-aware, so lowering
 * only the sampled height (what a plain preset-local structure JSON clone
 * would do) is not sufficient: sea level in this preset is still 63
 * (unchanged, {@code nether_floor_overworld.json}'s {@code sea_level}),
 * while the real Nether biomes this preset adds only exist below the
 * fluctuating seam ({@link NetherFloorOverworldPreset}, default Y=-64..0)
 * -- entirely below sea level. Vanilla's hardcoded "stop at sea level"
 * floor is the one line this class changes, replacing it with
 * {@link #SEARCH_FLOOR_Y}, a fixed Y comfortably below this preset's
 * default seam range; everything else (the floor-detection loop, {@link
 * NetherFossilPieces#addPieces}, the vanilla fossil templates) is reused
 * unmodified. {@code height} is still the configurable JSON field vanilla
 * declares; this preset's own structure JSON
 * ({@code nether_floor_nether_fossil.json}) supplies a range that samples
 * above {@link #SEARCH_FLOOR_Y} so the descending search actually has room
 * to run.
 *
 * <p><b>Dimension gate (review follow-up, Jira comment 57569 -- "verify
 * the new starts cannot run in the real Nether, it shares the same
 * biomes"):</b> see {@link NetherFloorFortressStructure}'s identical gate
 * for why a biome-tag check alone cannot distinguish this preset from the
 * real Nether.
 */
public final class NetherFloorNetherFossilStructure extends Structure {

    /** Replaces vanilla's {@code chunkGenerator().getSeaLevel()} floor. */
    private static final int SEARCH_FLOOR_Y = -62;

    public static final MapCodec<NetherFloorNetherFossilStructure> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(settingsCodec(instance), HeightProvider.CODEC.fieldOf("height").forGetter(s -> s.height))
                    .apply(instance, NetherFloorNetherFossilStructure::new));

    public final HeightProvider height;

    public NetherFloorNetherFossilStructure(Structure.StructureSettings settings, HeightProvider height) {
        super(settings);
        this.height = height;
    }

    @Override
    public Optional<Structure.GenerationStub> findGenerationPoint(Structure.GenerationContext context) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator generator)
                || !generator.stable(NetherFloorOverworldPreset.SETTINGS_KEY)) {
            return Optional.empty();
        }
        WorldgenRandom random = context.random();
        int x = context.chunkPos().getMinBlockX() + random.nextInt(16);
        int z = context.chunkPos().getMinBlockZ() + random.nextInt(16);
        int floor = SEARCH_FLOOR_Y;
        WorldGenerationContext genContext = new WorldGenerationContext(context.chunkGenerator(), context.heightAccessor());
        int y = this.height.sample(random, genContext);
        NoiseColumn column = context.chunkGenerator().getBaseColumn(x, z, context.heightAccessor(), context.randomState());
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos(x, y, z);

        while (y > floor) {
            BlockState state = column.getBlock(y);
            BlockState below = column.getBlock(--y);
            if (state.isAir() && (below.is(Blocks.SOUL_SAND) || below.isFaceSturdy(EmptyBlockGetter.INSTANCE, mutablePos.setY(y), net.minecraft.core.Direction.UP))) {
                break;
            }
        }

        if (y <= floor) {
            return Optional.empty();
        }

        BlockPos blockPos = new BlockPos(x, y, z);
        return Optional.of(new Structure.GenerationStub(
                blockPos, builder -> NetherFossilPieces.addPieces(context.structureTemplateManager(), builder, random, blockPos)));
    }

    @Override
    public StructureType<?> type() {
        return ModStructureTypes.NETHER_FLOOR_NETHER_FOSSIL.get();
    }
}
