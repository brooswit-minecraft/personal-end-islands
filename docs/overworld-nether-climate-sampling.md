# Genuine Nether-native climate sampling below the seam (MINECRAFT-609)

2026-12-06, revised same day after a real source-level review finding
(see "The caching bug" below). Fourth slice on top of MINECRAFT-601
(terrain), MINECRAFT-605 (ad hoc mob/glowstone handlers), MINECRAFT-606
(real vanilla Nether biomes), and MINECRAFT-608 (wavy X/Z seam contour).
Built against `main` at `fac30bd` (MINECRAFT-608 merged).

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
  (`required = false`, per John's explicit scope correction -- see
  "Review corrections" below): real-generation biome-variety evidence on
  this environment's deterministic seed-0 dynamic test dimension.
- `NetherFloorBiomeGameTests#seed123OfflineNetherBiomePredictionsCrossCheck`
  (`required = false`): direct, no-generation classification check of
  John's separate offline seed-123 predictions against the real registered
  `minecraft:nether` parameter list.
- `NetherFloorBiomeGameTests#productionLevelLoadHookPrimesRealNetherNativeSampler`
  and `#realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`
  (both new, `required = false` -- John's scope correction, Jira comment
  57479: no new blocking full-game checks at all, not just the
  distribution tally): verify the real production `LevelEvent.Load` hook
  and prove real fresh generation is actually driven by the new sampler,
  not a silently-still-active old fallback -- see "The caching bug" below
  for why these exist. Real, logged diagnostics, not CI gates.
- `loadPresetOverworldTestDimension` (test helper) now calls
  `NetherFloorNetherClimate#prime` directly after creating its dynamic
  test dimension -- see "Why a level-load hook, and why tests must call it
  directly" below for why this is required, not optional cleanup.

## The caching bug: a real source-level finding, root-caused and fixed

A real, reviewer-found bug existed in this slice's first head and is
fixed in this revision: **every real fresh-chunk biome assignment below
the seam was silently still using the OLD, pre-MINECRAFT-609
inherited-sampler approximation**, even though `getNoiseBiome` itself had
already been changed to prefer the new Nether-native sampler.

**Root cause, confirmed directly in this environment's own decompiled
sources** (`sourcesAndCompiledWithNeoForge` output jar, NeoForm runtime
cache): `NoiseBasedChunkGenerator`'s real fresh-chunk fill path is

```java
chunk.fillBiomesFromNoise(biomeResolver, noiseChunk.cachedClimateSampler(random.router(), spawnTarget));
```

`NoiseChunk#cachedClimateSampler` constructs a **brand new**
`Climate.Sampler` object every time, wrapping the router's density
functions with `NoiseChunk`'s own per-chunk memoizing `wrap` visitor --
never the same object as `level.getChunkSource().randomState().sampler()`.
The first head of this slice cached the Nether-native sampler keyed by
that latter (caller-visible) sampler instance, reasoning every real
caller always passes it. That reasoning holds for most call sites, but
not for the one that matters most: real fresh-chunk generation always
calls `getNoiseBiome` with the brand-new per-chunk wrapper instead, so the
cache lookup there **always missed**, silently falling back to the old
inherited-sampler behavior for every real chunk this mod ever generated.
The one-shot fallback warning logged once early (from an unrelated
NeoForge dimension-validation pass that also happens to reach this
branch, well before any GameTest ran) and then went silent by design
(`loggedMissingPrime` is a one-shot latch) -- masking that the real
generation path kept silently falling back for the rest of the run.

This explains a finding that would otherwise look like a contradiction:
an earlier revision's own `belowSeamNetherNativeSamplerProducesRealBiomeVariety`
run (real fresh generation, 1323 samples) found only 2 distinct biomes
(`nether_wastes`, `crimson_forest`) -- exactly consistent with the OLD,
pre-MINECRAFT-609 approach's own documented "sometimes 2, sometimes 1"
pattern, not evidence of the new sampler actually running. As flagged in
review: "the old path sometimes produced two IDs too, so the existing
threshold isn't proof."

**The fix**: cache keyed by the `NetherFloorBiomeSource` **instance**
itself (passed explicitly as `this` from `getNoiseBiome`), not by any
`Climate.Sampler` object. This is correct because, confirmed directly
(`WorldPreset#dimensions` is a plain `Map` field populated once at
registry-decode time; `createWorldDimensions()` wraps that same map,
never re-decoding), the registered preset's `NetherFloorBiomeSource` is a
**registry-level singleton** for this mod's entire server session -- one
real production server (one seed, one registry decode) has exactly one
instance for its whole lifetime, and `prime` re-derives that same instance
the same way every time (`level.getChunkSource().getGenerator()` ->
`NoiseBasedChunkGenerator#getBiomeSource()`), so priming and lookup always
agree by construction, regardless of how many different ephemeral
per-chunk `Climate.Sampler` wrapper objects `NoiseChunk` constructs. This
also correctly covers GameTest's own shared-fixture-generator pattern
(many throwaway dynamic dimensions reusing the SAME registry-singleton
generator/BiomeSource instance): they additionally all share this
environment's one fixed GameTestServer seed, so one cached entry per
instance stays correct for all of them simultaneously. A real server that
restarts with a different seed re-decodes its registries fresh, producing
a brand new `NetherFloorBiomeSource` instance (and a fresh
`LevelEvent.Load` to re-prime it) -- never reusing a stale cache entry
across different seeds. Full mechanism documented in
`NetherFloorNetherClimate`'s class Javadoc.

**Verified fixed, dramatically** (see "Testing" below for the exact
numbers): after the fix, the SAME real-generation biome-variety grid that
previously found only 2 of 5 biomes now finds **all 5** vanilla Nether
biome IDs. A new differential test,
`realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`, directly
proves the real generation path is no longer the old approach: of 289
real below-seam positions, 186 (64%) resolve to a DIFFERENT biome than
what the old inherited-sampler approach would have produced at the exact
same position.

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

**Proving the real production hook, separately from the test-only manual
`prime()` workaround**: `productionLevelLoadHookPrimesRealNetherNativeSampler`
deliberately creates a dynamic test dimension WITHOUT calling `prime()`
first, then fires a REAL `LevelEvent.Load` through the real
`NeoForge.EVENT_BUS` (not a hand-rolled substitute), and confirms the real
`@SubscribeEvent onLevelLoad` handler -- the actual production hook, not
test convenience -- populated the cache. **PASSED** (`required = false`
diagnostic, per John's scope correction -- see "Review corrections"
below). This is the closest this sandbox can get to "a real server boots
and loads this preset" without starting a second, separate
dedicated-server process.

**Defensive fallback, exercised for real, not hypothetically**: a
below-seam query for an unprimed instance falls back to the caller's own
sampler (MINECRAFT-606's prior behavior) rather than throwing, logging
once. This path is real, not speculative -- it fired during this slice's
own `runGameTestServer` runs, early, on a `Worker-Main-2` thread, well
before any GameTest or even `createLevels` ran: NeoForge/vanilla's own
early datapack/dimension-validation pass samples a biome source once per
registered dimension entry outside any real `ServerLevel`'s lifecycle, and
this preset's below-seam branch is reachable from that validation pass
too. The fallback handled it cleanly (one log line, then silence --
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
- **No new required/blocking full-game GameTest at all** -- per John's
  explicit scope correction (Jira comments 57469 and 57479): the rule is
  broader than just the biome-variety distribution tally. Every new test
  this slice adds (`belowSeamNetherNativeSamplerProducesRealBiomeVariety`,
  `seed123OfflineNetherBiomePredictionsCrossCheck`,
  `productionLevelLoadHookPrimesRealNetherNativeSampler`,
  `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`) is
  `required = false` -- a real, logged diagnostic, never a CI gate, even
  for the two that directly prove this slice's own bug fix. All real
  evidence below still comes from actually running these tests; being
  non-blocking does not mean unverified.

## Testing

`NetherFloorNetherClimateDispatchTest` (no-boot, plain JUnit, no server,
no registry/modlauncher bootstrap): 5 tests covering the pure
sampler-choice dispatch with plain `String`/`Object` stand-ins. **All 5
passed**, alongside the pre-existing `NetherFloorSeamArithmeticTest` (4
tests, unaffected by this slice, still passing).

`NetherFloorBiomeGameTests` (`./gradlew runGameTestServer`,
real-engine evidence, post-fix):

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
- `belowSeamNetherNativeSamplerProducesRealBiomeVariety` (`required = false`):
  samples a 960x960-block grid (step 48) at 3 Y layers (-16/-32/-48) below
  the seam via real fresh generation -- 1323 real samples. **Real result
  after the caching-bug fix, this environment's fixed seed 0: all 5
  vanilla Nether biomes found**:
  - `nether_wastes` at `BlockPos{x=-480,y=-16,z=-480}`
  - `crimson_forest` at `BlockPos{x=-480,y=-16,z=-144}`
  - `warped_forest` at `BlockPos{x=-480,y=-32,z=240}`
  - `basalt_deltas` at `BlockPos{x=-432,y=-16,z=-384}`
  - `soul_sand_valley` at `BlockPos{x=-192,y=-16,z=-48}`

  (Before the fix, the identical grid found only 2 of 5 -- direct evidence
  of the caching bug's real effect; see "The caching bug" above.)
- `seed123OfflineNetherBiomePredictionsCrossCheck` (`required = false`,
  direct classification, no chunk generation): of John's 5 offline
  seed-123 predictions, 2 match this environment's real registered
  `minecraft:nether` parameter list exactly (`crimson_forest` at
  `(-208,-24,16)`, `nether_wastes` at `(0,-24,0)`); 3 do not
  (`warped_forest`/`basalt_deltas`/`soul_sand_valley` predicted at their
  given coordinates all actually resolve to one of `crimson_forest`,
  `nether_wastes`, or `basalt_deltas` instead). Across these same 5
  positions, 3 distinct real biomes are found (`nether_wastes`,
  `crimson_forest`, `basalt_deltas`) -- real evidence the predictions were
  offline guesses, not ground truth, exactly as John framed them; not a
  defect in this slice.
- `productionLevelLoadHookPrimesRealNetherNativeSampler` (new,
  `required = false` -- demoted per John's broader scope correction, Jira
  57479: no new blocking full-game check at all, not just the
  distribution tally): fires a real `LevelEvent.Load` (not a direct
  `prime()` call) and confirms the actual `@SubscribeEvent` hook populates
  the cache. **PASSED** (real result from the run that produced this
  evidence, while this test was still required; the flag was changed
  afterward, the result did not).
- `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback` (new,
  `required = false` -- same scope correction): directly proves real
  generation is driven by the NEW sampler, not the old fallback, by
  comparing the real in-game biome at 289 positions against what the OLD
  inherited-sampler approach would have produced at the same exact
  positions. **Real result: 186 of 289 (64%) positions differ** -- first
  difference at `(-256,-24,-256)`: real = `basalt_deltas`, old approach
  would have been `soul_sand_valley`. **PASSED.**

**Full-suite baseline, confirmed unchanged**: `./gradlew runGameTestServer`
completed cleanly (`ThreadedAnvilChunkStorage: All dimensions are saved`,
`Game test server shutting down`) with 54 total tests and exactly this
repo's documented 5 pre-existing failures (`twoplayersgetseparateislands`,
`markersurvivesunloadandreload`,
`visitorisadventureonforeignislandandsurvivalonleaving`,
`netherportalinoverworldtargetsownisland`,
`fountainentryredirectsbutunrelatedtransferdoesnot` -- all the same
documented `Connection.channel()`-is-null FakePlayer/network-channel
limitation, unrelated to this slice) plus this slice's own new/changed
tests passing. No sixth, unexplained failure.

Built and run with `./gradlew build` -- **BUILD SUCCESSFUL**.

## Review corrections applied (Jira comments on PR #8 review)

- **John (comment 57469)**: the brief excludes a new required full-game
  CI gate; `belowSeamNetherNativeSamplerProducesRealBiomeVariety` demoted
  from required back to `required = false`, matching MINECRAFT-606's own
  diagnostic predecessor's reasoning.
- **John (comment 57479)**: the no-new-blocking-full-game-check scope is
  broader than just the distribution tally -- applies to EVERY new
  GameTest this slice adds, including the two that directly verify this
  slice's own caching-bug fix. `productionLevelLoadHookPrimesRealNetherNativeSampler`
  and `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`
  demoted from required to `required = false`; their real results
  (already captured from the run where they were required) are unchanged
  and still reported above as real, logged diagnostic evidence.
- **Wroosbit (CHANGES_REQUESTED, PR #8 comment 7464490748)**: required
  reproducible evidence for all 5 vanilla Nether IDs -- now provided (see
  "Testing" above; the caching-bug fix made this the real, repeatable
  result at seed 0, not just John's unverifiable seed-123 guesses).
- **John (comment 57474 on MINECRAFT-598)**: the real caching bug itself
  -- root-caused and fixed, see "The caching bug" above.

## John's seed-123 offline predictions: a usable cross-check route, not ground truth

John separately offered offline vanilla-sampler predictions for **seed
123** (not this environment's seed): Crimson `(-208,-24,16)`, Warped
`(-64,-24,32)`, Wastes `(0,-24,0)`, Basalt `(144,-24,48)`, Soul Sand
`(144,-24,192)`, explicitly as unverified candidates, not ground truth.
This slice directly classified them against seed 123's real Nether
climate (see `seed123OfflineNetherBiomePredictionsCrossCheck` above): 2 of
5 match, 3 do not. The predictions were a reasonable attempt, not a bug
report against this slice's own math.

This did NOT require standing up a second dynamic dimension at seed 123
-- confirmed elsewhere (decompiling `DynamicDimensionRegistry`) that this
environment's dynamic-dimension APIs cannot be given a custom seed at
all. Instead, `NetherFloorNetherClimate#buildForSeed` (the exact same real
`RandomState`/`Climate.Sampler` construction production code uses, for an
arbitrary seed) was called directly, and classified against the real
registered `minecraft:nether` parameter list -- real engine classification
logic, no new dimension, no chunk generation.

## Playtest route

**This slice's own verified route** (same deterministic seed-0 dynamic
test dimension technique as MINECRAFT-606's doc, now exercising the FIXED
sampler): create a new world with World Type "Overworld (Nether Floor
Preview)" (the `nether_floor_overworld` preset) and **seed `0`**.

1. Around block **X=-480, Z=-144**, dig to about **Y=-16** (below the
   local seam -- see `NetherFloorOverworldPreset#seamHeight`). F3's biome
   readout should show `minecraft:crimson_forest`.
2. Around block **X=-480, Z=240**, **Y=-32**. F3 should show
   `minecraft:warped_forest`.
3. Around block **X=-432, Z=-384**, **Y=-16**. F3 should show
   `minecraft:basalt_deltas`.
4. Around block **X=-192, Z=-48**, **Y=-16**. F3 should show
   `minecraft:soul_sand_valley`.
5. Around block **X=-480, Z=-480**, **Y=-16**. F3 should show
   `minecraft:nether_wastes`.
6. These five positions are real, verified (seed, position) pairs from
   this slice's own `runGameTestServer` run (post-fix), not guessed --
   but a literal client's own chunk generation order can still legitimately
   find a slightly different exact biome boundary a few blocks off a test
   dimension's own generation order; if a position isn't exactly on the
   expected side, the deterministic placement rule (same seed, same noise
   functions) guarantees it is still reachable by widening the search a
   little.
7. Remember: a crimson/warped-forest-ID position here will NOT visually
   look like a Nether crimson/warped forest at the surface (no nylium
   under the current `surface_rule` -- see "What this slice does NOT
   touch" above). Use F3, not appearance, to confirm the biome ID.
8. **Optional second cross-check** (John's seed-123 offline predictions --
   2 of 5 confirmed accurate, 3 were not, see above): create a second
   world, same preset, seed `123`, and F3-check Crimson `(-208,-24,16)`
   and Wastes `(0,-24,0)` (confirmed accurate); Warped `(-64,-24,32)`,
   Basalt `(144,-24,48)`, and Soul Sand `(144,-24,192)` are expected to
   resolve differently than predicted (see above for what this slice's
   own direct classification found there instead).

**Still needed before this can be considered fully accepted**: the above
route is a documented, verified-by-this-slice-via-GameTest route, not a
performed real-client/Zippy playtest. Per the brief ("Tayne stages
Zippy"), actually launching a real client, loading this exact seed/world
type, and confirming the F3 readouts above in a real game session is
Tayne's step, not something this implementation PR can close out itself.

## Post-merge follow-up: a real CI shutdown hang, and why `required = false` was not enough

After merge, hosted CI (run 47708312975) hung: all 54 GameTests completed
cleanly, then "Stopping server" / "Saving players" / "Saving worlds" with
no further output -- the `ThreadedAnvilChunkStorage: All dimensions are
saved` line never appeared, and the job was killed by the workflow's own
2700s timeout (not a JVM crash or OOM).

This slice's own `belowSeamNetherNativeSamplerProducesRealBiomeVariety`
and `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`
force-generated hundreds of real chunks each (441 and 289 respectively,
in their first merged revisions) -- far beyond this repo's own
documented, deliberately-tuned-down safe precedent
(`GEN_SAMPLE_RADIUS_CHUNKS`, 25 chunks; see
`docs/overworld-nether-floor-biomes.md`'s "The shutdown deadlock"
section for the real `ChunkMap#isExistingChunkFull`/POI-write race that
TOTAL suite chunk volume -- not any individual test's unload-settle-tick
margin -- was root-caused to drive). **A key correction mid-investigation**:
marking a GameTest `required = false` only stops a failing assertion from
blocking CI -- it does NOT stop the test from running. These diagnostics
were still executing their full chunk-generation work on every default
CI run even after being demoted to `required = false`.

**The fix, in two parts**:

1. Both tests' own sample grids were shrunk to 25 chunks each (matching
   the established-safe precedent exactly): `belowSeamNetherNativeSamplerProducesRealBiomeVariety`
   now checks only the 5 exact, already-discovered coordinates for the 5
   vanilla Nether biomes (5 chunks) instead of a 441-chunk brute-force
   scan; `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`'s
   grid step widened from 32 to 128 over the same range (25 chunks
   instead of 289).
2. **These two, plus `productionLevelLoadHookPrimesRealNetherNativeSampler`**
   (dimension create/unload churn, no chunk generation), are now gated
   behind an opt-in system property, `personalendislands.enableExpensiveDiagnostics`
   (default `false`), wired through `build.gradle`'s `gameTestServer` run
   config from a same-named Gradle project property -- the first
   precedent in this repo for a GameTest that does not run at all by
   default, distinct from `required = false` (which still runs, just
   can't fail the build). See `NetherFloorBiomeGameTests#expensiveDiagnosticsEnabled`'s
   Javadoc for the full mechanism. `seed123OfflineNetherBiomePredictionsCrossCheck`
   is deliberately NOT gated -- confirmed on its own merits to create no
   dynamic dimension and force no chunk generation at all, so it cannot
   contribute to this class of bug.

**Verified locally** (this environment's own execution characteristics
have differed from the hosted runner before in this repo's history, so
this is evidence, not a guaranteed reproduction of the hosted hang):
- Default `./gradlew runGameTestServer` (no opt-in property): 54 tests,
  exactly the 5 documented pre-existing failures, reached genuine clean
  shutdown (`ThreadedAnvilChunkStorage: All dimensions are saved`) in
  6m16s -- confirmed via log that all three gated tests were skipped
  (`"... skipped (opt-in diagnostic; pass
  -Ppersonalendislands.enableExpensiveDiagnostics=true to run it)"`),
  and the ungated `seed123OfflineNetherBiomePredictionsCrossCheck` still
  ran normally.
- Opt-in `./gradlew runGameTestServer -Ppersonalendislands.enableExpensiveDiagnostics=true`:
  all three gated tests actually ran (no skip messages at all) and
  produced real evidence -- `belowSeamNetherNativeSamplerProducesRealBiomeVariety`
  confirmed all 5 biomes at their known coordinates;
  `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback` found
  17 of 25 (68%) sparse-grid positions differ from the old approach,
  consistent with the dense version's 64% -- same suite still reached
  clean shutdown in 8m48s in this environment.
- `./gradlew compileJava` and `./gradlew test` (fast no-boot unit tests):
  both pass, unaffected.

No production biome-source/sampler logic changed in this follow-up --
this is a test-execution-scope fix only. The prior required GameTest
suite, the CI guard script, and the real biome-source/sampler logic are
all untouched.
