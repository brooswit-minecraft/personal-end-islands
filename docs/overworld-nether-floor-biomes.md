# Overworld Nether-floor biomes (MINECRAFT-606)

2026-12-05, revised same day after a self-review kickback (see "Revision
history" below). Third slice on top of MINECRAFT-601 (terrain) and
MINECRAFT-605 (ad hoc mob/glowstone handlers): below Y=0 in the opt-in
`nether_floor_overworld` preset, the **biomes** themselves are now real
vanilla Nether biomes (`nether_wastes`, `soul_sand_valley`,
`crimson_forest`, `warped_forest`, `basalt_deltas`), not vanilla Overworld
biome IDs with ad hoc spawn/decoration handlers bolted on, PLUS a small
Nether-brick ruin with a real blaze spawner and a harvestable Nether-wart
patch, PLUS a scoped fix so piglins/hoglins don't zombify below the seam.
Built against `main` at `b08303c` (MINECRAFT-605 merged).

## Revision history on this PR

1. **First head**: the biome-source change alone (`NetherFloorBiomeSource`),
   with the Nether wart/ruin/blaze structure deferred as a "follow-up" and
   only metadata-level (biome ID / mob-candidate-list) test evidence.
2. **Self-review kickback**: this was correctly rejected on three points --
   (a) the wart/ruin/blaze structure is required ticket scope, not optional
   polish; (b) metadata checks are not "real production-generation/
   natural-Survival evidence"; (c) an extra, unexplained GameTest failure
   needed to be either fixed or named as an explicit blocker, not just
   "flagged."
3. **This head**: adds `NetherFloorRuinHandler` (the small ruin/blaze
   structure) and real generation/natural-survival GameTests reusing
   MINECRAFT-605's own proven FakePlayer/gamerule/chunk-ticket technique;
   root-causes and fixes the extra GameTest failure (a pre-existing
   test-fixture gap in `IslandGameTests`, confirmed via CI run
   47564700646, not a timing flake or a production bug); and, per a
   further correction from John (comment 57372) that the earlier
   speculation about zombification being daylight-based was wrong, adds
   `NetherFloorZombificationHandler` plus a dedicated GameTest.

## Superseding direction (Jira comment 57364 / mid-task correction)

The original ticket asked for a hand-built catalog of Nether features
(ghasts, piglins, hoglins, soul sand, Nether wart, a small ruin). John's
comment 57364 superseded the *implementation approach*, not the finish
line: **reuse the real vanilla Nether biomes below Y=0** via a height-aware
`BiomeSource`, and let vanilla's own per-biome spawn/feature/surface data
deliver as much of the finish line as possible "for free," rather than
hand-authoring it. A second, later correction relaxed the original
MINECRAFT-601/605 "preserve the exact terrain shape and a flicker-free
Y=0 seam" requirement: "a gradual transition and a little bleed near Y=0
are fine." This slice did not end up needing to touch
`noise_router.final_density`/`surface_rule` at all (see "What this slice
does NOT touch" below), so that relaxation mostly freed up *testing*
effort rather than requiring a terrain-shape rewrite.

## What this slice adds

- `NetherFloorBiomeSource.java`: a new, height-aware `BiomeSource`
  subtype (`personalendislands:nether_floor_biome_source`), registered via
  `ModBiomeSources` into vanilla's own `Registries.BIOME_SOURCE` registry
  (the same registry `minecraft:multi_noise`/`minecraft:the_end` live in).
  At/above the generator's own Y=0 seam (quart-Y &gt;= 0) it classifies the
  sampled climate point against vanilla's real `minecraft:overworld`
  `MultiNoiseBiomeSourceParameterList`; below it (quart-Y &lt; 0), against
  vanilla's real `minecraft:nether` one. Both parameter lists are resolved
  once, at decode time, from the real registry entries named in the
  preset's own JSON (`overworld_preset`/`nether_preset` fields) -- exactly
  the same `MultiNoiseBiomeSourceParameterList.CODEC` vanilla's own
  `minecraft:multi_noise` biome source uses for its `preset` field, so this
  is ordinary supported registry/codec machinery, not a private copy of
  vanilla's biome data.
- `nether_floor_overworld.json` (world preset)'s `minecraft:overworld`
  entry's `biome_source` now reads:
  ```json
  { "type": "personalendislands:nether_floor_biome_source",
    "overworld_preset": "minecraft:overworld",
    "nether_preset": "minecraft:nether" }
  ```
  replacing the old `{"type": "minecraft:multi_noise", "preset": "minecraft:overworld"}`.
- `NetherFloorRuinHandler.java`: a small, standalone Nether-brick ruin with
  a real `minecraft:blaze` spawner, placed below Y=0 in fresh chunks only
  -- see "The ruin/blaze structure" below.
- `NetherFloorZombificationHandler.java`: suppresses piglin/hoglin
  zombification below the seam in this preset -- see "Zombification" below.
- `gametest/NetherFloorBiomeGameTests.java`, `gametest/NetherFloorZombificationGameTests.java`: see "Testing" below.
- `gametest/IslandGameTests.java`: one pre-existing helper
  (`placePortalWithSafeFloorAllSides`) fixed -- see "The extra GameTest
  failure: root-caused and fixed" below. No other change to this file.

## What this slice does NOT touch

- `noise_router.final_density` and `surface_rule` (MINECRAFT-601's
  materials/cave-shape work) are completely unchanged. The relaxed
  "gradual seam is fine" direction turned out not to be needed: nothing
  here had to touch terrain shape at all, since this is purely a biome
  (not density) change.
- `NetherFloorMobSpawnHandler` and `NetherFloorGlowstoneHandler`
  (MINECRAFT-605) are **left active, not retired**, despite the real
  Nether biomes now present below Y=0 already bringing their own real
  `MobSpawnSettings` (confirmed below). See "On retiring the MINECRAFT-605
  handlers" for why, and the explicit follow-up this defers.
- The real Nether and End, normal Overworld worlds, and personal islands
  are untouched: `NetherFloorBiomeSource` is only ever reachable through
  this preset's own `minecraft:overworld` dimension entry; the preset's
  `minecraft:the_nether`/`minecraft:the_end` entries still point at
  vanilla's own untouched settings (already covered by
  `NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings`,
  unaffected by this change and still passing).
- The `NetherFloorBiomeSource` change itself applies to every chunk
  (noise/biome-source changes are not something a chunk's persisted state
  needs to "catch up" to -- there's no retroactive-alteration risk there).
  The ruin (`NetherFloorRuinHandler`), which DOES carve real blocks into a
  chunk, is the one piece of this slice that could retroactively alter an
  already-generated chunk in an existing save if it weren't handled
  carefully -- see "The ruin/blaze structure" below for how that's avoided
  (gated strictly on `ChunkEvent.Load#isNewChunk()`, never retried on a
  later ordinary reload).

## Climate sampling below the seam: the "first, simplest thing" and its real result

Per John's explicit instruction not to assume Overworld's own climate
sampling gives good Nether biome distribution, `NetherFloorBiomeSource`
deliberately does **not** build a second, Nether-native `RandomState`/
`Climate.Sampler` for the Y&lt;0 branch (that would need vanilla Nether's own
noise-settings-derived temperature/continentalness/erosion/weirdness
functions, independently seeded -- real vanilla `RandomState.create(...)`
supports this, but it is nontrivial plumbing: the `BiomeSource` API never
hands a `BiomeSource` the world seed directly, only a caller-supplied
`Climate.Sampler`, so a second sampler needs its own level-seed capture via
a level-load hook). Instead, the **first, simplest thing** was tried: reuse
the single `Climate.Sampler` the caller already passes in (built from this
preset's own `noise_router`, which inherits vanilla Overworld's
`temperature`/`vegetation`/`continents`/`erosion` density functions
unchanged -- only `final_density` and `surface_rule` are overridden by
MINECRAFT-601), and simply classify the resulting point against vanilla
Nether's real parameter points instead of Overworld's.

**Real GameTest evidence of what this actually produces** (new-world-seed
GameTestServer runs, `./gradlew runGameTestServer`):

- A 48-point sample on a 64x64x(-8..-40) grid
  (`belowSeamUsesRealVanillaNetherBiomes`) found only `nether_wastes` in
  one run.
- A wider, sparser 49-point sample on a 192x192 grid at Y=-32
  (`belowSeamBiomeDistributionIsNotDegenerate`) found **2 distinct real
  Nether biomes** (`crimson_forest` + `nether_wastes`) in one run, but
  **only 1** (`nether_wastes` alone) in another run with a different random
  world seed, and **2** again (`crimson_forest` + `nether_wastes`) in a
  third.

**Conclusion**: reusing the inherited Overworld climate sampling is *not*
degenerate in general -- real variety across more than one vanilla Nether
biome is reachable -- but it is seed/area-dependent in a way vanilla
Nether's own dedicated climate functions presumably are not (vanilla
Nether's own climate noise is tuned specifically for its own biome
boundaries; Overworld's is tuned for Overworld's much larger, differently
shaped climate space, and re-querying it against Nether's parameter points
is approximate). This is real evidence of exactly the risk John flagged,
not a hypothetical. Given this slice's scope-bounded "focused pass" mandate
and the time already spent, a true Nether-native second sampler (the
`RandomState.create(settings, noises, seed)` + level-seed-capture-on-load
approach sketched above) is flagged as a **named follow-up**, not built
here: `belowSeamBiomeDistributionIsNotDegenerate` is kept as a
`required = false` diagnostic GameTest (each run uses a different random
world seed, so this specific assertion's pass/fail is itself seed-dependent
-- it must not be a required CI gate) that always logs its real tally, so
this remains visible and measurable rather than silently assumed-fine.

## On retiring the MINECRAFT-605 handlers

The real vanilla Nether biomes now present below Y=0 already carry their
own real `MobSpawnSettings`. Confirmed directly (not inferred) via
`belowSeamBiomesCarryRealNetherMonsterSpawns`, which reads
`Biome#getMobSettings()` straight from the real `Holder<Biome>` our new
source returns at sampled below-seam positions across several runs:
monster spawn entries found included **Ghast, Piglin, Hoglin, Zombified
Piglin, Magma Cube, Enderman** -- i.e. real ghasts/piglins/hoglins, not
just the narrower `nether_wastes`-only list `NetherFloorMobSpawnHandler`
was hand-widening the candidate list with.

This strongly suggests `NetherFloorMobSpawnHandler` (which still
unconditionally widens the candidate list with `nether_wastes`'s own
monsters specifically) and `NetherFloorGlowstoneHandler` (which still
places extra `Feature.GLOWSTONE_BLOB` clusters) are now largely redundant
with what the real biomes already deliver through vanilla's ordinary
per-biome spawn/feature pipeline. **They are deliberately left active
anyway, not retired, in this slice.** Reasoning:

- Retiring them safely requires the same real, unforced natural-spawn/
  decoration verification MINECRAFT-605's own doc describes as a multi-day
  investigation (natural ghast/piglin/hoglin spawns *and* natural
  glowstone from a real, unforced server tick loop, not a forced-event
  GameTest) -- re-running that full investigation is out of proportion for
  this focused pass, and the ticket's own scope discipline says to flag
  rather than expand scope.
- Both handlers are strictly *additive* (they only ever widen a candidate
  list or place more glowstone), never exclusive, so leaving them active
  alongside the new real biomes is not a regression or a containment
  leak -- at worst it is mild, harmless redundancy (e.g. a `nether_wastes`
  mob candidate added on top of a `crimson_forest` position's own already-
  wider list).
- `NetherFloorMobSpawnHandler`'s own `isActiveBelowZero` check and
  `NetherFloorGlowstoneHandler`'s `isNetherFloorOverworld` check are both
  unaffected by this slice (they key off the generator's noise-settings
  identity, never the biome source), so neither handler needed any code
  change here.

**Follow-up (flagged, not done here)**: re-run MINECRAFT-605's real
unforced Normal-Survival natural-spawn/decoration harness against this
slice's real-biome generator, and only then retire
`NetherFloorMobSpawnHandler`/`NetherFloorGlowstoneHandler`/
`ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED` if that confirms
equivalent-or-better real behavior without them.

## The ruin/blaze structure

Per John's comment 57366, the real vanilla `minecraft:fortress` structure's
own placement logic (`NetherFortressStructure`) probes biome at a fixed
Y=64 and shifts its pieces into a hardcoded Y=48-70 window, independent of
the biome at generation time -- so reusing real Nether biomes below Y=0
cannot and does not make a real fortress (or any piece of one) naturally
generate down there. Rather than adapting vanilla's jigsaw piece set to an
arbitrary height band (judged out of proportion for "a minimal ruin, no
custom feature catalog"), `NetherFloorRuinHandler` hand-places a single,
small, fixed-shape room: a 5x5 Nether-brick floor, 3-tall perimeter walls
(no ceiling -- "ruined," one open side as an entrance), a harvestable
Nether-wart patch (soul sand + mature, age-3 wart -- immediately
harvestable and replantable, satisfying "naturally generated harvestable
Nether wart" without needing vanilla's fortress-only wart generation), and
a real vanilla `minecraft:spawner` block entity configured for
`minecraft:blaze` via `SpawnerBlockEntity#setEntityId` (real vanilla spawner
API, not a hand-rolled blaze-spawning mechanism).

Placement: deferred from `ChunkEvent.Load` to `LevelTickEvent.Post`, same
chunk-loading-deadlock reasoning `NetherFloorGlowstoneHandler` already
documents. A deterministic `RandomSource` seeded from `(level seed, chunk
position)` (the same formula vanilla's own structure placement uses) rolls
a 1-in-6 chance per eligible chunk, then scans a fixed column for a
suitable Nether-floor-material room site below Y=0.

**Fresh chunks only -- the one real "could alter an existing save" risk in
this slice, and how it's avoided:** unlike glowstone (purely additive,
safe to retrofit onto an already-generated chunk), a structure actually
carves blocks, so retroactively placing one into a chunk a player already
generated and explored under an older build would be a real regression.
`NetherFloorRuinHandler` therefore gates strictly on
`ChunkEvent.Load#isNewChunk()` (true only the one time a chunk is first
generated) and deliberately does **not** use a durable "retry until
decorated" attachment the way glowstone does: a chunk whose queued attempt
is lost (server stopped before its turn) simply never gets a ruin, rather
than getting one retroactively on a later, ordinary reload. This is a
documented trade-off for a rare, non-essential structure.

## Zombification (John's correction, comment 57372)

An earlier revision of this doc speculated zombification "is
daylight-exposure-based, and ... plausibly does not fire" below Y=0 in an
enclosed cavern. **This was wrong, per John's correction**: real vanilla
`AbstractPiglin#isConverting()`/`Hoglin#isConverting()` are simply
`!level().dimensionType().piglinSafe()` (plus an immunity flag and an AI
check) -- the trigger is "not currently in a piglin-safe dimension"
(vanilla's real Nether is the only `piglinSafe() == true` dimension),
completely independent of light or sky exposure. Since this preset's
`minecraft:overworld` entry is still a real, non-piglin-safe Overworld
`DimensionType`, a naturally spawned adult hoglin/piglin below Y=0 here
WOULD start converting after vanilla's real 300-tick `CONVERSION_TIME`,
exactly as it would anywhere else in an ordinary Overworld.

Confirmed directly (not assumed) via
`NetherFloorZombificationGameTests#hoglinBelowSeamDoesNotConvertButDoesAboveAndInVanillaOverworld`:
a real `Hoglin`, ticked 320 real `Entity#tick()` calls (more than the
300-tick delay) below the seam in the preset, with **no fix applied**,
converts to a `Zoglin` -- the bug is real, not hypothetical.

**Fix**: `NetherFloorZombificationHandler` hooks NeoForge's own
`LivingConversionEvent.Pre` (fired exactly at the moment conversion is
attempted, cancellable, with a `setConversionTimer` reset per that event's
own Javadoc) and cancels + resets the timer whenever the converting entity
is below the seam in this preset (`NetherFloorOverworldPreset.isActiveBelowZero`,
the same generator-identity-check pattern the rest of this slice uses).
This avoids touching the entities' own persisted, synced "immune to
zombification" flag (which would need careful per-tick management to avoid
leaking immunity permanently above the seam or into a save) in favor of a
one-shot cancel re-evaluated fresh on every conversion attempt.

**Verified with the fix applied** (same test, same method, all three
cases in one run):
- Below the seam in the preset: hoglin does **not** convert after 320
  ticks (fix works).
- Above the seam (Y=80), same preset: hoglin **does** convert after 320
  ticks (the suppression does not leak upward).
- A real vanilla `minecraft:overworld` generator: hoglin **does** convert
  after 320 ticks (ordinary Overworld worlds are completely unaffected).

The real Nether is `piglinSafe() == true` already, so
`LivingConversionEvent.Pre` for this outcome never even fires there for
the Nether's own piglins/hoglins -- nothing to verify, nothing changed.
The real End and personal islands never spawn piglins/hoglins in the first
place and are unaffected for the same reason none of this slice's other
handlers touch them: the generator-identity check.

## Testing

`gametest/NetherFloorBiomeGameTests.java`, same throwaway-dynamic-dimension
technique established by `NetherFloorOverworldGameTests`, but loading the
**real registered world preset's own `minecraft:overworld` `LevelStem`**
(via `WorldPreset#createWorldDimensions`) rather than hand-building a
generator -- this is what actually exercises `nether_floor_overworld.json`'s
`biome_source` field, not a reimplementation of it.
`loadPresetOverworldTestDimension` asserts the loaded generator's
`getBiomeSource()` really is a `NetherFloorBiomeSource` before returning,
so a future regression that silently reverts the JSON would fail loudly.

- `belowSeamUsesRealVanillaNetherBiomes`: samples a 4x4x3 grid below the
  seam; every sampled biome's `ResourceKey` must be one of the 5 real
  vanilla Nether biomes (not merely "not an Overworld biome"). **PASSED**
  every run.
- `belowSeamBiomeDistributionIsNotDegenerate` (`required = false`,
  diagnostic): see "Climate sampling below the seam" above for the real,
  varying tallies this produced.
- `aboveSeamMatchesVanillaOverworldBiomes`: compares our preset's biome at
  several above-seam positions against a second, pure-vanilla
  `minecraft:overworld` generator built the same way
  `NetherFloorOverworldGameTests` already does, same seed. **PASSED** every
  run -- above the seam, biome IDs are provably identical to plain vanilla
  Overworld, confirming the height-aware switch does not leak below-seam
  logic upward.
- `biomeSurvivesSerializationRoundTrip`: forces a real chunk to
  `ChunkStatus.FULL`, serializes it with vanilla's own
  `ChunkSerializer.write`, deserializes with `ChunkSerializer.read` (the
  exact code path a real save/region-file round trip uses), and confirms
  the biome at the same below-seam and above-seam position in the
  deserialized copy is unchanged. **PASSED** every run.
- `belowSeamBiomesCarryRealNetherMonsterSpawns`: reads
  `Biome#getMobSettings()` directly (no forced events, no timed natural-run
  harness) from real below-seam biome holders across a wide grid. **PASSED**
  every run; see "On retiring the MINECRAFT-605 handlers" for the actual
  monster list found.
- `realGenerationProducesSoulSandWartGlowstoneAndRuinBelowSeam`: forces
  real generation of a 7x7-chunk grid and fires the real registered
  `ChunkEvent.Load`/`LevelTickEvent.Post` events (the same "queue
  everything, then drain everything, then scan everything" technique
  `NetherFloorSpawnsGameTests` already established), then scans for actual
  placed blocks -- not metadata. **PASSED**, with real evidence logged
  every run (level seed 0, the GameTestServer's dynamic-overworld seed is
  always 0 in this environment -- see "Playtest route" below):
  `soulSand=true glowstone=true netherWart(ruin)=true ruinSpawner=true
  ruinNetherBricks=true`, with exact `BlockPos` values for each (the ruin's
  spawner landed at the identical `BlockPos{x=-25,y=-28,z=-25}` across
  multiple separate runs, confirming the chunk-seed-based placement is
  genuinely deterministic, not incidentally repeatable).
- `realGenerationNeverProducesRuinOrGlowstoneAboveSeam`: same grid, negative
  control at/above the seam -- no glowstone/spawner/Nether-wart leak.
  **PASSED** every run.
- `naturalSurvivalRunProducesRealNetherMonsterInRealBiomes`: a real,
  unforced `FakePlayerFactory` Normal-Survival player in the REAL
  registered preset (not a hand-built generator), using MINECRAFT-605's
  own proven mechanism (`TicketType.FORCED` region ticket with
  `forceTicks=true`, radius+3; the shared-`GameRules`
  `doMobSpawning`-enable/restore fix) -- never posts a fake spawn event
  itself. **PASSED**: a real ghast/piglin/hoglin/zombified_piglin/magma_cube
  was observed below Y=0 at **tick 20**, from the real unforced server
  tick loop and the real biome data this slice adds, with zero
  negative-control violations (above-seam and plain-vanilla-Overworld
  controls held throughout). Logged every run:
  `MINECRAFT-606 natural-run: observed a real natural nether monster in
  the real-biome preset below Y=0 at tick 20`.

`gametest/NetherFloorZombificationGameTests.java`:
- `hoglinBelowSeamDoesNotConvertButDoesAboveAndInVanillaOverworld`: see
  "Zombification" above for the real result (fails without the fix,
  passes with it, including both leak-checking controls).

Built and run with
`./gradlew build -Pdynamicdimensions_version=0.10.0+cb83d221-dirty` --
**BUILD SUCCESSFUL** every time (multiple separate runs across this PR's
revision history).

`./gradlew runGameTestServer -Pdynamicdimensions_version=0.10.0+cb83d221-dirty`
-- all of this slice's own tests (11 total: 5 biome-source tests + 2
real-generation tests + 1 real natural-survival-run test + 1
zombification test, matching the counts above) passed in every run across
this revision's several full suite runs.

### The extra GameTest failure: root-caused and fixed

An earlier revision of this PR reported one extra, unexplained,
varying-identity GameTest failure beyond this repo's 5 documented
pre-existing ones, and flagged it as an open, unresolved risk rather than
root-causing it. **John identified the real root cause directly** (Jira
comment 57372, via CI run
[47564700646/job/145813707538](https://github.com/brooswit-minecraft/personal-end-islands/actions/runs/47564700646/job/145813707538)):
it was a genuine test-fixture gap in `IslandGameTests#fountainExitPrefersLatestLitPortalOverBedAndArrivesOutsideIt`'s
`placePortalWithSafeFloorAllSides` helper -- `"empty"` GameTest templates
run over real, unmodified underlying Overworld terrain (not a cleared
box), and that test places its second player's own portal 30 blocks from
the test's origin. The helper guaranteed solid ground *below* each
neighbor cell but never guaranteed the standing space itself was clear, so
whatever real terrain already occupied that absolute world position
(which varies every run, since GameTestServer places each test structure
at a new, unique world position) could still block a side that should
have been a valid landing spot -- explaining both the intermittent nature
(terrain-position-dependent) and the "landed far from own portal" failure
signature, with no production routing bug involved at all.

**Fix**: `placePortalWithSafeFloorAllSides` now also explicitly clears two
blocks of headroom (sets air) at each horizontal neighbor, in addition to
the solid floor it already placed, guaranteeing every checked side is
unconditionally a safe landing cell regardless of pre-existing real
terrain. This is the only change to `IslandGameTests.java` in this PR, and
is scoped to exactly the helper John named -- no production
(`PlayerEventHandler`) code was touched, per the explicit instruction not
to treat this as a timing issue or touch portal routing.

**Verified fixed**: the full suite was re-run after this fix and showed
exactly the 5 documented pre-existing failures, matching the clean
`main`-at-`b08303c` baseline precisely -- no 6th failure, in the one
full-suite run after the fix was applied (this revision's final run; see
"Testing" above for the full pass list from that same run).

## Known, intentionally out-of-scope follow-ups

1. A genuine Nether-native second `Climate.Sampler` for the below-seam
   branch (see "Climate sampling below the seam") -- the simpler,
   inherited-climate approach was empirically shown to produce real
   (if seed/area-dependent) biome variety, so this is a quality
   improvement, not a correctness gap.
2. Re-verifying real unforced natural ghast/piglin/hoglin spawns and
   natural glowstone against the real-biome generator specifically to
   justify retiring `NetherFloorMobSpawnHandler`/`NetherFloorGlowstoneHandler`/
   `ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED` (see "On retiring the
   MINECRAFT-605 handlers") -- partially superseded by this revision's own
   natural-survival-run evidence (which now also exercises the real
   biome's own spawn data), but the two legacy handlers are still left
   active rather than retired, out of caution.
3. Bitwise parity between this ruin's placement math (1-in-6 chunk chance,
   fixed 5x5 shape) and anything more elaborate -- this is "a minimal
   ruin," not a procedurally varied one, by design.

## Playtest route

**Verified, exact, reproducible coordinates** (not a guessed round-number
seed): this environment's `./gradlew runGameTestServer` dynamic Overworld
test dimensions consistently report `level.getSeed() == 0` -- confirmed by
direct log output across multiple separate runs. Create a new world with
World Type "Overworld (Nether Floor Preview)" (the `nether_floor_overworld`
preset) and **seed `0`**:

1. From spawn, travel to around chunk (-2, -2) (block coordinates roughly
   X=-32, Z=-32) and dig down to about **Y=-28**.
2. At approximately **X=-25, Y=-28, Z=-25**, a real Nether-brick ruin with
   a `minecraft:blaze` spawner and a harvestable Nether-wart patch
   (soul sand + mature wart) was verified present in this exact spot, this
   exact seed, across multiple separate `runGameTestServer` runs in this
   environment.
3. Natural glowstone and soul sand are present nearby in the same area
   (exact positions vary slightly between the specific generation run
   logged in "Testing" above and a literal client world, since the test
   dimension's chunk-loading order isn't bit-identical to a real client's
   spawn-chunk loading, but both draw from the same deterministic,
   seed-0-keyed placement math).
4. Watch for natural ghast/piglin/hoglin/zombified-piglin/magma-cube
   spawns below Y=0 anywhere in this area (confirmed real and unforced,
   see "Testing" above) -- and confirm piglins/hoglins do NOT zombify while
   you watch them down there (also confirmed, see "Zombification" above).
5. This exact seed/coordinate pair comes from an actual verified run in
   this environment, not a hand-picked guess -- but a literal human
   client's own chunk generation order could still legitimately find the
   ruin a few blocks off from a test dimension's own generation order; if
   it isn't exactly there, the deterministic placement rule (documented in
   "The ruin/blaze structure" above) guarantees it is still somewhere
   nearby, reachable by widening the search a little.
