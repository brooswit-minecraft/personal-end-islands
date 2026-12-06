package com.brooswit.personalendislands.gametest;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates concurrent GameTest-local enabling of the shared, server-wide
 * {@code RULE_DOMOBSPAWNING} gamerule.
 *
 * <p>{@code GameTestServer} boots with a fixed, shared {@code GameRules}
 * instance ({@code GameTestServer.TEST_GAME_RULES}) that sets
 * {@code doMobSpawning=false}, and {@code Level#getGameRules()} returns
 * that same server-wide instance for every dimension -- confirmed in
 * {@code docs/overworld-nether-floor-mobs-and-glowstone.md}'s "Self-review
 * correction" section, which fixed an earlier bug where two levels in the
 * SAME test each independently captured/restored the rule's value.
 *
 * <p><b>Jira follow-up (CI run 47570352662):</b> that earlier fix's
 * capture/restore pattern -- read the rule's current value, mutate it,
 * later write back the value that was read -- is only correct if at most
 * ONE caller is ever active at a time. {@code GameTestServer} runs many
 * GameTest methods concurrently in the same tick loop, and once a SECOND
 * independent long-running natural-spawn test existed in this process
 * ({@code NetherFloorBiomeGameTests#naturalSurvivalRunProducesRealNetherMonsterInRealBiomes},
 * alongside {@code NetherFloorSpawnsGameTests#naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld}),
 * their enable/restore windows could genuinely overlap: if one caller's
 * own "restore to my captured value" callback fires while a second,
 * unrelated caller still has the rule legitimately held open, it silently
 * clobbers that second caller's state -- exactly the real, reproducible CI
 * failure (`mobSpawningRuleIsRestoredAfterEachExitPath`, Path 3) this class
 * exists to fix.
 *
 * <p>Fixed with simple reference counting instead of value capture: the
 * rule is forced {@code false} (its real `GameTestServer` boot default)
 * only when the LAST active caller exits, and forced {@code true} the
 * moment the FIRST caller enters -- correct regardless of how many
 * callers are concurrently active, in what order they enter/exit, or how
 * their windows overlap. Every caller must pair exactly one {@link #exit}
 * with its own {@link #enter} (never fewer, never more) -- callers with
 * multiple possible exit paths (success, failure, a scheduled timeout
 * safety net) must guard against calling {@link #exit} more than once
 * themselves, e.g. with a one-shot latch.
 */
public final class MobSpawningRuleScope {

    private static final AtomicInteger ACTIVE = new AtomicInteger(0);

    private MobSpawningRuleScope() {
    }

    public static void enter(ServerLevel level, MinecraftServer server) {
        if (ACTIVE.getAndIncrement() == 0) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(true, server);
        }
    }

    public static void exit(ServerLevel level, MinecraftServer server) {
        if (ACTIVE.decrementAndGet() == 0) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        }
    }

    /**
     * Test-support accessor: the current number of active {@link #enter}
     * calls not yet matched by {@link #exit}. Unlike the physical
     * {@code RULE_DOMOBSPAWNING} boolean (which reflects every
     * concurrently-running GameTest method's activity, not just one
     * caller's own), a test can read this before and after its own
     * balanced enter/exit sequence and require the count to be unchanged
     * -- a check that stays valid no matter what other, unrelated
     * GameTest methods are concurrently doing with this same shared
     * counter.
     */
    public static int activeCount() {
        return ACTIVE.get();
    }
}
