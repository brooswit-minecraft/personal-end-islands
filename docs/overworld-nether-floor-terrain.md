# Overworld Nether-floor terrain preview (MINECRAFT-601)

Opt-in world-generation slice: below Y=0 in the Overworld, both the
**materials** (stone/deepslate → netherrack, with soul sand and blackstone
patches) and the **cave/terrain shape** (vanilla Overworld's own cave
density → a Nether-cavern-style density) change. Above Y=0, generation is
unchanged. The Nether and the End are completely untouched. No new mobs,
structures, biomes, or gameplay rules — per the ticket's "keep first slice
simple" scope.

Built against the real MINECRAFT-600 baseline at commit
`c6370ba24edc009490a477bb50f000f7f1ef05ce` on `origin/main` (verified via
`git ls-remote` + `git rev-parse`). Portal-routing work stays in
MINECRAFT-602, not here.

**Revision history on this PR:** the first head (158b318) only swapped
surface materials below Y=0 while reusing vanilla Overworld's own density
function for cave shape. Review (comment 57292) correctly flagged this as
not meeting "Nether-style underground terrain" — materials only, shape
unchanged. This revision fixes that: `noise_router.final_density` now
branches by Y so the actual 3D density differs below the boundary, and a
new GameTest (`belowZeroTerrainShapeDiffersFromVanillaOverworldGeometry`)
regression-guards it.

## What this slice adds

- `data/personalendislands/worldgen/noise_settings/nether_floor_overworld.json`:
  built from the real vanilla 1.21.1 `overworld.json` and `nether.json`
  (extracted byte-for-byte from an actual decompiled NeoForge 1.21.1 client
  jar found on this machine — not reconstructed from memory). Two things
  are overridden, everything else (`noise`, the rest of `noise_router`,
  `sea_level`, `spawn_target`, `aquifers_enabled`, `ore_veins_enabled`,
  `default_block`/`default_fluid`) is carried over unmodified from vanilla
  Overworld:
  - **`surface_rule`**: the extracted vanilla `sequence` had 3 entries
    (`[bedrock, above_preliminary_surface, deepslate_transition]`); this
    file keeps `bedrock` as a shared top-level entry, then splits the other
    two into a `minecraft:y_above` (anchor `{"absolute": 0}`) condition —
    true branch runs the two original vanilla entries unchanged (falling
    back to `minecraft:stone`, matching vanilla's own `default_block`
    fallback), false branch runs a Nether-floor material sequence (soul
    sand / blackstone patches via vanilla's own `minecraft:soul_sand_layer`
    / `minecraft:gravel_layer` noise ids, defaulting to netherrack).
  - **`noise_router.final_density`**: a `minecraft:range_choice` (keyed on
    a `y_clamped_gradient` that reads 0 below Y=-4 and 1 at/above Y=0)
    picks between vanilla Overworld's own `final_density` expression
    (Y≥0, unchanged — this is what keeps Y≥0 terrain *shape* provably
    identical to vanilla) and a Nether-cavern density (Y<0). The Y<0 branch
    reuses vanilla Nether's exact `final_density` *structure*
    (`squeeze(0.64 * interpolated(blend_density(floor_ramp + ceiling_ramp *
    base_3d_noise)))`, referencing vanilla's real, registered
    `minecraft:nether/base_3d_noise` density function for the actual noise)
    but with its two `y_clamped_gradient` anchors **rescaled** from
    Nether's native 0..128 vertical window to this file's -64..0 window
    (floor ramp `-64..-48`, ceiling ramp `-16..0`) — Nether's own anchors
    are hard-coded for its own absolute Y range and can't be reused
    verbatim outside it (confirmed empirically: an earlier attempt using
    Nether's literal anchors produced almost no shape divergence from
    vanilla Overworld, since Nether's gradients just saturate to a
    constant outside their native window). This rescaling is this slice's
    own authored tuning, not a vanilla value — everything else in the
    branch (the structure, the multipliers, the base noise function) is
    vanilla Nether's real formula unchanged.
- `data/personalendislands/worldgen/world_preset/nether_floor_overworld.json`:
  a new World Type whose `minecraft:overworld` entry points at the settings
  above, and whose `minecraft:the_nether` / `minecraft:the_end` entries are
  vanilla's own `minecraft:nether` / `minecraft:end` type+settings,
  unmodified (structure also diffed against the real extracted
  `data/minecraft/worldgen/world_preset/normal.json`) — this is what keeps
  the real Nether and End untouched.
- `data/minecraft/tags/worldgen/world_preset/normal.json`: adds this
  preset's id to the vanilla `#minecraft:normal` tag so it shows up as a
  cyclable "World Type" at world creation. **Tags merge additively across
  datapacks** (not a full-body replace), so this cannot drop or reorder
  vanilla's own `minecraft:normal` / `flat` / `large_biomes` / `amplified`
  / `single_biome_surface` entries (confirmed against the real extracted
  tag file).
- `assets/personalendislands/lang/en_us.json`: new file (none existed in
  this mod before), so no merge risk — just the preset's display
  name/description keys.
- `gametest/NetherFloorOverworldGameTests.java`: see "Testing" below.

Opt-in by construction: the new generator only activates when a player
explicitly picks this World Type at world creation. It is never applied to
an existing save, and never alters `minecraft:overworld`'s own noise
settings resource (a different, untouched file).

## Integration notes

- Mod id/package/GameTest convention were confirmed directly against the
  real baseline, not guessed: mod id `personalendislands`, group
  `com.brooswit.personalendislands`, GameTest convention
  (`@GameTestHolder(PersonalEndIslandsMod.MODID)`,
  `@PrefixGameTestTemplate(false)`) matching
  `src/main/java/com/brooswit/personalendislands/gametest/IslandGameTests.java`
  exactly.
- No `PersonalEndIslandsMod` constructor change was needed — world
  presets/noise settings/tags are pure datapack resources, picked up by
  resource loading with no registration call. This keeps the terrain
  change in files MINECRAFT-600/602 never touch.
- `ChunkGenerator#getBaseColumn` does **not** apply `surface_rule` (it only
  samples raw density against `default_block`) — an earlier draft of the
  GameTest fixture used it and got uniform `minecraft:stone` back,
  incorrectly looking like a bug in the data file. Fixed by loading a real
  throwaway dynamic dimension with our actual registered generator (via
  `DynamicDimensionRegistry`, same mechanism `IslandGenerator` uses) and
  forcing full chunk generation (`ChunkSource#getChunk(x, z,
  ChunkStatus.FULL, true)`) before querying blocks — this exercises noise +
  surface rules + carvers for real.
- With real cave density below Y=0, a fixed-coordinate block check is no
  longer reliable (a given column can legitimately be open air). The
  materials/seam tests scan a column and check every *solid* block found,
  rather than asserting one fixed Y is always solid.
- Known, intentionally out-of-scope follow-up: aquifers (`aquifers_enabled`
  is inherited as `true` from vanilla Overworld) can still place water
  pockets below Y=0 alongside the Nether-style blocks/caverns. Real Nether
  terrain has no water aquifers. Not addressed here — doesn't block the
  stated acceptance criteria (materials + shape below Y=0, Y≥0/Nether/End
  untouched) and is flagged for a follow-up ticket if it matters visually.

## Testing

Built and run in this environment following `.github/workflows/build.yml`'s
own recipe: cloned the pinned `TeamGalacticraft/mojarn` (`beb2addf`) and
`TeamGalacticraft/DynamicDimensions` (`cb83d221`) sources, published
DynamicDimensions `0.10.0+cb83d221-dirty` to `mavenLocal`, then:

- `./gradlew build -Pdynamicdimensions_version=0.10.0+cb83d221-dirty` —
  **BUILD SUCCESSFUL**. Jar: `build/libs/personalendislands-0.1.0.jar`,
  sha256 `4c318abd6ec2cee67948b15523d29f4b244c10a1fa73101f94c0e22fe3b2129a`.
- `./gradlew runGameTestServer -Pdynamicdimensions_version=0.10.0+cb83d221-dirty` —
  17 tests ran, 5 failed. The 5 failures are **exactly** the pre-existing,
  documented FakePlayer/null-channel limitation this fixture's own CI
  step (`Verify GameTest failures match the known FakePlayer limitation
  exactly`) already expects and allows
  (`fountainentryredirectsbutunrelatedtransferdoesnot`,
  `markersurvivesunloadandreload`, `netherportalinoverworldtargetsownisland`,
  `twoplayersgetseparateislands`,
  `visitorisadventureonforeignislandandsurvivalonleaving`) — none of this
  slice's own 4 tests are in that set:
  - `belowZeroIsNetherFloorAboveZeroStaysVanilla`: **PASSED** — scans
    columns below Y=0; every solid block found is netherrack/soul
    sand/blackstone/bedrock (never vanilla stone/deepslate); Y=70 is not
    Nether-floor material.
  - `seamIsConsistentAcrossNeighboringChunks`: **PASSED** — x=15/x=16 (a
    chunk boundary) never resolve to a vanilla solid below Y=0 on either
    side, since the boundary logic keys only on world Y, never chunk-local
    coordinates.
  - `belowZeroTerrainShapeDiffersFromVanillaOverworldGeometry`: **PASSED**
    (new, added per review 57292) — samples a 8×8×9 grid of columns below
    Y=0 against both our registered generator and a second, pure-vanilla
    `minecraft:overworld` generator (same biome source/seed) loaded in a
    separate throwaway dynamic dimension; requires solid/air to disagree
    in at least 10% of sampled points, proving the cave *shape* actually
    changed, not just the materials. (An earlier attempt that reused
    Nether's literal `final_density` anchors unscaled only reached ~5%
    divergence and correctly failed this test — see the rescaling note
    above.)
  - `presetLeavesNetherAndEndOnVanillaSettings`: **PASSED** — the preset's
    `the_nether`/`the_end` `LevelStem`s report `NoiseBasedChunkGenerator
    #stable(...)` true against vanilla's own `NoiseGeneratorSettings.NETHER`
    / `.END` resource keys.

Not covered here (needs a real client, same limitation `IslandGameTests`
already documents): visually confirming the World Type picker shows
"Overworld (Nether Floor Preview)" and manually walking a fresh world's
Y=0 seam.
