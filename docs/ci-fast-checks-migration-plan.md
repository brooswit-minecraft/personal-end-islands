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
