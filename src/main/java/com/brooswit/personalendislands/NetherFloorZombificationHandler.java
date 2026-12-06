package com.brooswit.personalendislands;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.piglin.AbstractPiglin;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;

/**
 * Suppresses piglin/hoglin -&gt; zombified-piglin/zoglin conversion below
 * this column's local seam ({@link NetherFloorOverworldPreset#seamHeight})
 * in the opt-in {@code nether_floor_overworld} preset
 * ({@link NetherFloorOverworldPreset}).
 *
 * <p>Per John's correction (Jira comment 57372): the earlier assumption
 * that this conversion is daylight/light-exposure-based was WRONG. Real
 * vanilla {@code AbstractPiglin#isConverting()}/{@code Hoglin#isConverting()}
 * are both simply {@code !level().dimensionType().piglinSafe()} (plus an
 * immunity flag and an AI check) -- i.e. the trigger is "not currently in
 * a piglin-safe dimension" (the real Nether is the only vanilla
 * {@code piglinSafe() == true} dimension), completely independent of
 * light or sky exposure. Since this preset's {@code minecraft:overworld}
 * entry is still a real {@code Level.OVERWORLD} dimension using vanilla's
 * own (non-piglin-safe) {@code DimensionType}, a naturally spawned adult
 * hoglin/piglin below Y=0 here WOULD start converting after the real
 * vanilla {@code CONVERSION_TIME} (300 ticks), exactly as it would
 * anywhere else in a normal Overworld -- confirmed by
 * {@code gametest.NetherFloorZombificationGameTests}.
 *
 * <p>Rather than toggling the entities' own persisted, synced
 * "immune to zombification" flag (which would need careful per-tick
 * management to avoid permanently leaking immunity above the seam or into
 * a save), this hooks vanilla/NeoForge's own
 * {@link LivingConversionEvent.Pre} -- fired exactly at the moment
 * conversion is attempted (not every tick) -- and cancels it plus resets
 * the entity's own conversion timer to 0 (per that event's own Javadoc:
 * "this event may trigger every tick... to prevent it, the conversion
 * timer needs to be changed or reset") whenever the entity is below the
 * seam in this preset. Re-checked on every attempt, so conversion resumes
 * normally the moment the entity crosses back above Y=0, and is completely
 * untouched everywhere else: ordinary Overworld worlds, the real Nether
 * (already {@code piglinSafe()}, so this event never even fires there for
 * the Nether's own hoglins/piglins), the real End, and personal islands
 * all key off {@link NetherFloorOverworldPreset#isActiveBelowZero}, the
 * same generator-identity-check pattern the rest of this slice uses.
 */
public final class NetherFloorZombificationHandler {

    private NetherFloorZombificationHandler() {
    }

    @SubscribeEvent
    public static void onLivingConversionPre(LivingConversionEvent.Pre event) {
        LivingEntity entity = event.getEntity();
        boolean isPiglinToZombified = entity instanceof AbstractPiglin && event.getOutcome() == EntityType.ZOMBIFIED_PIGLIN;
        boolean isHoglinToZoglin = entity instanceof Hoglin && event.getOutcome() == EntityType.ZOGLIN;
        if (!isPiglinToZombified && !isHoglinToZoglin) {
            return;
        }
        if (!(entity.level() instanceof ServerLevel level)
                || !NetherFloorOverworldPreset.isActiveBelowZero(level, entity.getBlockX(), entity.getBlockY(), entity.getBlockZ())) {
            return;
        }
        event.setCanceled(true);
        event.setConversionTimer(0);
    }
}
