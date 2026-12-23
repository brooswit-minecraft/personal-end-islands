# MINECRAFT-607: replacing the boot-heavy GameTest gate

John asked (Jira MINECRAFT-607, comments 57599/57600) whether the release
gate can be tested without booting Minecraft, and for an inventory of what
the existing gate actually protects, a map of pure rules/contracts onto
no-boot JUnit, and the smallest release-gate migration that preserves
regression coverage. This documents that inventory and the proposed
migration. **The existing boot-based gate in `build.yml` is unchanged by
this ticket except for the additive stall-watchdog (see below) -- nothing
here removes or weakens it yet.**

## What the gate currently protects

48 `@GameTest` methods across 5 files under
`src/main/java/.../gametest/`, all run inside one booted
`runGameTestServer` process:

| File | Methods | No automated substitute possible | Needs real engine but no generation/spawn wait | Structurally can't pass in this harness |
|---|---|---|---|---|
| `IslandGameTests.java` | 16 | 1 (`markerSurvivesUnloadAndReload`\*) | 10 | 5 |
| `NetherFloorZombificationGameTests.java` | 1 | 1 | 0 | 0 |
| `NetherFloorOverworldGameTests.java` | 7 | 4 | 3 | 0 |
| `NetherFloorSpawnsGameTests.java` | 11 | 6 | 5 | 0 |
| `NetherFloorBiomeGameTests.java` | 13 | 10 | 3 | 0 |
| **Total** | **48** | **22** | **21** | **5** |

\* `markerSurvivesUnloadAndReload` needs a real unload/reload disk round
trip of a dynamic dimension -- an integration behavior, not a pure
decision, so it's grouped with "no automated substitute" even though it
doesn't force world generation.

### The 5 that structurally cannot pass here (`IslandGameTests.java`)

**Out of date since the restart fix.** These tests now log players in through
the real server login, on a connection that stays in memory, so changing
dimension works and they pass like any other test. The list of known failures
is gone from build.yml: any failing game test fails the build. The rest of this
section is kept as the history of why it was there.

`twoPlayersGetSeparateIslands`, `markerSurvivesUnloadAndReload`\*\*,
`visitorIsAdventureOnForeignIslandAndSurvivalOnLeaving`,
`fountainEntryRedirectsButUnrelatedTransferDoesNot`,
`netherPortalInOverworldTargetsOwnIsland` are exactly the 5 names
hardcoded into build.yml's "Verify GameTest failures match the known
FakePlayer limitation exactly" step. They fail on every green run, by
design, because `FakePlayer`'s connection has no real Netty channel for
`ServerPlayer#changeDimension` (see `IslandGameTests`'s class Javadoc).
That verify step's entire purpose is confirming they fail for exactly
that reason and no other -- it cannot confirm they *pass*, because they
never do, in this harness. **This is the single most fragile part of the
current gate** (name list + exact failure-signature matching) and exists
only to compensate for a GameTest-harness limitation, not to catch
regressions. Recommended: pull these 5 out of the automated run entirely
and cover the cross-dimension/portal/visitor flows they exercise on the
Zippy manual-playtest checklist below, eliminating the known-failure-set
matching logic.

\*\* listed under both tables: it's also in the "no automated substitute"
bucket above since the unload/reload behavior itself still needs covering
some other way even after removal from the known-failure dance; same
underlying FakePlayer limitation blocks a clean pass either way.

### No-boot JUnit already in place (`src/test/`)

6 existing classes (`NetherFloorSeamArithmeticTest`,
`NetherFloorGlowstoneGuardTest`, `NetherFloorNetherClimateDispatchTest`,
`NetherFloorBedrockSealStateTest`, `NetherFloorNyliumSurfaceRuleTest`,
`NetherFloorInterceptingProxyTest`) already cover pure decision functions
with zero Minecraft bootstrap, and `./gradlew build` already runs them on
every CI build (Gradle's `build` lifecycle depends on `test` --
confirmed in `build.gradle`). They substantially overlap several
GameTest methods' core arithmetic (seam height, glowstone ceiling range,
Nether-climate classification) -- those GameTests still run today because
removing them is tracked as the broader migration below, not because the
logic is uncovered.

**New this ticket:** `IslandIdsTest` (`src/test/`) -- `IslandIds` (the
island-dimension id scheme: mint, recognize, decode owner) had no
no-boot coverage at all; it was only exercised indirectly inside the
boot-heavy `twoPlayersGetSeparateIslands` GameTest. Added directly, zero
bootstrap, confirmed locally (`./gradlew test`, `BUILD SUCCESSFUL`).

### Gap found, not yet closed

`NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings`
is a pure registry/data-contract check (compares `WorldPreset` structure)
with no dynamic-dimension load or generation at all, but isn't duplicated
by any existing `src/test` file. It still needs a loaded `RegistryAccess`
with the mod's datapack resources (so not literally zero-bootstrap like
`IslandIdsTest`), making it the next concrete migration candidate -- not
done in this slice.

## What genuinely needs the real engine (Zippy playtest candidates)

The 22 "no automated substitute" methods split into two groups:

1. **Already `required=false` / non-blocking** (biome diagnostics gated
   behind `enableExpensiveDiagnostics`, e.g.
   `belowSeamNetherNativeSamplerProducesRealBiomeVariety`,
   `productionLevelLoadHookPrimesRealNetherNativeSampler`,
   `realGenerationBelowSeamDiffersFromOldInheritedSamplerFallback`) --
   already outside the blocking gate today.
2. **Real natural-survival runs and real-generation scans** -- the two
   heaviest single tests in the whole suite
   (`naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld`,
   `naturalSurvivalRunProducesRealNetherMonsterInRealBiomes`, each a
   2500-tick natural-spawn run), plus the real-chunk-generation terrain/
   biome/structure scans (`belowZeroIsNetherFloorAboveZeroStaysVanilla`,
   `realGenerationProducesSoulSandAndGlowstoneBelowSeam`,
   `biomeSurvivesSerializationRoundTrip`, etc.) and the 320-tick Hoglin
   zombification test. These are exactly the tests that make the suite
   take ~31 minutes and the natural kind that waits on real spawn timers --
   the best candidates to move to a documented, exact-build Zippy
   checklist instead of blocking every PR.

## Proposed smallest migration (not yet executed -- for review)

(Step 1 is settled another way: the tests were made to pass, see above.)

1. Remove the 5 structurally-failing `FakePlayer`-limitation tests and
   their known-failure-set verify step; replace with a Zippy checklist
   item covering first-join, two-player island separation, visitor mode
   crossing a foreign island, the fountain's unrelated-transfer
   exemption, and a vanilla Nether portal redirecting to one's own
   island.
2. Move the 2 natural-survival runs and the real-generation/serialization
   scans to a Zippy checklist item (exact seed/coordinates/JAR, per the
   ticket's own acceptance language), running only on release candidates,
   not every PR.
3. Keep the remaining ~21 "ENGINE-BUT-FAKEABLE" tests in GameTest for now
   (they still need a loaded dimension/registry, so can't go fully
   no-boot) but in a trimmed fixture with no forced multi-chunk
   generation and no spawn-timer waits -- this is most of the wall-clock
   reduction without losing coverage.
4. Continue migrating individual pure decisions (starting with
   `presetLeavesNetherAndEndOnVanillaSettings`) into `src/test` as each is
   confirmed safe to load with zero/minimal bootstrap, following the
   `IslandIdsTest` pattern added here.

Steps 1-4 are **proposed, not implemented, in this PR** -- the ticket
calls for keeping the current gate intact until the replacement is
reviewed and ready. This PR only adds the stall-watchdog (see
`gametest-stall-watchdog.sh`) and the first concrete no-boot migration
(`IslandIdsTest`), both strictly additive.

## MINECRAFT-614: reconciling "48 project methods" with "54 hosted test executions"

MINECRAFT-614 asked to reconcile this doc's 48-method inventory against
the 54-test total a hosted CI run actually reports (see
`docs/overworld-nether-climate-sampling.md`'s own "54 total tests" note,
and the latest hosted run on `main`, run 47925029840 @ `0660907`, whose
`GAME TESTS COMPLETE` line reads `========= 54 GAME TESTS COMPLETE =====`).

**The 48 is confirmed exactly right as a count of this project's own
`@GameTest`-annotated methods** -- re-verified directly from source for
this PR (16 + 1 + 7 + 11 + 13 across `IslandGameTests`,
`NetherFloorZombificationGameTests`, `NetherFloorOverworldGameTests`,
`NetherFloorSpawnsGameTests`, `NetherFloorBiomeGameTests`; no
`@GameTestGenerator`, no stacked/repeated `@GameTest` annotations on any
one method, no non-`"empty"` template that could trigger rotation
duplication anywhere in this project's gametest sources).

**The real source of the other 6**: the hosted run's own log
(`gametest-output.log` from run 47925029840) shows the registered test
batches summing to exactly 54 -- `mc606NaturalSurvivalRun:0` (1),
`defaultBatch:0` (50), `defaultBatch:1` (1), `mobSpawningRuleGuard:0`
(1), `mc605NaturalSurvivalRun:0` (1) -- but only 45 of this project's 48
methods are unbatched (3 carry an explicit named `batch = "..."`), so
`defaultBatch` alone (51) is 6 more than this project contributes to it.
Those 6 are **not a namespace misconfiguration and not a stall
artifact** (the ticket's own caution against assuming either) -- they
are `DynamicDimensions`' own bundled `@GameTest` fixtures
(`createDynamicDimension`, `unloadDynamicDimension`,
`removedDimensionsDelete`, `unloadedDynamicDimensionSaved`,
`reloadDynamicDimension`, `recreateDynamicDimension`, in
`dev.galacticraft.dynamicdimensions.impl.gametest.DynamicDimensionsGametest`,
confirmed by checking out `TeamGalacticraft/DynamicDimensions` at the
pinned commit `build.yml` already builds from,
`cb83d221d3b6688dab267bafe496cf34f349846a`). That class ships in
`common/src/main`, gets compiled into the published
`dynamicdimensions-neoforge` jar `build.yml` publishes to `mavenLocal`
and depends on, and NeoForge's `runGameTestServer` scans the full
classpath for `@GameTest`-annotated classes regardless of which mod
declared them -- so this dependency's own 6 self-tests run, unbatched,
alongside this project's 45 unbatched methods in the same
`defaultBatch`, landing exactly on 54 total.

**What this means for the migration**: the dependency's 6 tests are not
this project's to migrate, remove, or put on the Zippy checklist -- they
are `DynamicDimensions`' own regression coverage for its own
create/unload/reload/delete primitives, incidentally riding along inside
this project's `runGameTestServer` boot because that's the only process
that has the dependency on its classpath. They are an argument FOR
eventually turning the legacy boot-based gate off once this project's own
48 are fully migrated (since they add real wall-clock time, roughly 6 of
the 54 tests, for coverage this project's CI doesn't actually need to
re-prove) and nothing this ticket's scope changes about them.

**Separately noted, not a bug**: while tracing dimension-id namespaces in
the hosted log to rule out a registration mismatch, every island
dimension id observed is `personalend:island_<uuid>`, not
`personalendislands:island_<uuid>` -- this is `IslandIds`'s own
deliberate, documented choice (`NAMESPACE = "personalend"`, distinct from
this mod's `personalendislands` id; see that class's Javadoc), not the
"wrong namespace property" this ticket cautioned against assuming, and
not related to the 48-vs-54 count at all.

## MINECRAFT-614: old-to-new coverage map (this slice)

| GameTest method | Old home | New home (this PR) |
|---|---|---|
| `NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings` | boot-based `runGameTestServer`, still present, unchanged | **also** covered, zero-bootstrap, by `NetherFloorOverworldPresetDatapackContractTest` (reads the same registered datapack JSON this GameTest's `WorldPreset` resolves from, asserting the Nether/End entries stay on vanilla's `minecraft:noise` generator with `minecraft:nether`/`minecraft:end` settings) |
| The 5 `FakePlayer`-limitation methods (`twoPlayersGetSeparateIslands`, `markerSurvivesUnloadAndReload`, `visitorIsAdventureOnForeignIslandAndSurvivalOnLeaving`, `fountainEntryRedirectsButUnrelatedTransferDoesNot`, `netherPortalInOverworldTargetsOwnIsland`) | boot-based `runGameTestServer`'s known-failure-set verify step, still present, unchanged | documented on `docs/zippy-playtest-checklist.md` (sections 1-5, with the marker-persistence and own-island-portal-redirect checks combined into section 3 per John's MINECRAFT-598 comment 57628), including the explicitly-required island-marker-persistence-after-unload/reload check |
| The 2 natural-survival runs | boot-based `runGameTestServer`, still present, unchanged (the expensive ones already gated behind `enableExpensiveDiagnostics`) | documented on `docs/zippy-playtest-checklist.md` (section 6). The real-generation/serialization re-check originally planned for section 8 was dropped -- it duplicated MINECRAFT-606/609 evidence this ticket excludes from re-verification |
| Remaining ~40 ENGINE-BUT-FAKEABLE methods | boot-based `runGameTestServer` | **unchanged in this PR** -- still need a loaded dimension/registry; migrating these individually is follow-up work, not this slice |

The legacy boot-based gate (`runGameTestServer`, its known-failure-set
verify step, the checksum step, and the artifact upload) is **unchanged
by this PR**, per the ticket's own instruction to keep it intact until
the replacement is reviewed and ready. This PR is additive only: one new
no-boot JUnit class, one new doc.

## MINECRAFT-614: timing

Confirmed locally, this PR's branch: `./gradlew test` (all no-boot JUnit,
including the new class) completes in well under a second of actual test
execution time, as part of a build whose `test` task already runs on
every CI build via `./gradlew build`'s lifecycle -- no additional CI
wall-clock cost. The legacy boot-based `runGameTestServer` step is
unchanged and keeps its existing ~31-minute wall time (see this doc's
and `docs/overworld-nether-climate-sampling.md`'s prior timing notes);
this PR does not change that number in either direction.
