package com.brooswit.personalendislands;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * A small, standalone Nether-brick ruin with a vanilla {@code minecraft:blaze}
 * mob spawner, placed below Y=0 in the opt-in {@code nether_floor_overworld}
 * preset ({@link NetherFloorOverworldPreset}) -- MINECRAFT-606's answer to
 * the ticket's "Nether-brick structures with blaze access... no full
 * fortress" bullet.
 *
 * <p><b>Why not a reused vanilla Fortress structure/jigsaw piece:</b> per
 * Jira comment 57366, the real vanilla {@code NetherFortressStructure}
 * probes biome at a fixed Y=64 and shifts all its pieces into a hardcoded
 * Y=48-70 window, independent of biome -- real Nether biomes below Y=0
 * (this slice's own {@link NetherFloorBiomeSource}) therefore cannot make
 * any part of a real fortress naturally generate down there, and adapting
 * the vanilla jigsaw piece set to an arbitrary height band was judged out
 * of proportion for "a minimal ruin, no custom feature catalog." Instead,
 * this is a single, hand-placed, fixed-shape room (floor/walls, no
 * ceiling -- "ruined") with a soul-sand-and-Nether-wart patch and one
 * spawner block, placed via the same ad hoc chunk-event-driven technique
 * {@link NetherFloorGlowstoneHandler} already uses for glowstone, not a
 * registered {@code Structure}/jigsaw template.
 *
 * <p><b>Fresh chunks only, deliberately NOT retried on later loads:</b>
 * unlike {@link NetherFloorGlowstoneHandler} (purely additive decoration,
 * safe to retrofit onto an already-generated chunk), a structure actually
 * carves blocks into the chunk -- retroactively placing one into a chunk a
 * player already generated and explored under an older build would be a
 * real "altered an existing save" regression the ticket explicitly warns
 * against. This handler therefore gates strictly on
 * {@link ChunkEvent.Load#isNewChunk()} (true only the one time a chunk is
 * first generated) and does not use a durable "not yet decorated"
 * attachment the way glowstone does: a chunk whose queued attempt is lost
 * (server stopped before its one-per-tick turn) simply never gets a ruin,
 * rather than getting one retroactively on a later, ordinary reload. This
 * is a deliberate, documented trade-off for a rare, non-essential
 * structure, not an oversight -- see docs/overworld-nether-floor-biomes.md.
 *
 * <p>Decoration is still deferred from {@link ChunkEvent.Load} to a later
 * {@link LevelTickEvent.Post}, same chunk-loading-deadlock reasoning as
 * {@link NetherFloorGlowstoneHandler}.
 */
public final class NetherFloorRuinHandler {

    /** 1-in-N freshly generated below-zero-eligible chunks attempt a ruin. */
    private static final int CHUNK_ATTEMPT_CHANCE = 6;
    private static final int ROOM_RADIUS = 2; // 5x5 footprint
    private static final int ROOM_HEIGHT = 4;
    private static final int SEARCH_DEPTH = 40;

    private static final Map<ServerLevel, Queue<ChunkPos>> PENDING = new ConcurrentHashMap<>();
    private static final Map<ServerLevel, Set<ChunkPos>> QUEUED = new ConcurrentHashMap<>();

    private NetherFloorRuinHandler() {
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            return;
        }
        if (!event.isNewChunk()) {
            return;
        }
        ChunkPos pos = event.getChunk().getPos();
        Set<ChunkPos> queued = QUEUED.computeIfAbsent(level, l -> ConcurrentHashMap.newKeySet());
        if (queued.add(pos)) {
            PENDING.computeIfAbsent(level, l -> new ConcurrentLinkedQueue<>()).add(pos);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            return;
        }
        Queue<ChunkPos> queue = PENDING.get(level);
        ChunkPos pos = queue == null ? null : queue.poll();
        if (pos == null) {
            return;
        }
        Set<ChunkPos> queued = QUEUED.get(level);
        if (queued != null) {
            queued.remove(pos);
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
        if (chunk != null) {
            attemptRuin(level, pos);
        }
    }

    /** Deterministic given a fixed world seed + chunk position, so a fixed seed gives reproducible ruin locations for a playtest route. */
    private static RandomSource chunkRandom(ServerLevel level, ChunkPos pos) {
        long chunkSeed = level.getSeed() + (long) pos.x * 341873128712L + (long) pos.z * 132897987541L;
        return RandomSource.create(chunkSeed);
    }

    private static void attemptRuin(ServerLevel level, ChunkPos chunkPos) {
        RandomSource random = chunkRandom(level, chunkPos);
        if (random.nextInt(CHUNK_ATTEMPT_CHANCE) != 0) {
            return;
        }

        int centerX = chunkPos.getMinBlockX() + 7;
        int centerZ = chunkPos.getMinBlockZ() + 7;
        // MINECRAFT-608: search starts just below this column's own local seam
        // (NetherFloorOverworldPreset#seamHeight), not a fixed Y=-4 -- a flat
        // start would under/overshoot the actual Nether-floor band wherever the
        // contour bows away from Y=0.
        int searchStart = (int) Math.floor(NetherFloorOverworldPreset.seamHeight(level, centerX, centerZ)) - 4;
        int lowestSearch = Math.max(level.getMinBuildHeight() + ROOM_HEIGHT + 2, searchStart - SEARCH_DEPTH);

        for (int y = searchStart; y >= lowestSearch; y--) {
            if (isSuitableFloor(level, centerX, y, centerZ)) {
                placeRuin(level, new BlockPos(centerX, y, centerZ), random);
                return;
            }
        }
    }

    private static boolean isSuitableFloor(ServerLevel level, int x, int y, int z) {
        BlockState floor = level.getBlockState(new BlockPos(x, y, z));
        if (!isNetherFloorMaterial(floor)) {
            return false;
        }
        for (int dy = 1; dy <= ROOM_HEIGHT; dy++) {
            if (!level.getBlockState(new BlockPos(x, y + dy, z)).isAir()) {
                return false;
            }
        }
        for (int dx = -ROOM_RADIUS; dx <= ROOM_RADIUS; dx++) {
            for (int dz = -ROOM_RADIUS; dz <= ROOM_RADIUS; dz++) {
                if (!isNetherFloorMaterial(level.getBlockState(new BlockPos(x + dx, y, z + dz)))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isNetherFloorMaterial(BlockState state) {
        return state.is(Blocks.NETHERRACK) || state.is(Blocks.SOUL_SAND) || state.is(Blocks.BLACKSTONE) || state.is(Blocks.BASALT);
    }

    private static void placeRuin(ServerLevel level, BlockPos floor, RandomSource random) {
        int x = floor.getX();
        int y = floor.getY();
        int z = floor.getZ();

        // Floor: a 5x5 slab of Nether brick.
        for (int dx = -ROOM_RADIUS; dx <= ROOM_RADIUS; dx++) {
            for (int dz = -ROOM_RADIUS; dz <= ROOM_RADIUS; dz++) {
                level.setBlock(new BlockPos(x + dx, y, z + dz), Blocks.NETHER_BRICKS.defaultBlockState(), 3);
            }
        }

        // Walls: perimeter, 3 tall, open top (ruined) and one open side (entrance) at +X.
        for (int dh = 1; dh <= ROOM_HEIGHT - 1; dh++) {
            for (int dx = -ROOM_RADIUS; dx <= ROOM_RADIUS; dx++) {
                for (int dz = -ROOM_RADIUS; dz <= ROOM_RADIUS; dz++) {
                    boolean perimeter = Math.abs(dx) == ROOM_RADIUS || Math.abs(dz) == ROOM_RADIUS;
                    boolean entrance = dx == ROOM_RADIUS && dz == 0;
                    if (perimeter && !entrance) {
                        level.setBlock(new BlockPos(x + dx, y + dh, z + dz), Blocks.NETHER_BRICKS.defaultBlockState(), 3);
                    }
                }
            }
        }

        // Harvestable Nether wart patch: soul sand with mature (age=3) wart on top, in a back corner.
        BlockPos soulSand1 = new BlockPos(x - 1, y, z - 1);
        BlockPos soulSand2 = new BlockPos(x - 1, y, z + 1);
        level.setBlock(soulSand1, Blocks.SOUL_SAND.defaultBlockState(), 3);
        level.setBlock(soulSand2, Blocks.SOUL_SAND.defaultBlockState(), 3);
        level.setBlock(soulSand1.above(), Blocks.NETHER_WART.defaultBlockState().setValue(
                net.minecraft.world.level.block.NetherWartBlock.AGE, net.minecraft.world.level.block.NetherWartBlock.MAX_AGE), 3);
        level.setBlock(soulSand2.above(), Blocks.NETHER_WART.defaultBlockState().setValue(
                net.minecraft.world.level.block.NetherWartBlock.AGE, net.minecraft.world.level.block.NetherWartBlock.MAX_AGE), 3);

        // Blaze access: a real vanilla spawner block in the center, configured for minecraft:blaze.
        BlockPos spawnerPos = new BlockPos(x, y + 1, z);
        level.setBlock(spawnerPos, Blocks.SPAWNER.defaultBlockState(), 3);
        BlockEntity blockEntity = level.getBlockEntity(spawnerPos);
        if (blockEntity instanceof SpawnerBlockEntity spawner) {
            spawner.setEntityId(EntityType.BLAZE, random);
        }
    }
}
