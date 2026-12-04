# Overworld Nether-floor terrain preview (MINECRAFT-601)

Opt-in world-generation slice: below Y=0 in the Overworld, stone/deepslate
are replaced with Nether-style materials (netherrack, with soul sand and
blackstone patches). Above Y=0, generation is unchanged. The Nether and the
End are completely untouched. No new mobs, structures, biomes, or gameplay
rules — materials only, per the ticket's "keep first slice simple" scope.

Built against the real MINECRAFT-600 baseline at commit
`c6370ba24edc009490a477bb50f000f7f1ef05ce` on `origin/main` (verified via
`git ls-remote` + `git rev-parse`, matching John's comment on
MINECRAFT-601 clearing the scaffold hold). Portal-routing work stays in
MINECRAFT-602, not here.

## What this slice adds

- `data/personalendislands/worldgen/noise_settings/nether_floor_overworld.json`:
  the real vanilla 1.21.1 `overworld.json` (extracted byte-for-byte from an
  actual decompiled NeoForge 1.21.1 client jar found on this machine at
  `/tmp/minecraft-563-review-gradle/.../minecraft_1.21.1_client.jar` — not
  reconstructed from memory), with every field (`noise`, `noise_router`,
  `sea_level`, `spawn_target`, `aquifers_enabled`, `ore_veins_enabled`,
  `default_block`/`default_fluid`) carried over unmodified. Only
  `surface_rule` is restructured: the extracted vanilla `sequence` had 3
  entries (`[bedrock, above_preliminary_surface, deepslate_transition]`);
  this file keeps `bedrock` as a shared top-level entry, then splits the
  other two into a `minecraft:y_above` (anchor `{"absolute": 0}`) condition
  — true branch runs the two original vanilla entries unchanged (falling
  back to `minecraft:stone`, matching vanilla's own `default_block`
  fallback), false branch runs a Nether-floor material sequence (soul sand
  / blackstone patches via vanilla's own `minecraft:soul_sand_layer` /
  `minecraft:gravel_layer` noise ids, defaulting to netherrack).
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

## Testing

Built and run in this environment following `.github/workflows/build.yml`'s
own recipe: cloned the pinned `TeamGalacticraft/mojarn` (`beb2addf`) and
`TeamGalacticraft/DynamicDimensions` (`cb83d221`) sources, published
DynamicDimensions `0.10.0+cb83d221-dirty` to `mavenLocal`, then:

- `./gradlew build -Pdynamicdimensions_version=0.10.0+cb83d221-dirty` —
  **BUILD SUCCESSFUL**. Jar: `build/libs/personalendislands-0.1.0.jar`,
  sha256 `47ed13af6ff6af206a6451cf556bb446d4f1a4717e3418bf8a56d1c6b880e39f`.
- `./gradlew runGameTestServer -Pdynamicdimensions_version=0.10.0+cb83d221-dirty` —
  16 tests ran, 5 failed. The 5 failures are **exactly** the pre-existing,
  documented FakePlayer/null-channel limitation this fixture's own CI
  step (`Verify GameTest failures match the known FakePlayer limitation
  exactly`) already expects and allows
  (`fountainentryredirectsbutunrelatedtransferdoesnot`,
  `markersurvivesunloadandreload`, `netherportalinoverworldtargetsownisland`,
  `twoplayersgetseparateislands`,
  `visitorisadventureonforeignislandandsurvivalonleaving`) — none of this
  slice's own 3 tests are in that set:
  - `belowZeroIsNetherFloorAboveZeroStaysVanilla`: **PASSED** — Y=-1 and
    Y=-40 are Nether-floor material; Y=70 is not.
  - `seamIsConsistentAcrossNeighboringChunks`: **PASSED** — x=15/x=16 (a
    chunk boundary) both resolve to Nether-floor material at Y=-1, since
    the boundary condition keys only on world Y, never chunk-local
    coordinates.
  - `presetLeavesNetherAndEndOnVanillaSettings`: **PASSED** — the preset's
    `the_nether`/`the_end` `LevelStem`s report `NoiseBasedChunkGenerator
    #stable(...)` true against vanilla's own `NoiseGeneratorSettings.NETHER`
    / `.END` resource keys.

Not covered here (needs a real client, same limitation `IslandGameTests`
already documents): visually confirming the World Type picker shows "Overworld
(Nether Floor Preview)" and manually walking a fresh world's Y=0 seam.
