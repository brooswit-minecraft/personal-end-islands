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

    private ModAttachments() {
    }

    public static void register(IEventBus modEventBus) {
        ATTACHMENT_TYPES.register(modEventBus);
    }
}
