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

- **Baseline green run** (unmodified, confirms the candidate gate works
  at all before the negative control): commit `1a5514d`, run
  https://github.com/brooswit-minecraft/personal-end-islands/actions/runs/47970817592
  -- `success`, 13m15s (02:26:26Z–02:39:41Z UTC), `personalendislands-jar`
  artifact present (133,029 bytes).
- **Red run** (broken resource, `minecraft:overworld`): commit `8a967b4`,
  run https://github.com/brooswit-minecraft/personal-end-islands/actions/runs/47972851996
  -- `failure`, 10m59s (02:41:23Z–02:52:22Z UTC). `./gradlew build` exited
  1 at `NetherFloorOverworldPresetDatapackContractTest.endDimensionUsesVanillaEndNoiseSettings()`
  (confirmed locally first: `39 tests completed, 1 failed`). "Compute jar
  checksum" and "Upload jar artifact" did not run -- GitHub Actions skips
  every subsequent step by default once a step fails, and this workflow
  has no `continue-on-error` anywhere. Confirmed via the Actions API:
  `{"total_count":0,"artifacts":[]}` for this run -- zero artifacts
  produced.
- Resource restored to `minecraft:end` (commit `20f9114`).
- **Green run** (restored): run
  https://github.com/brooswit-minecraft/personal-end-islands/actions/runs/47974354449
  -- `success`, 8m55s (02:52:46Z–03:01:41Z UTC), `personalendislands-jar`
  artifact present again (133,058 bytes, a different jar -- expected,
  since `DynamicDimensions`' version-metadata capture step produces a
  fresh coordinate each run per `build.yml`'s own documented behavior).

## Checksum-step robustness fix (Story 598 comment 57664)

The original `sha256sum *.jar | tee personalendislands.jar.sha256` has no
`pipefail`: with a missing jar, `sha256sum` itself fails
(`'*.jar': No such file or directory`), but `tee` -- the last command in
the pipe -- still succeeds (writing an empty file), so the step's own
exit code is 0. That would have let a build that silently produced no
jar still report this step as green with an empty manifest.

Proven locally with plain shell, no Minecraft or hosted run:
```
$ cd build/libs   # empty, no jar
$ sha256sum *.jar | tee personalendislands.jar.sha256
sha256sum: '*.jar': No such file or directory
$ echo "exit code: $?"
exit code: 0        # <- the bug: this should not be 0
```
Fixed step (`set -euo pipefail`, direct redirection instead of `tee`,
explicit empty-jar-directory check, and a `sha256sum -c` self-verification
of the manifest it just wrote):
- Missing jar: exits 1 with "No jar found in build/libs -- refusing to
  publish."
- Jar present: succeeds, writes a valid manifest, `sha256sum -c` reports
  `fake.jar: OK`.
- Corrupted/malformed manifest (bonus check of the same self-verification
  path): `sha256sum -c` itself fails with "no properly formatted checksum
  lines found."

Also added `if-no-files-found: error` to the artifact-upload step (the
default is `warn`, which still succeeds) so an absent jar/checksum path
fails that step too, not just a quiet skip.

Per comment 57664: this fix only hardens the **candidate's own** checksum
step for when/if a cutover actually happens -- it does not touch `main`'s
trigger or required-check identity, and merging branch-scoped PR #15
alone would not, by itself, replace `main`'s gate (that needs a separate,
explicit trigger/identity change this PR does not make).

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
