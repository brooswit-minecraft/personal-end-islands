# MINECRAFT-614: no-boot release-gate candidate -- evidence and coverage disposition

Per John's comments 57655 (Story MINECRAFT-598) and 57657 (this ticket):
Wroosbit reviews this candidate in parallel with the two remaining
focused-playtest cases (now explicitly time-boxed and left unverified,
per 57657). This is a **candidate for review only** -- it runs on its own
branch (`minecraft-614-no-boot-gate-candidate`) and workflow
(`.github/workflows/build-no-boot-candidate.yml`), triggered only by
pushes to that one branch plus manual dispatch. `main`'s own gate
(`build.yml`) is completely unchanged; this candidate does not run on
`main` or on pull requests, and switching `main` over is a separate,
later decision this PR does not make.

## What the candidate gate actually runs

Checkout → JDK 21 → the same pinned DynamicDimensions build dance
`build.yml` already uses (unchanged) → `./gradlew build`, which compiles
and runs every no-boot JUnit test under `src/test/` as part of Gradle's
own `test` lifecycle task → checksum → artifact upload. The boot-based
`runGameTestServer` step and its known-failure-set verification are
**removed entirely** from this candidate -- not weakened, not made
optional, removed.

## Negative control: a deliberately failing fast check blocks publication

Per John's comment 57656: on this candidate branch only, temporarily
changed `src/main/resources/data/personalendislands/worldgen/world_preset/nether_floor_overworld.json`'s
`dimensions["minecraft:the_end"].generator.settings` from
`minecraft:end` to `minecraft:overworld` -- the exact value
`NetherFloorOverworldPresetDatapackContractTest` asserts.

- **Red run** (broken resource): commit `<FILL IN>`, run
  `<FILL IN>` -- `./gradlew build` failed on the JUnit assertion;
  "Compute jar checksum" and "Upload jar artifact" did not execute
  (GitHub Actions skips every subsequent step by default once a step
  fails, and this workflow has no `continue-on-error` anywhere); no
  `personalendislands-jar` artifact was produced for that run.
- Resource restored to `minecraft:end`.
- **Green run** (restored): commit `<FILL IN>`, run `<FILL IN>` --
  `BUILD SUCCESSFUL`, checksum computed, `personalendislands-jar`
  artifact present. Total hosted duration: `<FILL IN>`.

## Coverage disposition for the five named production behaviors (comment 57656)

All five are existing `@GameTest` methods in `IslandGameTests.java` that
are **not** in the 5-method known-FakePlayer-failure set -- they already
pass, today, under the unchanged legacy boot gate, and this candidate
does not move, duplicate, or alter any of them:

| Behavior | GameTest method | Disposition |
|---|---|---|
| Island-only hostile suppression | `hostileMobsSuppressedOnIslandButNotInRealEnd` | Passing boot-gate coverage, unchanged. Not migrated in this slice. |
| Below-zero portal non-interception | `netherPortalYBoundaryDecidesRedirect` | Passing boot-gate coverage, unchanged. Not migrated in this slice. |
| Failed-entry retention | `fountainLastPortalNotOverwrittenByYBelowZeroOrFailedEntry` | Passing boot-gate coverage, unchanged. Not migrated in this slice. |
| Safe/upper-row exits | `fountainExitSkipsHazardousSideForSafeAlternateThenFallsBackWhenNoneSafe`, `fountainExitLandsAtPortalBaseAfterUpperRowEntry` | Passing boot-gate coverage, unchanged. Not migrated in this slice. |
| Charged-Nether-anchor rejection | `fountainFallsBackToOverworldSpawnNotChargedNetherAnchor` | Passing boot-gate coverage, unchanged. Not migrated in this slice. |

These are part of the ~40 "ENGINE-BUT-FAKEABLE" methods the original
migration plan (`docs/ci-fast-checks-migration-plan.md`) always deferred
("migrating these individually is follow-up work, not this slice") --
nothing here changes that; they simply continue passing under the
unchanged legacy gate referenced above.

## What remains manual-only (not covered by this candidate or any no-boot test)

- The 5 known-FakePlayer-limitation GameTest methods
  (`twoPlayersGetSeparateIslands`, `markerSurvivesUnloadAndReload`,
  `visitorIsAdventureOnForeignIslandAndSurvivalOnLeaving`,
  `fountainEntryRedirectsButUnrelatedTransferDoesNot`,
  `netherPortalInOverworldTargetsOwnIsland`) -- covered today by
  `docs/zippy-playtest-checklist.md`. Per MINECRAFT-598 comment 57643 and
  this ticket's comments 57642/57657: **island persistence, the fountain
  fallback order, and natural-survival spawns are Zippy-verified
  (PASS)**; **foreign-island visitor Adventure/Survival and the
  unrelated-End-transfer event proof remain genuinely unverified** --
  only one Minecraft identity is available for manual testing, and the
  time-boxed loopback dev-harness diagnostic (branch
  `minecraft-614-dev-loopback-probe`, preserved, not shipped) did not
  reach a completed two-client run in the time allotted. These two cases
  stay explicitly unverified; no code or test change in this candidate
  attempts to close that gap.
- The 2 natural-survival GameTest methods -- Zippy-verified (PASS), per
  comment 57642.
- The ~40 remaining ENGINE-BUT-FAKEABLE methods, including the five
  named above -- boot-gate coverage only, unchanged, not migrated.

## What this candidate does NOT do

- Does not touch `main`, `build.yml`, or any protected branch.
- Does not add any new automated Minecraft boot.
- Does not re-run or duplicate the already-accepted MINECRAFT-606
  structure/biome playtest.
- Does not change gameplay.
- Does not decide the cutover -- that's a separate decision once this
  candidate and Wroosbit's parallel review are both complete.
