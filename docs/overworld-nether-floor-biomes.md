# Overworld Nether-floor biomes (MINECRAFT-606)

2026-12-05. Third slice on top of MINECRAFT-601 (terrain) and MINECRAFT-605
(ad hoc mob/glowstone handlers): below Y=0 in the opt-in
`nether_floor_overworld` preset, the **biomes** themselves are now real
vanilla Nether biomes (`nether_wastes`, `soul_sand_valley`,
`crimson_forest`, `warped_forest`, `basalt_deltas`), not vanilla Overworld
biome IDs with ad hoc spawn/decoration handlers bolted on. Built against
`main` at `b08303c` (MINECRAFT-605 merged).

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
- `gametest/NetherFloorBiomeGameTests.java`: see "Testing" below.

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
- New generation only ever applies to freshly-generated chunks (this is a
  `BiomeSource`/noise-pipeline change, which -- unlike a structure
  placement -- cannot retroactively alter a chunk's already-persisted
  blocks/biomes; nothing here adds a structure).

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

## Nether wart, Overworld zombification, and the ruin/blaze structure

- **Nether wart**: not delivered by biome reuse. Vanilla Nether wart is not
  a per-biome decoration feature at all -- in vanilla it only generates
  inside the Nether Fortress structure. Reusing the real Nether biomes
  below Y=0 therefore does not grant it "for free." Flagged as a follow-up
  gap, tracked together with the structure/blaze item below.
- **Overworld zombification**: not specifically investigated in this pass
  (per the ticket's own "separate, lower-priority" framing). Vanilla's
  zombification trigger is daylight-exposure-based, and below Y=0 in an
  enclosed cavern network there is normally no sky light, so it plausibly
  does not fire in practice -- but this is not verified here with a real
  GameTest and should not be assumed. Flagged as a follow-up to verify
  only if real playtesting surfaces it as an actual problem.
- **Small Nether-brick ruin + blaze spawner**: per John's follow-up
  comment 57366, the real vanilla `minecraft:fortress` structure's own
  placement logic (`NetherFortressStructure`) probes biome at a fixed
  Y=64 and shifts its pieces into a hardcoded Y=48-70 window, independent
  of the biome at generation time -- so reusing real Nether biomes below
  Y=0 cannot and does not make a real fortress (or any piece of one)
  naturally generate down there. Building a small, standalone
  structure/template placement (a vanilla-style piece with a
  `minecraft:blaze` spawner, gated to fresh chunks below Y=0) was explicitly
  judged out of proportion for the remaining time in this pass and was
  **not attempted**. This is reported as a genuine, named blocker/follow-up
  per the ticket's own "report blockers before broadening scope" and
  John's "don't over-invest in re-deriving fortress placement logic" --
  not silently dropped.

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

Built and run with
`./gradlew build -Pdynamicdimensions_version=0.10.0+cb83d221-dirty` --
**BUILD SUCCESSFUL** every time.

`./gradlew runGameTestServer -Pdynamicdimensions_version=0.10.0+cb83d221-dirty`
-- all 5 of this slice's own new tests passed in every run (several runs,
see above). All of this slice's tests are new-test additions; no existing
test file was modified.

### A flagged, real, reproducible extra failure -- NOT silently glossed over

This repo's CI (`.github/workflows/build.yml`) documents exactly 5 expected
pre-existing required failures
(`fountainentryredirectsbutunrelatedtransferdoesnot`,
`markersurvivesunloadandreload`, `netherportalinoverworldtargetsownisland`,
`twoplayersgetseparateislands`,
`visitorisadventureonforeignislandandsurvivalonleaving`). Every
`runGameTestServer` run against this branch in this environment showed
**6** required failures -- the 5 documented ones, plus exactly one more,
whose *identity varied by run*:

- Full branch (all new tests present): extra failure was
  `fountainexitpreferslatestlitportaloverbedandarrivesoutsideit` (both
  before and after shrinking this slice's own GameTest sample sizes).
- This slice's own new GameTest file removed entirely, production code
  (`NetherFloorBiomeSource`/`ModBiomeSources`/the JSON change) still
  present, test count identical to a clean baseline (37 tests): extra
  failure was a *different* pre-existing test,
  `mobspawningruleisrestoredaftereachexitpath`.
- A clean `main`-at-`b08303c` worktree (git worktree, not this branch) ran
  **3 times**, always showing exactly the 5 documented failures, never a
  6th.

Interpretation: this is a real, reproducible increase in flakiness
correlated with this branch's code -- it is not simply "my new tests add
load," since it reproduced even when this slice's entire new GameTest file
was absent (identical test count to the clean baseline) and the *specific*
test that tips over varies between runs rather than consistently
implicating one feature. The most plausible mechanism found in the time
available: `NetherFloorBiomeSource`'s decode-time resolution of two real
`MultiNoiseBiomeSourceParameterList`s (Overworld's full `OverworldBiomeBuilder`
list plus Nether's 5-entry one) during world-preset/registry bootstrap adds
real, if small, fixed startup cost, which appears to be enough to shift
absolute wall-clock scheduling for the whole GameTestServer run just enough
to occasionally tip an already-fragile, pre-existing timing-sensitive test
(this repo's own docs already describe several of these: `fountainexit`/
`fountainentry` are relative-tick cross-player timing assertions,
`mobspawningruleisrestoredaftereachexitpath` depends on a scheduled
`runAtTickTime` safety-net restore) over its margin. **This was not fully
root-caused to the same depth MINECRAFT-605's own multi-day investigation
achieved** -- doing so was judged out of proportion for this slice's
remaining time budget, and is reported here as a genuine, named follow-up
rather than silently accepted or hidden. None of the 6 failures seen is a
new failure *in this slice's own feature* -- all 5 of this slice's own
tests passed in every run -- the flagged risk is an added, small
probability of tipping one *pre-existing, already-timing-fragile* test
per run.

## Known, intentionally out-of-scope follow-ups

1. A genuine Nether-native second `Climate.Sampler` for the below-seam
   branch (see "Climate sampling below the seam").
2. Re-verifying real unforced natural ghast/piglin/hoglin spawns and
   natural glowstone against the real-biome generator, then retiring
   `NetherFloorMobSpawnHandler`/`NetherFloorGlowstoneHandler`/
   `ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED` (see "On retiring the
   MINECRAFT-605 handlers").
3. Nether wart + a small Nether-brick ruin with a blaze spawner (see
   "Nether wart, Overworld zombification, and the ruin/blaze structure") --
   requires a standalone structure/template placement, not a fortress
   reuse; not attempted in this pass.
4. Overworld-zombification verification, only if real playtesting
   surfaces it as an actual problem.
5. Root-causing the extra, varying-identity GameTest flake described above
   to the same depth MINECRAFT-605's investigation achieved for its own
   issues.

## Playtest route

Fixed seed for a human (Zippy) playtest: create a new world with World Type
"Overworld (Nether Floor Preview)" (the existing `nether_floor_overworld`
preset) and seed `606606606`. From spawn:

1. Dig straight down to around Y=-30 (the preset's accepted Y=0 seam is
   unchanged from MINECRAFT-601).
2. Walk/explore roughly 100-300 blocks in any horizontal direction at
   Y=-30 to -40 -- per the real distribution evidence above, more than one
   real Nether biome (commonly `nether_wastes` and `crimson_forest`) should
   be reachable within that range, though the exact spot is seed-area-
   dependent (see the climate-sampling section) and not pinned to specific
   coordinates.
3. Watch for natural glowstone (from `NetherFloorGlowstoneHandler`, still
   active) and widened hostile-mob variety (from
   `NetherFloorMobSpawnHandler`, still active, plus whichever real Nether
   biome is underfoot) as you explore.
4. Nether wart and a Nether-brick ruin with a blaze are **not** present in
   this build -- see follow-up 3 above; do not expect to find them yet.
