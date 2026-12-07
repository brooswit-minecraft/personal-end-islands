package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.NetherFortressPieces;

/**
 * MINECRAFT-613: a preset-local repositioning of vanilla
 * {@code NetherFortressStructure} -- per the javadoc that handler already
 * carried (see the removed {@code NetherFloorRuinHandler}), the real
 * vanilla fortress hardcodes its generation-point biome check at a fixed
 * Y=64 and shifts every piece into a hardcoded Y=48-70 window
 * ({@code NetherFortressStructure#findGenerationPoint}/{@code
 * generatePieces}), independent of the biome actually present there. In
 * this preset, real Nether biomes only exist below the fluctuating seam
 * ({@link NetherFloorOverworldPreset}, default Y=-64..0), so the vanilla
 * class's fixed Y=64 check always lands in ordinary Overworld biome and
 * the fortress can never start.
 *
 * <p>This class is the smallest adjustment that still generates a real
 * fortress: it reuses 100% of vanilla's own piece/jigsaw generation code
 * ({@link NetherFortressPieces}, unmodified), the same way vanilla's own
 * {@code NetherFortressStructure} does, and only repositions the two
 * hardcoded Y constants ({@link #GENERATION_Y} replacing the vanilla
 * class's {@code 64}, {@link #LOWER_BOUND_Y}/{@link #UPPER_BOUND_Y}
 * replacing its {@code 48}/{@code 70}) into a fixed band that sits inside
 * this preset's default seam range. This is a fixed reference height, not
 * a per-column search like {@code NetherFloorOverworldPreset#seamHeight}
 * -- vanilla's own structure-biome check (@code Structure#isValidBiome})
 * only ever samples a single point, the same limitation vanilla's own
 * fortress has, just relocated. Because the seam is a contour (varies with
 * X/Z), this fixed band will reliably land below the seam over most of the
 * map (wherever the local seam height is above {@link #GENERATION_Y}) but
 * can still fail to find a matching biome in columns where the seam dips
 * close to the world floor -- a known, reported limitation of reusing a
 * fixed-reference-height vanilla structure against a fluctuating seam, not
 * a bug in this class.
 *
 * <p><b>Dimension gate (review follow-up, Jira comment 57569 -- "verify
 * the new starts cannot run in the real Nether, it shares the same
 * biomes"):</b> {@code #findGenerationPoint} checks the chunk generator's
 * own noise-settings identity first, the same {@code
 * NoiseBasedChunkGenerator#stable} check {@link
 * NetherFloorOverworldPreset#isNetherFloorOverworld} already uses, since a
 * biome-tag check alone (this structure's own {@code biomes} field) cannot
 * distinguish this preset from the real Nether -- both carry the identical
 * real vanilla Nether biome holders. Without this gate, this structure_set
 * would be globally eligible (structure_set placement has no dimension
 * filter of its own) and would also attempt to generate inside the real
 * Nether, at a fixed Y that does not even exist in that dimension's build
 * range.
 */
public final class NetherFloorFortressStructure extends Structure {

    /** Fixed generation/biome-check Y, replacing vanilla's hardcoded 64. */
    private static final int GENERATION_Y = -40;
    /** Replaces vanilla's hardcoded moveInsideHeights(48, 70) bounds. */
    private static final int LOWER_BOUND_Y = -58;
    private static final int UPPER_BOUND_Y = -26;

    public static final MapCodec<NetherFloorFortressStructure> CODEC = simpleCodec(NetherFloorFortressStructure::new);

    public NetherFloorFortressStructure(Structure.StructureSettings settings) {
        super(settings);
    }

    @Override
    public Optional<Structure.GenerationStub> findGenerationPoint(Structure.GenerationContext context) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator generator)
                || !generator.stable(NetherFloorOverworldPreset.SETTINGS_KEY)) {
            return Optional.empty();
        }
        ChunkPos chunkPos = context.chunkPos();
        BlockPos blockPos = new BlockPos(chunkPos.getMinBlockX(), GENERATION_Y, chunkPos.getMinBlockZ());
        return Optional.of(new Structure.GenerationStub(blockPos, builder -> generatePieces(builder, context)));
    }

    private static void generatePieces(StructurePiecesBuilder builder, Structure.GenerationContext context) {
        RandomSource random = context.random();
        NetherFortressPieces.StartPiece startPiece = new NetherFortressPieces.StartPiece(
                random, context.chunkPos().getBlockX(2), context.chunkPos().getBlockZ(2));
        builder.addPiece(startPiece);
        startPiece.addChildren(startPiece, builder, random);
        List<StructurePiece> pendingChildren = startPiece.pendingChildren;

        while (!pendingChildren.isEmpty()) {
            int index = random.nextInt(pendingChildren.size());
            StructurePiece piece = pendingChildren.remove(index);
            piece.addChildren(startPiece, builder, random);
        }

        builder.moveInsideHeights(random, LOWER_BOUND_Y, UPPER_BOUND_Y);
    }

    @Override
    public StructureType<?> type() {
        return ModStructureTypes.NETHER_FLOOR_FORTRESS.get();
    }
}
