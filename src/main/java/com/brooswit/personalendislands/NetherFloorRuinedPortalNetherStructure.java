package com.brooswit.personalendislands;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalStructure;

/**
 * MINECRAFT-613: a dimension-gated subclass of vanilla {@code
 * RuinedPortalStructure} (not final, unlike {@code JigsawStructure} --
 * subclassing directly is possible here). Per Jira comment 57569 ("verify
 * the new starts cannot run in the real Nether, it shares the same
 * biomes"): this structure's own {@code biomes} field reuses vanilla's
 * real {@code #minecraft:has_structure/ruined_portal_nether} tag (the same
 * {@code #minecraft:is_nether} biome set the real Nether itself carries),
 * so a biome check alone cannot distinguish this preset from the real
 * Nether -- the same reasoning {@link NetherFloorFortressStructure} and
 * {@link NetherFloorNetherFossilStructure} already document for their own
 * gates. {@code findGenerationPoint} adds that one gate, then delegates to
 * {@code super.findGenerationPoint} unmodified -- 100% of vanilla's own
 * ruined-portal piece/template logic is reused; only placement eligibility
 * is restricted.
 *
 * <p>This preset's own structure JSON ({@code
 * nether_floor_ruined_portal_nether.json}) additionally sets {@code
 * placement: underground} instead of vanilla's {@code in_nether} -- see
 * that JSON file and {@code docs/overworld-nether-floor-structures.md} for
 * why ({@code in_nether}'s own vertical placement is hardcoded in Java to
 * a fixed Y=27-100 band, entirely above this preset's seam).
 */
public final class NetherFloorRuinedPortalNetherStructure extends RuinedPortalStructure {

    public static final MapCodec<NetherFloorRuinedPortalNetherStructure> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                            settingsCodec(instance),
                            ExtraCodecs.nonEmptyList(RuinedPortalStructure.Setup.CODEC.listOf()).fieldOf("setups").forGetter(s -> s.setups))
                    .apply(instance, NetherFloorRuinedPortalNetherStructure::new));

    private final List<RuinedPortalStructure.Setup> setups;

    public NetherFloorRuinedPortalNetherStructure(Structure.StructureSettings settings, List<RuinedPortalStructure.Setup> setups) {
        super(settings, setups);
        this.setups = setups;
    }

    @Override
    public Optional<Structure.GenerationStub> findGenerationPoint(Structure.GenerationContext context) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator generator)
                || !generator.stable(NetherFloorOverworldPreset.SETTINGS_KEY)) {
            return Optional.empty();
        }
        return super.findGenerationPoint(context);
    }

    @Override
    public StructureType<?> type() {
        return ModStructureTypes.NETHER_FLOOR_RUINED_PORTAL_NETHER.get();
    }
}
