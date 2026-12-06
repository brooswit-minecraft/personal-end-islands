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

        LOGGER.info(
                "[MINECRAFT-608 diagnostics] player={} dim={} chunk=({},{}) feet=({},{},{}) seamHeight={} "
                        + "above=(y={},biome={},block={}) below=(y={},biome={},block={}) nearbyGlowstoneOrSpawner={}",
                player.getGameProfile().getName(), level.dimension().location(), x >> 4, z >> 4, x, y, z, seam,
                aboveY, biomeId(aboveBiome), aboveState, belowY, biomeId(belowBiome), belowState,
                glowstonePos == null ? "none" : glowstonePos);
    }

    /**
     * Cheap, tightly bounded (5x5 columns, Y restricted to just below this
     * column's own local seam -- where {@code NetherFloorGlowstoneHandler}/
     * {@code NetherFloorRuinHandler} actually place anything) scan for the
     * two feature blocks a human playtester is most likely to want
     * confirmed near them. Never forces generation (reads only already
     * -loaded blocks) and intentionally does NOT scan the full world
     * height or a full chunk -- John's ask was "only if cheap," and a
     * per-player, every-{@link #INTERVAL_TICKS} full-chunk/full-height
     * scan would not be.
     */
    private static BlockPos findNearbyGlowstoneOrRuinMarker(ServerLevel level, int x, int z) {
        double seam = NetherFloorOverworldPreset.seamHeight(level, x, z);
        int topY = (int) Math.ceil(seam);
        int bottomY = Math.max(level.getMinBuildHeight(), topY - 40);
        for (int bx = x - 2; bx <= x + 2; bx++) {
            for (int bz = z - 2; bz <= z + 2; bz++) {
                for (int by = topY; by >= bottomY; by--) {
                    BlockPos pos = new BlockPos(bx, by, bz);
                    BlockState state = level.getBlockState(pos);
                    if (state.is(net.minecraft.world.level.block.Blocks.GLOWSTONE) || state.is(net.minecraft.world.level.block.Blocks.SPAWNER)) {
                        return pos;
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
