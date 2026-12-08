package com.brooswit.personalendislands;

import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Each player gets a real, separate dimension ({@link IslandIds}), not a
 * region inside the shared End -- so this never registers, loads, or writes
 * anything into {@code minecraft:the_end} itself. The dimension reuses
 * vanilla's own End {@link ChunkGenerator} freely (shared, immutable config,
 * fine to pass to multiple levels), but {@link DimensionType} is registered
 * by value identity (DynamicDimensions' {@code RegistryUtil.registerUnfreeze}
 * calls the vanilla registry's own {@code register}, which keys its
 * value-to-holder map on the object itself) -- so every island gets its own
 * cloned DimensionType instance; reusing the literal vanilla End object for
 * a second island would silently corrupt the first island's reverse lookup.
 *
 * <p>All per-player state here (first-join flag, forced-Adventure marker)
 * lives in the player's own persistent NBT data, not a static in-memory map
 * -- a map is wiped by a server restart (or just not consulted again if the
 * player reconnects into a different session) while the player's actual
 * saved game mode survives, which would otherwise strand a visitor in
 * Adventure forever once the in-memory marker is gone. It's nested under
 * {@link Player#PERSISTED_NBT_TAG} specifically: {@code ServerPlayer#restoreFrom}
 * (called on every death respawn) only copies that one subtree from the old
 * player entity to the new one, not the rest of persistentData -- storing
 * this mod's data at the top level would silently lose it on every death.
 */
public final class PlayerEventHandler {

    private static final String TAG_KEY = PersonalEndIslandsMod.MODID;
    private static final String TAG_INITIALIZED = "initializedIsland";
    private static final String TAG_FORCED_ADVENTURE = "forcedAdventure";
    private static final String TAG_LAST_PORTAL_X = "lastPortalX";
    private static final String TAG_LAST_PORTAL_Y = "lastPortalY";
    private static final String TAG_LAST_PORTAL_Z = "lastPortalZ";

    private PlayerEventHandler() {
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        ServerLevel island = ensureIslandLoaded(server, player.getUUID());
        CompoundTag data = modData(player);

        // First-ever join: generate the island once and send the player there.
        // The flag is set only after the teleport call, and only in response
        // to an actual first join -- an ordinary reconnect must never re-run
        // this (it would yank an established player back to their island).
        if (island != null && !data.getBoolean(TAG_INITIALIZED)) {
            IslandGenerator.generate(island, IslandGenerator.ORIGIN);
            Vec3 pos = Vec3.atBottomCenterOf(IslandGenerator.ORIGIN.above(1));
            boolean teleported = player.teleportTo(island, pos.x, pos.y, pos.z, Set.of(), player.getYRot(), player.getXRot());
            if (teleported) {
                data.putBoolean(TAG_INITIALIZED, true);
            }
        }

        // A player who disconnected while forced into Adventure (e.g. standing
        // on a foreign island) keeps that game mode in their saved data across
        // a restart; if they're not actually back on a foreign island, release
        // the forced state immediately rather than waiting for the next tick
        // (which would never run the revert if the in-memory marker, if one
        // existed, had already been lost).
        reconcileVisitorMode(player, data);
        saveModData(player, data);
    }

    /** Loads (or creates, if this is genuinely new) the dimension without touching its terrain. */
    private static ServerLevel ensureIslandLoaded(MinecraftServer server, UUID playerId) {
        var key = IslandIds.dimensionKey(playerId);
        ServerLevel existing = server.getLevel(key);
        if (existing != null) {
            return existing;
        }
        ServerLevel vanillaEnd = server.getLevel(Level.END);
        if (vanillaEnd == null) {
            return null;
        }
        ChunkGenerator generator = vanillaEnd.getChunkSource().getGenerator();
        DimensionType type = cloneEndDimensionType(vanillaEnd.dimensionType());
        // loadDynamicDimension: creates fresh if no region data exists yet,
        // otherwise loads the player's existing island from disk. Terrain is
        // NOT (re)generated here -- that only happens once, on first join
        // (onPlayerLoggedIn), so a player's own edits to their island survive
        // every later load/respawn/restart.
        return DynamicDimensionRegistry.from(server).loadDynamicDimension(key.location(), generator, type);
    }

    /** A distinct record instance with the same field values -- see the class doc. */
    public static DimensionType cloneEndDimensionType(DimensionType end) {
        return new DimensionType(
                end.fixedTime(), end.hasSkyLight(), end.hasCeiling(), end.ultraWarm(), end.natural(),
                end.coordinateScale(), end.bedWorks(), end.respawnAnchorWorks(), end.minY(), end.height(),
                end.logicalHeight(), end.infiniburn(), end.effectsLocation(), end.ambientLight(),
                end.monsterSettings()
        );
    }

    @SubscribeEvent
    public static void onRespawnPosition(PlayerRespawnPositionEvent event) {
        if (event.isFromEndFight()) {
            // Leave the vanilla dragon-exit respawn flow (in the real End) untouched.
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        ServerLevel island = ensureIslandLoaded(server, player.getUUID());
        if (island == null) {
            return;
        }
        DimensionTransition original = event.getDimensionTransition();
        Vec3 pos = Vec3.atBottomCenterOf(IslandGenerator.ORIGIN.above(1));
        event.setDimensionTransition(new DimensionTransition(island, pos, Vec3.ZERO, 0.0F, 0.0F, original.postDimensionTransition()));
        // Deliberately NOT touching copyOriginalSpawnPosition: it governs
        // whether the player's own stored bed/anchor data is carried forward
        // to the respawned player entity, not where THIS death sends them
        // (that's the dimensionTransition override above). Leaving it at its
        // default preserves the bed, which the return portal needs to route
        // the player back to on exit; forcing it false (as before) silently
        // discarded that bed data on every death.
    }

    @SubscribeEvent
    public static void onPlayerTickPost(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        // Every tick, not throttled: a player arriving on (or leaving) a
        // foreign island by any route must be in the right game mode
        // immediately, not after an up-to-nine-tick delay a periodic
        // check would leave open.
        CompoundTag data = modData(player);
        var dimension = player.level().dimension();
        boolean isIslandDimension = IslandIds.isIslandDimension(dimension);
        boolean onForeignIsland = isIslandDimension && !IslandIds.ownerOf(dimension).equals(player.getUUID());

        if (onForeignIsland) {
            if (player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
                data.putBoolean(TAG_FORCED_ADVENTURE, true);
                player.setGameMode(GameType.ADVENTURE);
            }
        } else {
            revertIfForced(player, data);
        }
        saveModData(player, data);
    }

    /**
     * The island's exit fountain is real vanilla {@code END_PORTAL} blocks
     * (see {@link IslandGenerator}), so vanilla's own portal handling fires
     * this event when a player standing in one has dwelled long enough --
     * with the target dimension vanilla always computes for a non-End
     * source level: {@code Level.END} (see {@code EndPortalBlock#getPortalDestination}).
     * Intercepted here, before any vanilla travel happens (this event fires
     * at the very top of {@code ServerPlayer#changeDimension}, cancelling it
     * returns cleanly with no side effects at all -- no credits, no touching
     * the real End), and substituted with our own Overworld return rules.
     *
     * <p>Scoped to actual entry into our own fountain, not just
     * source/destination dimension: an island is the only place a
     * personalend:island_* dimension can ever have an END_PORTAL block,
     * since nothing else places one there, but an unrelated End-ward
     * transfer from that same dimension (a command, some other mod) must
     * still travel normally -- redirecting it to the Overworld instead
     * would be wrong.
     *
     * <p>The entry check mirrors vanilla's own detection rather than the
     * player's single {@code blockPosition()}: {@code EndPortalBlock} is
     * actually triggered by {@code Entity#checkInsideBlocks}, which scans
     * every block overlapping the entity's full bounding box, not just the
     * block at its feet -- the two can disagree (e.g. jumping toward the
     * fountain's center, or straddling its rim), and checking only
     * {@code blockPosition()} would miss a real portal entry there while
     * still letting an unrelated End-ward transfer through untouched.
     */
    @SubscribeEvent
    public static void onTravelToDimension(EntityTravelToDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (event.getDimension() != Level.END) {
            return;
        }
        if (!IslandIds.isIslandDimension(player.level().dimension())) {
            return;
        }
        if (!isTouchingBlock(player, Blocks.END_PORTAL)) {
            return;
        }
        event.setCanceled(true);
        DimensionTransition dt = resolveFountainExit(player);
        player.teleportTo(dt.newLevel(), dt.pos().x, dt.pos().y, dt.pos().z, Set.of(), dt.yRot(), dt.xRot());
        dt.postDimensionTransition().onTransition(player);
    }

    /**
     * A vanilla Nether portal built anywhere in the Overworld sends a player
     * to their own island instead of the real Nether.
     *
     * <p>Deliberately NOT implemented as an {@code EntityTravelToDimensionEvent}
     * listener (that was the first draft, caught in source review): that
     * event only fires from inside {@code ServerPlayer#changeDimension},
     * which {@code Entity#handlePortal()} only calls <em>after</em> already
     * calling {@code NetherPortalBlock#getPortalDestination} -- which itself
     * already creates a real, unlinked exit portal rectangle in the actual
     * Nether as a side effect of computing the destination, before any
     * event fires at all. Cancelling the event afterward stops the player
     * from arriving there, but not that orphaned structure from existing.
     * The same event is also too coarse a signal: it fires for ANY
     * Nether-bound travel (a command, another mod), not specifically for
     * touching a portal block, so keying off it risks redirecting a player
     * who merely happens to be standing near/on a portal block for an
     * unrelated reason.
     *
     * <p>Instead this runs every tick, in {@code Pre} (before the player's
     * own tick -- and so before vanilla's {@code handlePortal()} -- runs for
     * that same tick), and redirects as soon as the player is actually
     * touching a {@code NETHER_PORTAL} block while in the Overworld. This
     * beats vanilla's own portal-dwell timer unconditionally, including the
     * 1-tick Creative delay ({@code RULE_PLAYERS_NETHER_PORTAL_CREATIVE_DELAY}),
     * so {@code getPortalDestination} (and its Nether-side structure
     * creation) never runs for this entity at all. Scoped to the Overworld
     * as the source specifically -- a Nether portal already built on an
     * island, or in the real End, is untouched; this only adds a new entry
     * route from the Overworld.
     *
     * <p>Only applies at the player's feet Y=0 or above; below that, the
     * portal is left on its normal vanilla Nether route entirely untouched
     * -- not recorded as the fountain's return portal either, since that
     * only ever happens when the island redirect itself happens.
     */
    @SubscribeEvent
    public static void onPlayerTickPre(PlayerTickEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var dimension = player.level().dimension();
        double feetY = player.getY();
        if (dimension != Level.OVERWORLD || feetY < 0) {
            return;
        }
        BlockPos portalPos = findTouchingBlock(player, Blocks.NETHER_PORTAL);
        if (!isEligibleForIslandRedirect(dimension, feetY, portalPos != null)) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        ServerLevel island = ensureIslandLoaded(server, player.getUUID());
        if (island == null) {
            return;
        }
        Vec3 pos = Vec3.atBottomCenterOf(IslandGenerator.ORIGIN.above(1));
        DimensionTransition dt = new DimensionTransition(island, pos, Vec3.ZERO, player.getYRot(), player.getXRot(), DimensionTransition.PLAY_PORTAL_SOUND);
        // Remember exactly which portal got them here, but only once travel
        // actually succeeds (changeDimension returns the entity on success,
        // null on failure/cancellation) -- this is the fountain's return
        // target (see resolveFountainExit), and overwriting unconditionally
        // on every successful use is what gives "latest beats earlier".
        if (player.changeDimension(dt) != null) {
            rememberLastPortal(player, portalPos);
        }
        player.setPortalCooldown();
    }

    /**
     * The pure eligibility decision above (dimension, feet-Y floor, actual
     * portal contact), extracted (MINECRAFT-615) so a no-boot JUnit test
     * can drive it directly with injected values instead of a real
     * {@code ServerPlayer}/{@code PlayerTickEvent.Pre}.
     */
    public static boolean isEligibleForIslandRedirect(ResourceKey<Level> dimension, double feetY, boolean touchingNetherPortal) {
        if (dimension != Level.OVERWORLD) {
            return false;
        }
        if (feetY < 0) {
            return false;
        }
        return touchingNetherPortal;
    }

    /** Overwrites the player's remembered entry portal -- "latest beats earlier" is just this always winning. */
    public static void rememberLastPortal(ServerPlayer player, BlockPos portalPos) {
        CompoundTag data = modData(player);
        data.putInt(TAG_LAST_PORTAL_X, portalPos.getX());
        data.putInt(TAG_LAST_PORTAL_Y, portalPos.getY());
        data.putInt(TAG_LAST_PORTAL_Z, portalPos.getZ());
        saveModData(player, data);
    }

    /**
     * Where the island's exit fountain should send a player: their most
     * recently used Overworld Nether portal, if that exact portal is still
     * lit (not extinguished/broken/missing) and has a safe spot to arrive
     * just outside it; otherwise a bed-then-world-spawn fallback restricted
     * to the Overworld (see {@link #resolveBedOrOverworldSpawn}).
     */
    public static DimensionTransition resolveFountainExit(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        CompoundTag data = server == null ? null : modData(player);
        if (data != null && data.contains(TAG_LAST_PORTAL_X)) {
            ServerLevel overworld = server.getLevel(Level.OVERWORLD);
            if (overworld != null) {
                BlockPos portalPos = new BlockPos(
                        data.getInt(TAG_LAST_PORTAL_X), data.getInt(TAG_LAST_PORTAL_Y), data.getInt(TAG_LAST_PORTAL_Z));
                if (overworld.getBlockState(portalPos).is(Blocks.NETHER_PORTAL)) {
                    Vec3 exit = findSafeGroundOutsidePortal(overworld, portalPos);
                    if (exit != null) {
                        return new DimensionTransition(overworld, exit, Vec3.ZERO, player.getYRot(), player.getXRot(), DimensionTransition.PLAY_PORTAL_SOUND);
                    }
                }
            }
        }
        return resolveBedOrOverworldSpawn(player);
    }

    /**
     * Bed-then-world-spawn fallback, restricted to the Overworld (review
     * finding, Jira 57323/57324): vanilla's own
     * {@code findRespawnPositionAndUseSpawnBlock} resolves generically off
     * {@code getRespawnDimension()}/{@code getRespawnPosition()}, which can
     * be a charged Nether respawn anchor -- using that here would route a
     * fountain exit into the Nether, and (worse) spend the anchor's charge
     * as a side effect of what is only an exit-point lookup, not an actual
     * death respawn. This never touches the player's own saved death
     * respawn point (anchor or bed, in whichever dimension) at all --
     * only reads it, and only when it's actually an Overworld bed.
     */
    private static DimensionTransition resolveBedOrOverworldSpawn(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (isEligibleForBedFallback(player.getRespawnDimension())) {
            BlockPos bedPos = player.getRespawnPosition();
            if (bedPos != null) {
                BlockState bedState = overworld.getBlockState(bedPos);
                if (bedState.getBlock() instanceof BedBlock && BedBlock.canSetSpawn(overworld)) {
                    Optional<Vec3> standUp = BedBlock.findStandUpPosition(
                            EntityType.PLAYER, overworld, bedPos, bedState.getValue(BedBlock.FACING), player.getRespawnAngle());
                    if (standUp.isPresent()) {
                        return new DimensionTransition(
                                overworld, standUp.get(), Vec3.ZERO, player.getRespawnAngle(), 0.0F, DimensionTransition.PLAY_PORTAL_SOUND);
                    }
                }
            }
        }
        return new DimensionTransition(overworld, player, DimensionTransition.PLAY_PORTAL_SOUND);
    }

    /**
     * The pure eligibility decision above -- Overworld only, never a
     * charged Nether respawn anchor -- extracted (MINECRAFT-615) so a
     * no-boot JUnit test can drive it directly with an injected respawn
     * dimension instead of a real {@code ServerPlayer}.
     */
    public static boolean isEligibleForBedFallback(ResourceKey<Level> respawnDimension) {
        return respawnDimension == Level.OVERWORLD;
    }

    /**
     * A horizontal neighbor of the portal's BASE row (review finding, Jira
     * 57323): a prior version searched only beside the touched row, so
     * entering a full-height lit portal with feet in its upper row could
     * skip a safe landing at the base. Scans straight down the portal's own
     * column first -- a vanilla Nether portal frame is always a single
     * vertical column of NETHER_PORTAL blocks, so this always lands on the
     * lowest one -- then searches beside that base, not the touched block,
     * for room to stand. Arriving here instead of inside the portal block
     * is what avoids an immediate bounce back to the island.
     */
    private static Vec3 findSafeGroundOutsidePortal(ServerLevel level, BlockPos portalPos) {
        BlockPos base = portalPos;
        while (level.getBlockState(base.below()).is(Blocks.NETHER_PORTAL)) {
            base = base.below();
        }
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos candidate = base.relative(direction);
            if (isSafeStandingSpot(level, candidate)) {
                return Vec3.atBottomCenterOf(candidate);
            }
        }
        return null;
    }

    /**
     * A sturdy, non-hazardous top face directly below for actual standing
     * support, plus a real collision check against the player's own
     * bounding box for feet/head clearance -- two per-block
     * {@code blocksMotion()} checks (a prior version of this check) is too
     * coarse on both ends: it would accept an open ledge with no floor at
     * all (a fall), a lava/fire block at any of the three positions (not
     * itself solid, so it passes blocksMotion() too), or a block whose
     * actual collision shape only partially fills the space (e.g. a fence,
     * which blocksMotion() reports as fully solid despite its own hitbox
     * not spanning the whole block -- a real {@link Level#noCollision}
     * check against the player's own box is what actually answers "does
     * this fit", not an approximation of one block's state). It would also
     * accept a feet/head position that happens to BE a NETHER_PORTAL block
     * (portals have no collision, so blocksMotion() is false there too) --
     * explicitly excluded here since standing with your head inside the
     * portal's own trigger volume isn't "outside" it.
     */
    private static boolean isSafeStandingSpot(ServerLevel level, BlockPos feet) {
        BlockPos head = feet.above();
        BlockPos floor = feet.below();
        if (isHazardous(level, feet) || isHazardous(level, head) || isHazardous(level, floor)) {
            return false;
        }
        if (level.getBlockState(feet).is(Blocks.NETHER_PORTAL) || level.getBlockState(head).is(Blocks.NETHER_PORTAL)) {
            return false;
        }
        if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
            return false;
        }
        return level.noCollision(standingBoundingBox(feet));
    }

    /**
     * The actual player standing dimensions ({@link Player#STANDING_DIMENSIONS},
     * 0.6 wide, 1.8 tall), centered on {@code feet} -- a prior version of
     * this box was hardcoded as +0.3/+0.7 (only 0.4 blocks wide), narrower
     * than a real player, which could miss a side obstruction sitting in
     * the outer 0.1 margin on either side that a real player would still
     * collide with. Exposed (like the other test-facing methods below) so
     * the GameTest fixture in its own subpackage can pin the
     * exact bounds this check uses directly, since a single stock block's
     * collision shape can't isolate that 0.1-wide margin on its own
     * (vanilla shapes stay within their own block cell, and the ones thin
     * enough to sit in that margin -- open trapdoors, levers -- are
     * themselves narrower than the margin and don't reach it; nothing
     * stock falls exactly in the gap between the old box and the real one).
     */
    public static AABB standingBoundingBox(BlockPos feet) {
        return Player.STANDING_DIMENSIONS.makeBoundingBox(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
    }

    private static boolean isHazardous(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.MAGMA_BLOCK);
    }

    /** Same block scan as {@code Entity#checkInsideBlocks} (the real trigger for portal-block entry). */
    public static boolean isTouchingBlock(ServerPlayer player, Block block) {
        return findTouchingBlock(player, block) != null;
    }

    /** Same block scan as {@link #isTouchingBlock}, returning which block position actually matched. */
    private static BlockPos findTouchingBlock(ServerPlayer player, Block block) {
        AABB aabb = player.getBoundingBox();
        BlockPos min = BlockPos.containing(aabb.minX + 1.0E-7, aabb.minY + 1.0E-7, aabb.minZ + 1.0E-7);
        BlockPos max = BlockPos.containing(aabb.maxX - 1.0E-7, aabb.maxY - 1.0E-7, aabb.maxZ - 1.0E-7);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (player.level().getBlockState(pos).is(block)) {
                return pos.immutable();
            }
        }
        return null;
    }

    private static boolean isOnForeignIsland(ServerPlayer player) {
        var dimension = player.level().dimension();
        return IslandIds.isIslandDimension(dimension) && !IslandIds.ownerOf(dimension).equals(player.getUUID());
    }

    private static void reconcileVisitorMode(ServerPlayer player, CompoundTag data) {
        if (data.getBoolean(TAG_FORCED_ADVENTURE) && !isOnForeignIsland(player)) {
            revertIfForced(player, data);
        }
    }

    private static void revertIfForced(ServerPlayer player, CompoundTag data) {
        if (data.getBoolean(TAG_FORCED_ADVENTURE)) {
            if (player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE) {
                player.setGameMode(GameType.SURVIVAL);
            }
            data.putBoolean(TAG_FORCED_ADVENTURE, false);
        }
    }

    private static CompoundTag modData(ServerPlayer player) {
        return persistedSubtree(player).getCompound(TAG_KEY);
    }

    private static void saveModData(ServerPlayer player, CompoundTag data) {
        CompoundTag persisted = persistedSubtree(player);
        persisted.put(TAG_KEY, data);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, persisted);
    }

    /** The one subtree of persistentData that survives death (see the class doc). */
    private static CompoundTag persistedSubtree(ServerPlayer player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
    }
}
