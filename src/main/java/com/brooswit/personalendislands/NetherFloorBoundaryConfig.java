package com.brooswit.personalendislands;

import com.mojang.logging.LogUtils;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.slf4j.Logger;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MINECRAFT-612: server config exposing the opt-in {@code nether_floor_overworld}
 * preset's seam-fluctuation Y bounds (John: "nether fluctuation height
 * should be configurable, but the height should by default go between -64
 * and 0"). Every seam-relative consumer in this mod --
 * {@link NetherFloorOverworldPreset#seamHeight}, {@link NetherFloorBiomeSource},
 * and the registered {@link NetherFloorSeamGateDensityFunction} terrain
 * gate -- reads {@link #currentBounds()} rather than a compiled-in
 * constant, so changing this config changes terrain, biome selection and
 * every other dependent system together, never just one of them.
 *
 * <p>Bounds are clamped to this preset's own world Y limits ({@link #WORLD_MIN_Y}
 * / {@link #WORLD_MAX_Y}, matching {@code nether_floor_overworld.json}'s
 * {@code noise.min_y}/{@code noise.height}) by the {@code ModConfigSpec}
 * range itself; the remaining ordering requirement (lower strictly below
 * upper) can't be expressed as a single-field range, so {@link #currentBounds()}
 * checks it explicitly via {@link NetherFloorOverworldPreset#isValidBoundary}
 * and falls back to the documented defaults -- latching the warning to
 * once per invalid-state transition (see {@link #WARNED_INVALID}), not
 * once per call, since {@link #currentBounds()} is read from hot worldgen
 * paths -- rather than ever handing out an inverted or degenerate range to
 * terrain generation.
 */
public final class NetherFloorBoundaryConfig {

    /** Mirrors {@code nether_floor_overworld.json}'s {@code noise.min_y}: this preset's own world floor. */
    public static final double WORLD_MIN_Y = -64.0;
    /** Mirrors {@code nether_floor_overworld.json}'s {@code noise.min_y + noise.height} (-64 + 384): this preset's own world ceiling. */
    public static final double WORLD_MAX_Y = 320.0;

    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * MINECRAFT-612 review follow-up: {@link #currentBounds()} is called
     * from density-function/biome-source worldgen paths that can run many
     * times per second, so logging on every call while the config stays
     * invalid would flood the log and add real overhead -- this latches
     * the warning to once per invalid-state transition instead. Reset
     * back to {@code false} once valid again so a later edit that makes
     * it invalid a second time still warns.
     */
    private static final AtomicBoolean WARNED_INVALID = new AtomicBoolean(false);

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.DoubleValue LOWER_Y;
    public static final ModConfigSpec.DoubleValue UPPER_Y;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        LOWER_Y = builder
                .comment("Lower Y bound of the opt-in nether_floor_overworld preset's seam-fluctuation range (blocks). "
                        + "Must be strictly less than netherFloorUpperY, or this falls back to the default pair below. "
                        + "Only affects worlds using that preset. Default: -64.")
                .defineInRange("netherFloorLowerY", NetherFloorOverworldPreset.DEFAULT_LOWER_Y, WORLD_MIN_Y, WORLD_MAX_Y);
        UPPER_Y = builder
                .comment("Upper Y bound of the opt-in nether_floor_overworld preset's seam-fluctuation range (blocks). "
                        + "Must be strictly greater than netherFloorLowerY, or this falls back to the default pair below. "
                        + "Only affects worlds using that preset. Default: 0.")
                .defineInRange("netherFloorUpperY", NetherFloorOverworldPreset.DEFAULT_UPPER_Y, WORLD_MIN_Y, WORLD_MAX_Y);
        SPEC = builder.build();
    }

    private NetherFloorBoundaryConfig() {
    }

    /**
     * The live, validated seam-fluctuation bounds. Reads straight from
     * {@link #SPEC} every call rather than caching -- config values can
     * change on reload, and every call site here is already per-column/
     * per-chunk worldgen work, not a hot per-block loop (density function
     * call sites cache the result once per {@code fillArray} batch
     * instead of calling this per point -- see
     * {@link NetherFloorSeamGateDensityFunction#fillArray}).
     */
    public static NetherFloorOverworldPreset.Bounds currentBounds() {
        double lowerY = LOWER_Y.get();
        double upperY = UPPER_Y.get();
        if (!NetherFloorOverworldPreset.isValidBoundary(lowerY, upperY)) {
            if (WARNED_INVALID.compareAndSet(false, true)) {
                LOGGER.warn(
                        "personalendislands: netherFloorLowerY ({}) must be strictly less than netherFloorUpperY ({}); "
                                + "falling back to the default range ({}, {}). This warning will not repeat until the "
                                + "config becomes valid and then invalid again.",
                        lowerY, upperY, NetherFloorOverworldPreset.DEFAULT_LOWER_Y, NetherFloorOverworldPreset.DEFAULT_UPPER_Y);
            }
            return new NetherFloorOverworldPreset.Bounds(
                    NetherFloorOverworldPreset.DEFAULT_LOWER_Y, NetherFloorOverworldPreset.DEFAULT_UPPER_Y);
        }
        WARNED_INVALID.set(false);
        return new NetherFloorOverworldPreset.Bounds(lowerY, upperY);
    }
}
