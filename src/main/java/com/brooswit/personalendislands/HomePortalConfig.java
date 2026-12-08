package com.brooswit.personalendislands;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * MINECRAFT-616: whether a player's very first join also gives them a
 * {@link TombOfHomePortalItem}. Read once, at that same first-join moment
 * (see {@link PlayerEventHandler#onPlayerLoggedIn}) -- toggling this later
 * never retroactively grants or removes a Tomb a player already does or
 * doesn't have, and it never fires again on a later respawn/reconnect for
 * that same player.
 */
public final class HomePortalConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue START_WITH_TOMB;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        START_WITH_TOMB = builder
                .comment("Give every player a Tomb of Home Portal once, at their very first join only -- "
                        + "never again on a later respawn or reconnect, and never retroactively for a player "
                        + "who already passed their first join before this was toggled. Default: true.")
                .define("startWithHomePortalTomb", true);
        SPEC = builder.build();
    }

    private HomePortalConfig() {
    }
}
