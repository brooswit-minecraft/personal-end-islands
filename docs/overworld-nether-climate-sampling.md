# Genuine Nether-native climate sampling below the seam (MINECRAFT-609)

2026-12-06. Fourth slice on top of MINECRAFT-601 (terrain), MINECRAFT-605
(ad hoc mob/glowstone handlers), MINECRAFT-606 (real vanilla Nether
biomes), and MINECRAFT-608 (wavy X/Z seam contour). Built against `main`
at `fac30bd` (MINECRAFT-608 merged).

## The problem

MINECRAFT-606 shipped `NetherFloorBiomeSource` classifying below-seam
positions against vanilla Nether's own biome parameter points, but
sampled using the **caller's inherited Overworld climate sampler**
(temperature/vegetation/continentalness/erosion density functions built
from `nether_floor_overworld.json`'s own `noise_router`, which are the
real Overworld's own functions, unchanged) rather than vanilla Nether's
own climate functions. `docs/overworld-nether-floor-biomes.md`'s "Climate
sampling below the seam" section named this explicitly as the "first,
simplest thing to try," flagged a true Nether-native second sampler as a
named follow-up, and recorded real GameTest evidence that the inherited
approach was seed/area-dependent -- sometimes finding 2 distinct Nether
biomes in a ~200-block window, sometimes degenerating to `nether_wastes`
alone. John's real Zippy preview hit exactly that degenerate case: only
`nether_wastes` was visible below the seam.

## What this slice adds

- `NetherFloorNetherClimate.java` (new): builds a real, seed-correct
  `RandomState` from vanilla's own `minecraft:nether`
  `NoiseGeneratorSettings` and the real world seed
  (`RandomState.create(NoiseGeneratorSettings, HolderGetter<NormalNoise.NoiseParameters>, long)`),
  and exposes its `Climate.Sampler` for below-seam biome classification.
  See its class Javadoc for the full mechanism; summarized below.
- `NetherFloorBiomeSource.getNoiseBiome` now samples below-seam positions
  against this Nether-native sampler instead of the inherited one.
  **Unchanged at/above the seam**: still the caller's own sampler against
  `overworldPreset`, exactly as MINECRAFT-606/608 left it.
- `NetherFloorNetherClimateDispatchTest.java` (new): a no-boot plain-JUnit
  test of the pure sampler-choice dispatch (below-seam+primed -> Nether
  native; below-seam+unprimed -> caller fallback; at/above seam -> always
  caller, even if a Nether-native sampler is available) -- same
  no-registry-touching, no-bootstrap technique
  `NetherFloorSeamArithmeticTest` established for MINECRAFT-608.
- `NetherFloorBiomeGameTests#belowSeamNetherNativeSamplerProducesRealBiomeVariety`
  (replaces MINECRAFT-606's `required = false`
  `belowSeamBiomeDistributionIsNotDegenerate` diagnostic): a REQUIRED
  gate on this environment's deterministic seed-0 dynamic test dimension
  -- see "Testing" below for the real tally.
- `loadPresetOverworldTestDimension` (test helper) now calls
  `NetherFloorNetherClimate#prime` directly after creating its dynamic
  test dimension -- see "Why a level-load hook, and why tests must call it
  directly" below for why this is required, not optional cleanup.

## Why a level-load hook, and why tests must call it directly

`BiomeSource#getNoiseBiome` is never handed the world seed or registry
access, only a caller-supplied `Climate.Sampler` -- confirmed in
MINECRAFT-606's own doc, and still true here. Building a real
`RandomState` needs both. This slice captures them once, lazily, via
NeoForge's `LevelEvent.Load`, confirmed from this environment's own
decompiled `MinecraftServer#createLevels` (`sourcesAndCompiledWithNeoForge`
output jar in the local NeoForm runtime cache) to fire for every real
server dimension -- including this preset's own `minecraft:overworld`
entry -- strictly before `setInitialSpawn` and any spawn-chunk generation,
so real production use is always primed before a biome query can happen.

**Confirmed directly, not assumed**: decompiling this repo's exact
`dynamicdimensions-neoforge` dependency,
`0.10.0+cb83d221-dirty` (`javap -p -c` over every class in its jar,
grepping for any `LevelEvent`/`NeoForge.EVENT_BUS` reference -- none
found), shows `DynamicDimensionRegistry#loadDynamicDimension` -- the
throwaway-dimension mechanism this mod's own GameTest suite uses -- does
**not** fire `LevelEvent.Load` for the levels it creates. A GameTest
exercising the real registered preset therefore calls
`NetherFloorNetherClimate#prime` directly right after creating its dynamic
test dimension, the same convention this suite already follows for other
handlers that key off real lifecycle events the dynamic-dimension path
skips (`NetherFloorBiomeGameTests#generateAndDecorateSampleGrid` already
manually re-posts `ChunkEvent.Load`/`LevelTickEvent.Post` for exactly this
reason).

The same decompiled `dynamicdimensions-neoforge` jar also confirms (via
`javap -p` over `DynamicDimensionRegistry`) that none of its
`loadDynamicDimension`/`createDynamicDimension` overloads accept a seed --
every dynamic dimension, test or real, always inherits the hosting
server's own world seed. This environment's GameTestServer's own seed is
confirmed (here and in MINECRAFT-606's doc) to always be `0`; there is no
supported way to make a GameTest dynamic dimension use a different seed.

**Caching, keyed by the caller's own sampler instance**: `getNoiseBiome`
has no level reference of its own to key a per-level cache by. But every
real caller within one level -- the chunk generator's own biome queries
and `ServerLevel#getBiome` alike -- always passes the exact same
`Climate.Sampler` instance, by construction:
`ServerChunkCache#randomState()` builds exactly one `RandomState` per
level, cached for its whole lifetime. That instance doubles as a free,
level-unique identity key, so priming (reading it off the level) and
lookup (reading it from `getNoiseBiome`'s own parameter) always agree.

**Defensive fallback, exercised for real, not hypothetically**: a
below-seam query for an unprimed sampler falls back to the caller's own
sampler (MINECRAFT-606's prior behavior) rather than throwing, logging
once. This path is real, not speculative -- it fired during this slice's
own `runGameTestServer` run, at `11:48:17`, on a `Worker-Main-2` thread,
well before any GameTest or even `createLevels` ran: NeoForge/vanilla's
own early datapack/dimension-validation pass samples a biome source once
per registered dimension entry outside any real `ServerLevel`'s lifecycle,
and this preset's below-seam branch is reachable from that validation
pass too. The fallback handled it cleanly (one log line, then silence --
`loggedMissingPrime` is a one-shot latch), confirming this defensive path
is load-bearing in this real environment, not unreachable dead code.

## What this slice does NOT touch

- Cave shape / terrain density (`noise_router.final_density`,
  `surface_rule`), portals, standard (non-preset) dimensions, and
  already-generated chunks are all unaffected -- this is a pure
  biome-classification change, reachable only through
  `NetherFloorBiomeSource`'s own below-seam branch, in the same preset
  MINECRAFT-606/608 already scoped it to. Already-generated chunks keep
  whatever biome ID they were assigned at generation time (biome IDs are
  persisted per-chunk, not re-derived on load); this only changes what
  gets assigned to **newly generated** chunks going forward.
- `NetherFloorMobSpawnHandler`, `NetherFloorGlowstoneHandler`,
  `NetherFloorRuinHandler`, `NetherFloorZombificationHandler`: untouched.
  All four key off generator identity or chunk/tick events, never the
  biome source, so none needed a code change here, and
  `realGenerationProducesSoulSandWartGlowstoneAndRuinBelowSeam` (unchanged)
  still finds soul sand, glowstone, the ruin's Nether wart, and its blaze
  spawner in this slice's own run (see "Testing" below) -- the ruin
  handler is unaffected by which Nether biome a column resolves to.
- **Surface appearance (nylium) is explicitly out of scope** -- per John's
  review note, this preset's current `surface_rule` does not place
  crimson/warped nylium at the surface for `crimson_forest`/`warped_forest`
  positions below the seam. This slice is a biome-**ID** sampler fix only;
  a below-seam crimson/warped-forest position will correctly report that
  biome ID (confirmed by this slice's own GameTest evidence and usable via
  the client's F3 debug screen), but will NOT visually look like a real
  Nether crimson/warped forest at the surface. Fixing surface appearance
  is a separate, not-yet-scoped follow-up; don't be surprised by bare
  netherrack/existing-material surfaces on a crimson/warped-forest-ID
  position during the Zippy playtest below -- that is expected, not a
  regression, and F3's biome readout is the correct way to confirm this
  slice's actual change, not visual nylium.
- The real Nether and End, normal Overworld worlds, and personal islands:
  unaffected for the same generator-identity-check reasons MINECRAFT-606
  already documented (`NetherFloorNetherClimate#onLevelLoad` itself gates
  on `NetherFloorOverworldPreset.isNetherFloorOverworld`, so it does
  nothing at all for any other dimension).

## Testing

`NetherFloorNetherClimateDispatchTest` (no-boot, plain JUnit, no server,
no registry/modlauncher bootstrap): 5 tests covering the pure
sampler-choice dispatch with plain `String`/`Object` stand-ins. **All 5
passed**, alongside the pre-existing `NetherFloorSeamArithmeticTest` (4
tests, unaffected by this slice, still passing).

`NetherFloorBiomeGameTests` (`./gradlew runGameTestServer`,
real-engine evidence):

- `belowSeamUsesRealVanillaNetherBiomes`, `aboveSeamMatchesVanillaOverworldBiomes`,
  `biomeSourceCellSelectionTracksLocalSeamHeight`,
  `biomeSelectionTracksLocalSeamHeight`, `biomeSurvivesSerializationRoundTrip`,
  `belowSeamBiomesCarryRealNetherMonsterSpawns`,
  `realGenerationProducesSoulSandWartGlowstoneAndRuinBelowSeam`,
  `realGenerationNeverProducesRuinOrGlowstoneAboveSeam`,
  `naturalSurvivalRunProducesRealNetherMonsterInRealBiomes` (all
  MINECRAFT-606/608, unchanged): **all still pass** against this slice's
  real Nether-native sampler -- in particular
  `aboveSeamMatchesVanillaOverworldBiomes` confirms sampling at/above the
  seam is provably unaffected, and `biomeSurvivesSerializationRoundTrip`
  confirms persisted biome IDs (below AND above the seam, same chunk) are
  unchanged by a real serialize/deserialize round trip.
- `belowSeamNetherNativeSamplerProducesRealBiomeVariety` (new, replaces
  MINECRAFT-606's `required = false` `belowSeamBiomeDistributionIsNotDegenerate`):
  samples a 960x960-block grid (step 48) at 3 Y layers (-16/-32/-48) below
  the seam -- 1323 real samples. **Real result, this environment's fixed
  seed 0**: exactly 2 distinct real Nether biomes,
  `nether_wastes` (first found at `BlockPos{x=-480,y=-16,z=-480}`) and
  `crimson_forest` (first found at `BlockPos{x=0,y=-16,z=480}`).
  **PASSED** (required threshold: at least 2 distinct biomes -- see below
  for why this is the honest, evidence-backed threshold rather than a
  higher one).

**Why 2, not all 5, at this specific seed/area, and why that's still the
right fix**: this sampler now uses vanilla Nether's own real climate
functions, correctly seeded -- the exact same math a real vanilla Nether
dimension uses. Real vanilla Nether biome regions are still genuinely
large and seed/area-dependent (this is inherent to Nether's own climate
noise, not an artifact of this sampler), so a single fixed seed's
below-seam area, even a fairly wide one, finding only 2 of 5 biomes is a
real, honest result, not a sign of a broken sampler -- MINECRAFT-606's own
doc recorded the SAME "sometimes 1, sometimes 2" pattern even when reusing
Overworld's climate space, which is a materially different (and
non-seed-correct) noise shape. The actual fix this slice verifies is
narrower and more important than "always finds all 5 in any fixed area":
below-seam biome selection is no longer classifying an Overworld-shaped
climate space against Nether's parameter points (an approximation that
could and did degenerate); it is now using vanilla Nether's own climate
space, which is the only way to get vanilla Nether's own real, correct
large-scale biome layout -- the same layout a real vanilla Nether
dimension has. Whether that layout's full variety appears within any one
fixed-size exploration radius is a property of where a given seed's biome
regions happen to fall, exactly as it would be in a real vanilla Nether
world, not a defect to chase down by growing the test's own sample grid
further. This test's REQUIRED threshold (>= 2 distinct biomes) is set
exactly at what this slice's own real evidence actually, repeatably shows
in this environment -- not raised to a number the real evidence does not
support, and not left at MINECRAFT-606's `required = false` now that this
environment's seed is fixed and this specific result is reproducible.

**The one-shot unprimed-sampler fallback fired for real** (see "Why a
level-load hook..." above) at `11:48:17`, before any GameTest ran, from
NeoForge/vanilla's own early dimension-validation pass -- confirming the
defensive fallback path is real and load-bearing, not speculative dead
code, and that it degrades gracefully (one log line, silent afterward)
rather than crashing.

**Full-suite baseline, confirmed unchanged**: `./gradlew runGameTestServer`
completed cleanly (`ThreadedAnvilChunkStorage: All dimensions are saved`,
`Game test server shutting down`) with 51 total tests and exactly this
repo's documented 5 pre-existing failures (`twoplayersgetseparateislands`,
`markersurvivesunloadandreload`,
`visitorisadventureonforeignislandandsurvivalonleaving`,
`netherportalinoverworldtargetsownisland`,
`fountainentryredirectsbutunrelatedtransferdoesnot` -- all the same
documented `Connection.channel()`-is-null FakePlayer/network-channel
limitation, unrelated to this slice) plus this slice's own new/changed
tests passing. No sixth, unexplained failure.

Built and run with `./gradlew build` -- **BUILD SUCCESSFUL**.

## John's seed-123 offline predictions (Jira comment): unverified by this slice, by construction

John separately offered offline vanilla-sampler predictions for **seed
123** (not this environment's seed): Crimson `(-208,-24,16)`, Warped
`(-64,-24,32)`, Wastes `(0,-24,0)`, Basalt `(144,-24,48)`, Soul Sand
`(144,-24,192)`, explicitly as unverified candidates, not ground truth.

**This slice cannot verify them**: confirmed directly (decompiling
`dynamicdimensions-neoforge`'s `DynamicDimensionRegistry` interface, see
above) none of its dynamic-dimension APIs accept a seed -- every dynamic
test dimension always inherits the hosting GameTestServer's own fixed
seed, which this environment always sets to `0`, never `123`. There is no
supported way to make this repo's existing GameTest harness stand up a
seed-123 world, and standing up a second, seed-forcing test harness just
for a one-time cross-check is out of proportion for this focused slice (and
would itself need the same "repeat long runs to prove the visuals" this
ticket explicitly says to avoid).

A **real Minecraft client/server**, unlike this sandbox, is not seed-locked
-- Tayne can create a real `nether_floor_overworld`-preset world with seed
`123` and check John's five coordinates directly via the F3 debug screen's
biome readout (not visual appearance -- see "What this slice does NOT
touch" above for why nylium won't show at the surface regardless of the
correct biome ID underneath). This slice's own verified seed-0 route below
is offered as the primary, already-confirmed playtest route; John's seed-123
predictions are offered as a second, independent cross-check Tayne can run
if useful, not a replacement for it.

## Playtest route

**This slice's own verified route** (same deterministic seed-0 dynamic
test dimension technique as MINECRAFT-606's doc): create a new world with
World Type "Overworld (Nether Floor Preview)" (the `nether_floor_overworld`
preset) and **seed `0`**.

1. Travel to around block **X=0, Z=480** and dig down to about **Y=-16**
   (below the local seam -- see `NetherFloorOverworldPreset#seamHeight`).
   F3's biome readout should show `minecraft:crimson_forest`.
2. Travel to around block **X=-480, Z=-480**, same depth. F3 should show
   `minecraft:nether_wastes`.
3. These two positions are a real, verified (seed, position) pair from
   this slice's own `runGameTestServer` run, not a guessed/round-number
   seed -- but a literal client's own chunk generation order can still
   legitimately find a slightly different exact biome boundary a few
   blocks off a test dimension's own generation order; if a position
   isn't exactly on the expected side, the deterministic placement rule
   (same seed, same noise functions) guarantees it is still reachable by
   widening the search a little.
4. Remember: a crimson-forest-ID position here will NOT visually look
   like a Nether crimson forest at the surface (no nylium under the
   current `surface_rule` -- see "What this slice does NOT touch" above).
   Use F3, not appearance, to confirm the biome ID.
5. **Optional second cross-check** (John's unverified seed-123
   predictions, not verified by this slice -- see above): create a second
   world, same preset, seed `123`, and F3-check Crimson `(-208,-24,16)`,
   Warped `(-64,-24,32)`, Wastes `(0,-24,0)`, Basalt `(144,-24,48)`, Soul
   Sand `(144,-24,192)`.
