package com.brooswit.personalendislands;

import dev.galacticraft.dynamicdimensions.api.DynamicDimensionRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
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
 * <p>All per-player state here (first-join flag, forced-Adventure marker,
 * visit-origin and Tomb return-trip locations) lives in the player's own
 * persistent NBT data, not a static in-memory map -- a map is wiped by a
 * server restart (or just not consulted again if the player reconnects
 * into a different session) while the player's actual saved game mode
 * survives, which would otherwise strand a visitor in Adventure forever
 * once the in-memory marker is gone. It's nested under
 * {@link Player#PERSISTED_NBT_TAG} specifically: {@code ServerPlayer#restoreFrom}
 * (called on every death respawn) only copies that one subtree from the old
 * player entity to the new one, not the rest of persistentData -- storing
 * this mod's data at the top level would silently lose it on every death.
 *
 * <p>MINECRAFT-616: the private-island Nether portal redirect and the
 * fountain's "last used lit Nether portal" return target are both removed
 * (Nether routing for personal islands is gone entirely; no Eye of Ender
 * teleport is added either). The island exit fountain now returns a player
 * to wherever their current visit to that island began -- see
 * {@link #rememberVisitOrigin} and {@link #resolveFountainExit} -- recorded
 * by {@link TombOfHomePortalItem}/{@link ScrollOfHomePortalItem} right
 * before they teleport a player onto an island, deliberately NOT recorded
 * on first join or death (those fall straight through to the bed/world-spawn
 * fallback, never a stale visit). The Tomb's own round-trip "take me back to
 * where I was" target ({@link #rememberTombReturn}/{@link #resolveTombReturn})
 * is tracked completely separately from the visit origin, even though a
 * homeward Tomb use sets both from the same event.
 */
public final class PlayerEventHandler {

    private static final String TAG_KEY = PersonalEndIslandsMod.MODID;
    private static final String TAG_INITIALIZED = "initializedIsland";
    private static final String TAG_FORCED_ADVENTURE = "forcedAdventure";
    private static final String TAG_VISIT_ORIGIN_DIM = "visitOriginDim";
    private static final String TAG_VISIT_ORIGIN_X = "visitOriginX";
    private static final String TAG_VISIT_ORIGIN_Y = "visitOriginY";
    private static final String TAG_VISIT_ORIGIN_Z = "visitOriginZ";
    private static final String TAG_TOMB_RETURN_DIM = "tombReturnDim";
    private static final String TAG_TOMB_RETURN_X = "tombReturnX";
    private static final String TAG_TOMB_RETURN_Y = "tombReturnY";
    private static final String TAG_TOMB_RETURN_Z = "tombReturnZ";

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
            Vec3 pos = IslandGenerator.spawnPos();
            boolean teleported = player.teleportTo(island, pos.x, pos.y, pos.z, Set.of(), player.getYRot(), player.getXRot());
            if (teleported) {
                data.putBoolean(TAG_INITIALIZED, true);
                if (HomePortalConfig.START_WITH_TOMB.get()) {
                    player.getInventory().add(new ItemStack(ModItems.TOMB_OF_HOME_PORTAL.get()));
                }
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
    public static ServerLevel ensureIslandLoaded(MinecraftServer server, UUID playerId) {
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
        Vec3 pos = IslandGenerator.spawnPos();
        event.setDimensionTransition(new DimensionTransition(island, pos, Vec3.ZERO, 0.0F, 0.0F, original.postDimensionTransition()));
        // Deliberately NOT touching copyOriginalSpawnPosition. A death is
        // never "where this visit began" in any meaningful sense (see the
        // class doc), so the fountain must fall straight through to the
        // bed/world-spawn fallback for a player whose current visit
        // started this way -- clearing the visit origin here is not just
        // "don't set a new one": a death respawn never calls
        // rememberVisitOrigin itself, but an EARLIER successful Tomb/Scroll
        // use could have already left one persisted from a PRIOR visit,
        // and that stale value would otherwise still be sitting there for
        // resolveFountainExit to find and reuse (review finding, PR #17
        // comment 7522568784). The Tomb's own separate round-trip target
        // is deliberately left untouched -- only the fountain's per-visit
        // origin is a death boundary.
        clearVisitOrigin(player);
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
     * Overwrites the player's remembered visit-origin location -- "latest
     * beats earlier" is just this always winning, mirroring the old
     * last-portal bookkeeping it replaces. Called only right before a
     * successful island-entering teleport ({@link TombOfHomePortalItem},
     * {@link ScrollOfHomePortalItem}), never on first join or death (see
     * the class doc), so a fountain exit with no recorded origin at all
     * means exactly that: this visit didn't begin from anywhere the
     * fountain can send the player back to.
     */
    public static void rememberVisitOrigin(ServerPlayer player, ResourceKey<Level> dimension, Vec3 pos) {
        CompoundTag data = modData(player);
        putLocation(data, TAG_VISIT_ORIGIN_DIM, TAG_VISIT_ORIGIN_X, TAG_VISIT_ORIGIN_Y, TAG_VISIT_ORIGIN_Z, dimension, pos);
        saveModData(player, data);
    }

    /**
     * Called only from {@link #onRespawnPosition} (a death boundary): a
     * death never calls {@link #rememberVisitOrigin} itself, but without
     * this, a visit origin recorded by an EARLIER successful Tomb/Scroll
     * use would still be sitting in persisted NBT from before the death
     * and get reused by {@link #resolveFountainExit} as if it were still
     * current -- exactly the stale-origin case the fountain's fallback
     * policy is supposed to prevent. The Tomb's own round-trip target
     * ({@link #rememberTombReturn}) is a completely separate store and is
     * deliberately left untouched here.
     */
    private static void clearVisitOrigin(ServerPlayer player) {
        CompoundTag data = modData(player);
        data.remove(TAG_VISIT_ORIGIN_DIM);
        data.remove(TAG_VISIT_ORIGIN_X);
        data.remove(TAG_VISIT_ORIGIN_Y);
        data.remove(TAG_VISIT_ORIGIN_Z);
        saveModData(player, data);
    }

    /**
     * Separate storage from {@link #rememberVisitOrigin}: this is the
     * Tomb of Home Portal's own "take me back where I was" target, read
     * only by {@link #resolveTombReturn} when the Tomb is used again from
     * inside the player's own island -- never consulted by the fountain.
     */
    public static void rememberTombReturn(ServerPlayer player, ResourceKey<Level> dimension, Vec3 pos) {
        CompoundTag data = modData(player);
        putLocation(data, TAG_TOMB_RETURN_DIM, TAG_TOMB_RETURN_X, TAG_TOMB_RETURN_Y, TAG_TOMB_RETURN_Z, dimension, pos);
        saveModData(player, data);
    }

    private static void putLocation(CompoundTag data, String dimKey, String xKey, String yKey, String zKey,
                                      ResourceKey<Level> dimension, Vec3 pos) {
        data.putString(dimKey, dimension.location().toString());
        data.putInt(xKey, BlockPos.containing(pos).getX());
        data.putInt(yKey, BlockPos.containing(pos).getY());
        data.putInt(zKey, BlockPos.containing(pos).getZ());
    }

    /**
     * Where the island's exit fountain should send a player: wherever
     * their current visit to this island began (see
     * {@link #rememberVisitOrigin}), if that location still has a safe
     * place to stand; otherwise a bed-then-world-spawn fallback restricted
     * to the Overworld (see {@link #resolveBedOrOverworldSpawn}). A
     * missing OR now-unsafe origin both fall straight through to that
     * fallback -- never a stale death/Nether-portal/anchor location,
     * since none of those are ever written to the visit-origin tag.
     */
    public static DimensionTransition resolveFountainExit(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server != null) {
            CompoundTag data = modData(player);
            Optional<BlockPos> safeOrigin = resolveSafeRememberedLocation(
                    server, data, TAG_VISIT_ORIGIN_DIM, TAG_VISIT_ORIGIN_X, TAG_VISIT_ORIGIN_Y, TAG_VISIT_ORIGIN_Z);
            if (safeOrigin.isPresent()) {
                ServerLevel originLevel = server.getLevel(levelKey(data.getString(TAG_VISIT_ORIGIN_DIM)));
                return new DimensionTransition(
                        originLevel, Vec3.atBottomCenterOf(safeOrigin.get()), Vec3.ZERO,
                        player.getYRot(), player.getXRot(), DimensionTransition.PLAY_PORTAL_SOUND);
            }
        }
        return resolveBedOrOverworldSpawn(player);
    }

    /**
     * The Tomb of Home Portal's own round-trip target: empty when nothing
     * has been recorded yet, the recorded dimension isn't loaded, or the
     * recorded spot is no longer safe to stand on -- in every one of those
     * cases the Tomb simply has no return trip to offer, it never falls
     * back to the fountain's bed/spawn fallback (that fallback is the
     * fountain's own policy, not the Tomb's).
     */
    public static Optional<DimensionTransition> resolveTombReturn(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return Optional.empty();
        }
        CompoundTag data = modData(player);
        return resolveSafeRememberedLocation(server, data, TAG_TOMB_RETURN_DIM, TAG_TOMB_RETURN_X, TAG_TOMB_RETURN_Y, TAG_TOMB_RETURN_Z)
                .map(pos -> new DimensionTransition(
                        server.getLevel(levelKey(data.getString(TAG_TOMB_RETURN_DIM))), Vec3.atBottomCenterOf(pos), Vec3.ZERO,
                        player.getYRot(), player.getXRot(), DimensionTransition.PLAY_PORTAL_SOUND));
    }

    private static Optional<BlockPos> resolveSafeRememberedLocation(
            MinecraftServer server, CompoundTag data, String dimKey, String xKey, String yKey, String zKey) {
        if (!data.contains(dimKey)) {
            return Optional.empty();
        }
        ServerLevel level = server.getLevel(levelKey(data.getString(dimKey)));
        if (level == null) {
            return Optional.empty();
        }
        BlockPos pos = new BlockPos(data.getInt(xKey), data.getInt(yKey), data.getInt(zKey));
        return isSafeStandingSpot(level, pos) ? Optional.of(pos) : Optional.empty();
    }

    private static ResourceKey<Level> levelKey(String locationString) {
        return ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(locationString));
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
     * A sturdy, non-hazardous top face directly below for actual standing
     * support, plus a real collision check against the player's own
     * bounding box for feet/head clearance -- two per-block
     * {@code blocksMotion()} checks is too coarse on both ends: it would
     * accept an open ledge with no floor at all (a fall), a lava/fire
     * block at any of the three positions (not itself solid, so it passes
     * blocksMotion() too), or a block whose actual collision shape only
     * partially fills the space (e.g. a fence, which blocksMotion()
     * reports as fully solid despite its own hitbox not spanning the whole
     * block -- a real {@link Level#noCollision} check against the
     * player's own box is what actually answers "does this fit", not an
     * approximation of one block's state).
     */
    public static boolean isSafeStandingSpot(ServerLevel level, BlockPos feet) {
        BlockPos head = feet.above();
        BlockPos floor = feet.below();
        if (isHazardous(level, feet) || isHazardous(level, head) || isHazardous(level, floor)) {
            return false;
        }
        if (level.getBlockState(feet).is(Blocks.NETHER_PORTAL) || level.getBlockState(head).is(Blocks.NETHER_PORTAL)) {
            return false;
        }
        if (level.getBlockState(feet).is(Blocks.END_PORTAL) || level.getBlockState(head).is(Blocks.END_PORTAL)) {
            return false;
        }
        if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
            return false;
        }
        return level.noCollision(standingBoundingBox(feet));
    }

    /**
     * The actual player standing dimensions ({@link Player#STANDING_DIMENSIONS},
     * 0.6 wide, 1.8 tall), centered on {@code feet}. Exposed so a GameTest
     * fixture can pin the exact bounds this check uses directly, since a
     * single stock block's collision shape can't isolate the narrow margin
     * between a too-narrow hardcoded box and the real player width on its
     * own.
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
