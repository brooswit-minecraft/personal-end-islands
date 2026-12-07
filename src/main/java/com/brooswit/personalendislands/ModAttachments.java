package com.brooswit.personalendislands;

import com.mojang.serialization.Codec;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Durable, per-chunk decoration markers, backed by NeoForge's own data
 * attachment system rather than in-memory state. A chunk's attachment is
 * serialized with the chunk itself (and copied from {@code ProtoChunk} to
 * {@code LevelChunk} on promotion), so it survives a server restart.
 *
 * <p>Review follow-up (comment 57332): {@link NetherFloorGlowstoneHandler}
 * originally tracked pending decoration purely in a volatile, in-memory
 * per-level queue, keyed off {@code ChunkEvent.Load#isNewChunk()}. Since
 * vanilla only ever reports a chunk as new the one time it's first
 * generated, a chunk that unloaded (or a server that stopped) before its
 * turn in the one-per-tick drain came up would never be reconsidered --
 * permanently skipping required decoration. Keying "has this chunk been
 * decorated yet" off this durable attachment instead of the one-shot
 * "is this new" event flag means every future load of an undecorated
 * chunk re-queues it, so a lost or delayed decoration is always retried,
 * never silently dropped.
 */
public final class ModAttachments {

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, PersonalEndIslandsMod.MODID);

    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> NETHER_FLOOR_GLOWSTONE_DECORATED =
            ATTACHMENT_TYPES.register(
                    "nether_floor_glowstone_decorated",
                    () -> AttachmentType.builder(() -> Boolean.FALSE).serialize(Codec.BOOL).build());

    /**
     * MINECRAFT-612 review follow-up: {@code false} ("no seal pending") by
     * default so a chunk generated before this feature existed -- which
     * never has this attachment explicitly set -- is never touched; only
     * {@link NetherFloorBedrockFloorHandler#onChunkLoad} setting this
     * {@code true} at an actual {@code isNewChunk()} generation event ever
     * marks a chunk as needing the bedrock-floor seal. Unlike
     * {@link #NETHER_FLOOR_GLOWSTONE_DECORATED}'s "undecorated" default
     * (safe to retrofit -- glowstone is purely additive), this default
     * must never cause a retrofit onto an existing save, so it is
     * deliberately the opposite polarity: {@code false} means nothing to
     * do, not "not yet done".
     */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> NETHER_FLOOR_BEDROCK_SEAL_PENDING =
            ATTACHMENT_TYPES.register(
                    "nether_floor_bedrock_seal_pending",
                    () -> AttachmentType.builder(() -> Boolean.FALSE).serialize(Codec.BOOL).build());

    /**
     * MINECRAFT-612 review follow-up (opus self-review, comment 57533):
     * same no-retrofit-safe {@code false}-by-default polarity as
     * {@link #NETHER_FLOOR_BEDROCK_SEAL_PENDING}, for
     * {@link NetherFloorGlowstoneHandler}'s route-(2) native-decoration
     * cleanup. An earlier head tracked "is this chunk fresh enough for
     * that cleanup" in a volatile, in-memory set keyed off
     * {@code isNewChunk()} -- lost exactly like {@code
     * NETHER_FLOOR_GLOWSTONE_DECORATED}'s own pre-durable-attachment
     * history (this class's own Javadoc) if the server stopped before
     * the deferred decoration tick ran: the chunk reloads with
     * {@code isNewChunk()} now false, the volatile marker gone, so the
     * native cleanup would be skipped and the chunk marked decorated
     * permanently. Durable here means that loss is impossible: only an
     * actual {@code isNewChunk()} event ever sets this {@code true}, and
     * it stays {@code true} -- surviving a restart -- until the cleanup
     * it marks actually runs.
     */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> NETHER_FLOOR_GLOWSTONE_NATIVE_CLEANUP_PENDING =
            ATTACHMENT_TYPES.register(
                    "nether_floor_glowstone_native_cleanup_pending",
                    () -> AttachmentType.builder(() -> Boolean.FALSE).serialize(Codec.BOOL).build());

    private ModAttachments() {
    }

    public static void register(IEventBus modEventBus) {
        ATTACHMENT_TYPES.register(modEventBus);
    }
}
