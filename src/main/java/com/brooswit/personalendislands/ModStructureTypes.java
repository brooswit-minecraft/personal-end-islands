package com.brooswit.personalendislands;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registers {@link NetherFloorFortressStructure}'s and {@link
 * NetherFloorNetherFossilStructure}'s codecs into vanilla's own
 * {@code worldgen/structure_type} registry (the registry backing the same
 * dispatch vanilla's own structure types like {@code minecraft:fortress}
 * live in), the same registration pattern {@link ModDensityFunctions} and
 * {@link ModChunkGenerators} already use for their own registries --
 * this is what lets this preset's own structure JSON files reference
 * {@code "type": "personalendislands:nether_floor_fortress"} and
 * {@code "type": "personalendislands:nether_floor_nether_fossil"}.
 *
 * <p>Unlike those two registries ({@code Registry<MapCodec<? extends ...>>}),
 * {@code Registries.STRUCTURE_TYPE} is a {@code Registry<StructureType<?>>}
 * directly -- {@link StructureType} is itself just a one-method
 * (@code codec()}) wrapper, so each entry here is a small lambda rather
 * than a bare {@code MapCodec} reference.
 */
public final class ModStructureTypes {

    private static final DeferredRegister<StructureType<?>> STRUCTURE_TYPES =
            DeferredRegister.create(Registries.STRUCTURE_TYPE, PersonalEndIslandsMod.MODID);

    public static final DeferredHolder<StructureType<?>, StructureType<NetherFloorFortressStructure>> NETHER_FLOOR_FORTRESS =
            STRUCTURE_TYPES.register("nether_floor_fortress", () -> () -> NetherFloorFortressStructure.CODEC);

    public static final DeferredHolder<StructureType<?>, StructureType<NetherFloorNetherFossilStructure>> NETHER_FLOOR_NETHER_FOSSIL =
            STRUCTURE_TYPES.register("nether_floor_nether_fossil", () -> () -> NetherFloorNetherFossilStructure.CODEC);

    public static final DeferredHolder<StructureType<?>, StructureType<NetherFloorBastionRemnantStructure>> NETHER_FLOOR_BASTION_REMNANT =
            STRUCTURE_TYPES.register("nether_floor_bastion_remnant", () -> () -> NetherFloorBastionRemnantStructure.CODEC);

    public static final DeferredHolder<StructureType<?>, StructureType<NetherFloorRuinedPortalNetherStructure>> NETHER_FLOOR_RUINED_PORTAL_NETHER =
            STRUCTURE_TYPES.register("nether_floor_ruined_portal_nether", () -> () -> NetherFloorRuinedPortalNetherStructure.CODEC);

    private ModStructureTypes() {
    }

    public static void register(IEventBus modEventBus) {
        STRUCTURE_TYPES.register(modEventBus);
    }
}
