package com.brooswit.personalendislands;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.slf4j.Logger;

/**
 * MINECRAFT-608 playtest diagnostics ONLY -- not part of the reviewed
 * seam-contour implementation or its GameTest-gated acceptance criteria,
 * and not built or depended on by the release workflow. Exists purely so
 * John can explore the opt-in {@code nether_floor_overworld} preset
 * normally in a Zippy sandbox and have Tayne read back what actually
 * generated near him, without needing GameTest infrastructure or any new
 * in-game command surface.
 *
 * <p><b>Activation:</b> JVM system property
 * {@code -Dpersonalendislands.netherFloorDiagnostics=true} at server
 * launch. Off by default -- {@link #ENABLED} is read once at class load,
 * and every subscribed method returns immediately when it is false, so an
 * unmodified launch reads nothing and logs nothing extra.
 *
 * <p><b>Scope and safety:</b> read-only sampling, never alters worldgen,
 * block placement, or portal routing (this class places no blocks and
 * changes no gamerule/state). Writes only to this server's own log
 * (whatever appender the server is already configured with -- typically
 * latest.log) via the standard {@code org.slf4j.Logger} every other
 * handler in this mod already uses; no player accounts are read beyond
 * the already-online {@link ServerPlayer#getGameProfile()} name already
 * visible in that same log from vanilla's own connection messages, and
 * nothing is ever sent over the network or to any external/telemetry
 * endpoint. Bounded volume: at most one summary line per online player
 * per {@link #INTERVAL_TICKS}, never one per block or per chunk load, so
 * even an unattended, long-running session cannot produce unbounded log
 * growth.
 */
public final class NetherFloorDiagnosticsLogger {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("personalendislands.netherFloorDiagnostics");

    /** One summary per online player at most this often -- 10s at the vanilla 20 ticks/second rate. */
    private static final int INTERVAL_TICKS = 200;

    /** How far above/below this column's local seam to sample biome and the actually-generated block. */
    private static final int SAMPLE_PROBE_OFFSET_BLOCKS = 8;

    private NetherFloorDiagnosticsLogger() {
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!ENABLED) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level) || !NetherFloorOverworldPreset.isNetherFloorOverworld(level)) {
            return;
        }
        if (level.getServer().getTickCount() % INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            logSampleNear(level, player);
        }
    }

    private static void logSampleNear(ServerLevel level, ServerPlayer player) {
        int x = player.getBlockX();
        int y = player.getBlockY();
        int z = player.getBlockZ();
        double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);

        int aboveY = (int) Math.ceil(seam) + SAMPLE_PROBE_OFFSET_BLOCKS;
        int belowY = (int) Math.floor(seam) - SAMPLE_PROBE_OFFSET_BLOCKS;

        BlockPos abovePos = new BlockPos(x, aboveY, z);
        BlockPos belowPos = new BlockPos(x, belowY, z);
        Holder<Biome> aboveBiome = level.getBiome(abovePos);
        Holder<Biome> belowBiome = level.getBiome(belowPos);
        BlockState aboveState = level.getBlockState(abovePos);
        BlockState belowState = level.getBlockState(belowPos);

        BlockPos glowstonePos = findNearbyGlowstoneOrRuinMarker(level, x, z);

        // Review follow-up (John, Jira comment 57433): the +/-8 probes above
        // are comfortably outside the seam's own +/-6 amplitude in EITHER
        // direction, so "above is Overworld, below is Nether" would also be
        // true under the OLD flat-Y=0 rule -- they're useful context (what's
        // actually generated near the player) but NOT by themselves proof of
        // contour behavior vs. a flat rule. The caveat is logged every line
        // so Tayne sees it inline, not just in source.
        LOGGER.info(
                "[MINECRAFT-608 diagnostics] player={} dim={} chunk=({},{}) feet=({},{},{}) seamHeight={} "
                        + "above=(y={},biome={},block={}) below=(y={},biome={},block={}) nearbyGlowstoneOrSpawner={} "
                        + "(NOTE: the above/below probes are +/-{} from the seam, outside its +/-6 amplitude either way -- "
                        + "they show what actually generated here, but do NOT by themselves distinguish this from a flat Y=0 rule; "
                        + "compare seamHeight across different chunk= coordinates over time for that)",
                player.getGameProfile().getName(), level.dimension().location(), x >> 4, z >> 4, x, y, z, seam,
                aboveY, biomeId(aboveBiome), aboveState, belowY, biomeId(belowBiome), belowState,
                glowstonePos == null ? "none" : glowstonePos, SAMPLE_PROBE_OFFSET_BLOCKS);
    }

    /**
     * Cheap, tightly bounded (5x5 columns, Y restricted to just below this
     * column's own local seam -- where {@code NetherFloorGlowstoneHandler}/
     * {@code NetherFloorRuinHandler} actually place anything) scan for the
     * two feature blocks a human playtester is most likely to want
     * confirmed near them.
     *
     * <p>Review follow-up (John, Jira comment 57433): {@code Level#getBlockState}
     * calls {@code getChunk(...)} internally, which DOES force-load/generate
     * an unloaded chunk -- confirmed in decompiled {@code Level.java}. At a
     * chunk border, the player's feet +/-2 blocks can fall into a
     * neighboring chunk. To guarantee this scan truly never force-loads
     * anything (matching this class's "read-only" claim), every candidate
     * block's OWN chunk is checked via {@link net.minecraft.server.level.ServerChunkCache#getChunkNow}
     * first (returns {@code null} without loading/generating if that chunk
     * isn't already present) and skipped entirely if not already loaded.
     */
    private static BlockPos findNearbyGlowstoneOrRuinMarker(ServerLevel level, int x, int z) {
        double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
        int topY = (int) Math.ceil(seam);
        int bottomY = Math.max(level.getMinBuildHeight(), topY - 40);
        int minChunkX = (x - 2) >> 4;
        int maxChunkX = (x + 2) >> 4;
        int minChunkZ = (z - 2) >> 4;
        int maxChunkZ = (z + 2) >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                    continue;
                }
                int chunkMinX = Math.max(x - 2, cx << 4);
                int chunkMaxX = Math.min(x + 2, (cx << 4) + 15);
                int chunkMinZ = Math.max(z - 2, cz << 4);
                int chunkMaxZ = Math.min(z + 2, (cz << 4) + 15);
                for (int bx = chunkMinX; bx <= chunkMaxX; bx++) {
                    for (int bz = chunkMinZ; bz <= chunkMaxZ; bz++) {
                        for (int by = topY; by >= bottomY; by--) {
                            BlockPos pos = new BlockPos(bx, by, bz);
                            BlockState state = level.getBlockState(pos);
                            if (state.is(net.minecraft.world.level.block.Blocks.GLOWSTONE) || state.is(net.minecraft.world.level.block.Blocks.SPAWNER)) {
                                return pos;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String biomeId(Holder<Biome> biome) {
        return biome.unwrapKey().map(key -> key.location().toString()).orElse("unknown");
    }
}
