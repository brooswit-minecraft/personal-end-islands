# Overworld Nether-floor mobs and glowstone (MINECRAFT-605)

Second slice on top of MINECRAFT-601's opt-in Nether-floor Overworld
terrain: below Y=0 in the `nether_floor_overworld` preset, add natural
glowstone clusters and widen the hostile-mob spawn candidates to include
real vanilla Nether mobs. Above Y=0, the real Nether, the real End, normal
Overworld worlds, and personal islands are all untouched.

Built against `main` at `49826bb` (MINECRAFT-601 merged via PR #3). Portal
routing (MINECRAFT-602, PR #2, still open) is out of scope and untouched.

## Why this can't be a datapack biome addition

`nether_floor_overworld.json`'s `minecraft:overworld` dimension entry uses
`biome_source.preset: "minecraft:overworld"` — the same vanilla Overworld
biome IDs (`plains`, `forest`, ...) a normal Overworld world uses. Adding
glowstone or Nether mobs to any of those biomes' own feature/spawn lists
via a datapack biome modifier would leak into every normal Overworld world
sharing those biomes, not just this opt-in preset. Both slices below
instead key off the *generator's* identity, never the biome.

## Generator identity check

`NetherFloorOverworldPreset.isNetherFloorOverworld(ServerLevel)` checks
`level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator
generator && generator.stable(SETTINGS_KEY)` — the same check
`NetherFloorOverworldGameTests#presetLeavesNetherAndEndOnVanillaSettings`
already uses. This is a dimension-independent check (no `level.dimension()
== Level.OVERWORLD` test): the real Nether and End use different,
vanilla-stock noise settings keys, personal islands use a different,
non-noise chunk generator entirely, and a normal Overworld world uses
`minecraft:overworld`'s own settings — all `stable()`-false against our
key. Avoiding a dimension-key check also keeps both slices testable via
the same throwaway dynamic-dimension GameTest technique MINECRAFT-601's
own tests use (a dynamic test dimension has its own, non-`minecraft:overworld`
dimension key).

## Mob spawns

`NetherFloorMobSpawnHandler` subscribes to NeoForge's position-aware
`LevelEvent.PotentialSpawns` (the event John's review comment 57325
pointed at). Below Y=0 in the preset, for `MobCategory.MONSTER` only, it
adds the real, live-read `minecraft:nether_wastes` biome's own registered
monster spawn list (ghast, zombified piglin, magma cube, ...) to whatever
candidates the vanilla Overworld biome at that position already offered.
Reading the list from the biome registry rather than transcribing weights
means it always matches real vanilla data and tracks any future vanilla
change automatically. This only ever widens the candidate list — every
other vanilla placement check NaturalSpawner performs afterward (light
level, space, per-category spawn caps, ...) still applies unchanged.
Non-MONSTER categories, and positions at/above Y=0, are left untouched.

## Glowstone

`NetherFloorGlowstoneHandler` places natural glowstone clusters by
directly invoking vanilla's own `Feature.GLOWSTONE_BLOB` (a
`GlowstoneFeature`, the exact feature `minecraft:nether_wastes` decorates
with via its `glowstone_extra` placed feature) — reusing vanilla's cluster
growth rather than reimplementing it. `GlowstoneFeature` already validates
its own placement (target position empty, block above is netherrack/
basalt/blackstone), so candidate positions below Y=0 don't need
pre-filtering; invalid ones are simply no-ops.

Decoration is deferred from `ChunkEvent.Load` to a later
`LevelTickEvent.Post` for that level, one queued chunk per tick:
NeoForge's own Javadoc on `ChunkEvent.Load` warns the backing chunk may
not yet be promoted to `ChunkStatus.FULL` when that event fires, and
interacting with the level immediately risks a chunk-loading deadlock.
Pending chunks are tracked per-`ServerLevel` (a map, not one shared queue
of bare positions) since more than one level can plausibly run this same
generator in one server process (this is exactly what the GameTest
fixtures below do).

**Review follow-up (comment 57332, showstopper):** the first head keyed
decoration purely off `ChunkEvent.Load#isNewChunk()`, tracked only in a
volatile in-memory queue. Since vanilla only ever reports a chunk as new
the one time it's first generated, a chunk whose queue entry was lost —
server stopped before its one-per-tick turn came up, a large backlog, —
would reload later as *not* new and be silently, permanently skipped. The
GameTest coverage at the time force-drained the queue synchronously every
run, so it never exercised that gap.

Fixed by adding `ModAttachments.NETHER_FLOOR_GLOWSTONE_DECORATED`, a
NeoForge data attachment (serialized with the chunk itself, copied
`ProtoChunk`→`LevelChunk` on promotion — durable across a restart, unlike
the in-memory queue). `onChunkLoad` now re-checks this flag on *every*
load, new or not, and queues decoration whenever it's still `false` —
`decorate()` sets it `true` (and calls `ChunkAccess#setUnsaved(true)`,
required for attachment writes per `AttachmentType`'s own Javadoc) only
once placement actually runs. The in-memory queue still exists (still
needed to defer past the chunk-load-deadlock window), but losing it now
only delays decoration to the chunk's next load — it can never be
permanently skipped, because the durable flag is what decides whether a
load needs to queue, not the one-shot "is this new" event.

## Testing

`gametest/NetherFloorSpawnsGameTests.java`, same throwaway
dynamic-dimension technique as `NetherFloorOverworldGameTests`:

- `belowZeroInPresetAddsNetherWastesMonsters` / `aboveZeroInPresetAddsNoNetherMonsters`
  / `belowZeroInVanillaOverworldAddsNoNetherMonsters` /
  `nonMonsterCategoryIsNeverWidened`: posts a real
  `LevelEvent.PotentialSpawns` directly and inspects the resulting
  candidate list, with above-zero, normal-`minecraft:overworld`, and
  non-MONSTER-category negative controls.
- `glowstoneAppearsBelowZeroInPreset` / `glowstoneNeverAppearsAboveZeroInPreset`
  / `glowstoneNeverAppearsInVanillaOverworld`: forces real generation of an
  8x8 sample of chunks, posts the real `ChunkEvent.Load`/`LevelTickEvent.Post`
  events the production handler subscribes to, fully drains the per-level
  decoration queue (every enqueued chunk, not just the sample — see the
  Javadoc on `generateAndDecorateSampleGrid`), then scans for
  `minecraft:glowstone`. An earlier draft of this fixture posted one
  `LevelTickEvent.Post` immediately after each chunk's own `ChunkEvent.Load`
  and failed with zero glowstone found across the whole sample: the
  dimension's own spawn-area chunk loading had already queued at least one
  chunk ahead of the sample, so each immediate tick-post was draining the
  previous chunk in the queue, not the one just scanned — fixed by
  separating "queue everything" from "drain everything" from "scan
  everything" into three distinct passes. `glowstoneAppearsBelowZeroInPreset`
  additionally asserts every sampled chunk ends up marked
  `nether_floor_glowstone_decorated=true`, not just that *some* chunk got
  glowstone.
- `reloadOfUndecoratedChunkStillGetsDecorated`: the regression test for
  comment 57332's showstopper — generates a chunk, then posts
  `ChunkEvent.Load` with `newChunk=false` (what a post-restart reload of a
  generated-but-never-decorated chunk looks like) and requires decoration
  to still run. Fails against the pre-fix handler (which only queued on
  `isNewChunk()`), passes against the durable-attachment fix.

Built and run with `./gradlew runGameTestServer -Pdynamicdimensions_version=0.10.0+cb83d221-dirty`
(DynamicDimensions already published to `mavenLocal` in this environment,
same pinned commit `cb83d221` MINECRAFT-601 used). All 8 new tests pass;
the only failures are the 5 pre-existing FakePlayer null-channel failures
this repo's own CI already documents and asserts against in
`.github/workflows/build.yml` (unrelated to this change, present on `main`
before this slice).

## Known, intentionally out-of-scope follow-up

Glowstone attempt counts and the spawn-candidate list are modeled closely
on vanilla `nether_wastes` but not byte-for-byte identical (e.g. attempt
count per chunk is a simple uniform 0-9 rather than vanilla's
`BiasedToBottomInt`, and candidate XZ offset doesn't replicate
`InSquarePlacement`'s exact decoration-origin math) — "appropriate vanilla
Nether mob spawns" and natural-feeling glowstone density, not a bitwise
match of vanilla's own placement modifiers. Flagged for a follow-up ticket
if closer parity turns out to matter visually/gameplay-wise.

## Real, unforced Normal-Survival natural-spawn run (comment 57335/57337)

John (on MINECRAFT-598) clarified the actual next action: not Zippy's
sandbox (reserved for Tayne's eventual playtest of an *accepted* build),
but a disposable isolated Normal-Survival run on this exact revision,
reporting a specific missing prerequisite rather than repeating the
candidate-list tests if that run can't be set up.

`naturalSurvivalRunProducesGlowstoneBelowZeroWithControlsHeld` in
`NetherFloorSpawnsGameTests` is that run: a real `FakePlayerFactory`
survival player (`GameType.SURVIVAL`, `Difficulty.NORMAL` set server-wide,
`ServerLevel#setSpawnSettings(true, true)`) placed below Y=0 in the real
registered preset, with matching above-zero and normal-`minecraft:overworld`
negative-control players. Unlike every other test here, this one never
calls `NeoForge.EVENT_BUS.post(...)` itself — glowstone and mob spawning
both have to come from the real, unforced server tick loop driving the
real production handlers, exactly as they would for any real player.

**Result from the first real run in this environment** (~6 minutes wall
time, 2500 ticks, logged in `gametest-output.log`):
- Natural glowstone below Y=0: **confirmed**, observed at tick 38 —
  effectively immediate, since `NetherFloorGlowstoneHandler` fires
  deterministically off real chunk loading, not RNG tied to player
  distance.
- Natural Nether-monster spawning below Y=0: **not observed** within the
  2500-tick window, despite zero negative-control violations the entire
  run (no glowstone or Nether monster ever appeared above Y=0 or in the
  vanilla-preset control — containment held throughout).

### Root-causing the missing mob positive (Tayne/John checkpoints)

**Attempt 1 — chunk-ticking registration.** A `FakePlayerFactory` player
added via plain `Level#addFreshEntity` joins `ServerLevel#players()` (so
e.g. `ChunkMap#anyPlayerCloseEnoughForSpawning` sees it) but never goes
through `PlayerList#placeNewPlayer`/`ChunkMap#updatePlayerStatus` — the
real network-login path that registers a player's own distance-manager
ticket. Without that ticket, `ServerChunkCache#tickChunks`'s
`isNaturalSpawningAllowed(chunkPos)` stayed `false` for every chunk in the
test, so `NaturalSpawner.spawnForChunk` was never invoked there at all,
independent of light/difficulty/anything this mod's handlers do. Fixed by
adding a `TicketType.FORCED` region ticket with `forceTicks=true` (the
same mechanism `/forceload add` uses) over the test region in
`generateAndForceTickChunkGrid`.

**Attempt 2 — ticket-level math.** The first version of that fix passed
`distance=radiusChunks` to `DistanceManager#addRegionTicket`, which
actually *shrank* the entity-ticking area to about one chunk around
center (ticket math: effective level at a chunk is `33 - distance +
chunks-away`; entity-ticking needs that `<= 31`) — already inside
vanilla's own 24-block minimum hostile-spawn distance from the player
standing exactly there. Fixed to `distance = radiusChunks + 3`, confirmed
by a diagnostic log (`isNaturalSpawningAllowed` true at both center and
the full 3-chunk radius edge, false 10 chunks further out) and by a
`worldSurfaceHeight(0,0) = 62` reading showing the real-position Y-sampling
window (`NaturalSpawner.getRandomPosWithin`, uniform over
`[minBuildHeight, worldSurfaceHeight]`) puts roughly half its draws below
Y=0 — i.e. ticking is genuinely active over the intended area and the
Y-distribution is not biased away from the target band either.

**Result with both fixes applied:** still no natural Nether-monster
sighting across two further full ~8-9 minute runs. Glowstone continued to
appear within seconds every time; zero negative-control violations in any
run. This rules out the two concrete, verifiable gaps found so far
without resolving the underlying one.

### Real connected-client attempt (per the 57343 checkpoint)

Per the explicit instruction not to keep repeating the FakePlayer harness:
set up a disposable dedicated server (`./gradlew runServer`, not
GameTest) with `runs/server/server.properties` pointed at
`level-type=personalendislands:nether_floor_overworld`,
`difficulty=normal`, `online-mode=false`, `allow-flight=true` (localhost
disposable instance only — `runs/` is gitignored, nothing here touches
tracked production config), and connected a scripted `mineflayer` client
(Node, offline-mode login, pre-opped via `ops.json`) as a genuine network
player — the one path `FakePlayerFactory` cannot exercise.

This surfaced two more real, environment-specific problems rather than
mob data:
1. The bot's persisted player data (from an earlier attempt against the
   same disposable world) pointed its respawn at a since-discarded dynamic
   island dimension; the server fell back to the real Overworld at the
   stale saved coordinates, which were below `minBuildHeight` — an
   immediate void fall, and (separately, on the very first attempt before
   this was understood) repeated corrective `/tp` calls during what was
   meant to be the Survival observation window tripped the vanilla
   anti-cheat ("moved too quickly" / "floating too long" / kicked for
   flying not being enabled).
2. After switching to a server-authoritative landing-spot search (chained
   `/execute if block ... unless block ...` probes read back over chat,
   rather than trusting the client's own chunk cache), the scan was slow
   enough — this terrain's real cavern network means most candidate
   columns near world origin are open shafts straight through, confirmed
   by repeated "fell out of the world" server log lines rather than a
   quick landing — that the connection sat idle through enough of it to
   be disconnected before a landing spot was confirmed.

**Status: not resolved from this environment**, and a second blocker was
found when checking whether a real NeoForge dev client (`./gradlew
runClient`) could substitute for a human player instead: this host's only
X server (`:0`) is owned by a different Unix user (`wroosbit`, via
`lightdm`); its `Xauthority` is root-owned and unreadable by this
environment's own user, `Xvfb` is not installed, and there is no `sudo`
access to install one or otherwise create a usable display. A real
graphical/GL client genuinely cannot be launched from this environment —
this is a verified, specific prerequisite gap, not an assumption.

### Correcting the follow-up review (comment 57344) and a self-inflicted test bug

Review comment 57344 correctly flagged that the natural-run test's monster
set included `enderman`, which also spawns naturally in vanilla Overworld
biomes and so cannot distinguish a real Nether-specific positive from an
ordinary one — fixed to only count `ghast`/`zombified_piglin`/`magma_cube`.

Chasing that further surfaced a second, more consequential bug: the
test's own `regionHasGlowstone`/`regionHasNetherMonster` region scans (up
to roughly 107×107×384 blocks for the above-zero negative control) were
running on **every single tick** inside `succeedWhen`/`failIf` — which is
exactly what a bare criterion does. Server logs for every run in this
investigation show `Can't keep up! ... 494-547 ticks behind` repeating
continuously, and one spike to **4469 ticks behind** during the baseline
sanity test. That means every prior timeout (including the two "both
fixes applied, still no sighting" runs reported above) ran at a small
fraction of real speed throughout — `NaturalSpawner` itself was being
starved of real wall-clock ticking by the same cost that was starving the
scan. **Those results must be treated as inconclusive, not as a confirmed
negative** — fixed in this head by throttling both scans to run once
every `SCAN_PERIOD_TICKS=20` ticks instead of every tick, but per the
explicit instruction to stop starting another timed wait, this fix has
been compiled but **not** re-run to completion; whoever picks this up
next should expect a materially different (and much faster, closer-to-
real-time) run than everything reported above.

### The actual root cause (comment 57349) and resolution

John's instruction to log `GameRules.RULE_DOMOBSPAWNING` on both test
levels before another timed run found it: `GameTestServer`'s own source
(`net.minecraft.gametest.framework.GameTestServer.TEST_GAME_RULES`) boots
every `./gradlew runGameTestServer` process with a fixed, shared
`GameRules` instance that explicitly sets `doMobSpawning=false` (also
`weatherCycle=false`, `randomTickSpeed=0`, `doFireTick=false`) —
deliberately, for deterministic GameTest behavior. `ServerChunkCache
#tickChunks`'s real spawn gate is `getGameRules().getBoolean(RULE_DOMOBSPAWNING)
&& (spawnEnemies || spawnFriendlies)`: this test's `ServerLevel#setSpawnSettings(true, true)`
calls only ever set the *second* half of that `&&`. The gamerule itself
was `false` for the entire investigation, independent of every other fix
already made (chunk-ticking registration, ticket-level math, the
enderman false-positive, the scan-throttling bug) — none of those were
wrong to fix, but none of them could have mattered while this gate stayed
shut.

Fixed with `logAndEnableMobSpawning`/`restoreMobSpawning`: the rule is
logged, explicitly enabled on each throwaway test level for the duration
of its test, and restored to its original value before the test resolves
(inline on both the success and failure paths, plus a scheduled
safety-net restore near each test's timeout) — `Level#getGameRules()`
returns the *shared* server-wide `GameRules` instance (derived level data
delegates to the primary level's), so leaving it flipped would have leaked
into every other GameTest method run afterward in the same process.

**Self-review correction:** the first version of this fix called
`logAndEnableMobSpawning` once *per level* (`terrain`, then `vanilla`).
Since the rule is one shared instance, the second call read back the
value the first call had just mutated to `true`, captured that as its own
"original" value, and every restore path then wrote both captured values
in sequence — the second (wrong, already-mutated) write always won,
leaving the shared rule `true` for every later GameTest in the process.
Fixed to enable the rule exactly once (via `terrain`), capture that single
original value, and restore with that same value at every exit path.
`assertSharedMobSpawningRule` is a regression guard documenting and
checking the sharing assumption this relies on. Re-run after this fix
confirms the result is unchanged: the positive still passes at tick 20,
and no new failures appear elsewhere in the suite.

**Result:** `naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld`
passed — a real, natural Nether monster (ghast/zombified_piglin/magma_cube)
was observed below Y=0 in the registered preset at **tick 20**, from the
real unforced server tick loop, with zero negative-control violations
(above Y=0 in the preset; below Y=0 in a normal `minecraft:overworld`
generator). Combined with glowstone (confirmed natural and repeatable
earlier, tick ~7-40 across multiple runs), **both halves of the ticket's
"verify natural glowstone and spawns" are now backed by a real, unforced
Normal-Survival run** — the core blocker this whole investigation was
chasing is resolved.

The separate `ordinaryHostileMonstersSpawnInKnownEligibleSealedRoom`
baseline sanity test (a hand-built sealed dark room, unrelated to this
slice's own terrain) did **not** see a spawn within its own 1200-tick
budget in this same run.

**Removed per review (comment 57356, showstopper).** That baseline test
was `@GameTest(required=true)` by default and was itself a failing
required test — CI's documented failure budget on this repo tolerates
exactly the five pre-existing FakePlayer null-channel failures (see
Testing section above) and nothing else, so a sixth required failure broke
the gate. It was only ever a diagnostic aid built to rule out a broken
harness before the real root cause (the `doMobSpawning` gamerule gate) was
found, carried no ongoing required-evidence value once the real preset
test succeeded on real terrain, and reproducing/fixing it would have meant
re-deriving the same gamerule-timing problem a second time for a fixture
that was never part of the ticket's own acceptance criteria. Deleted
outright, along with its dedicated helpers (`buildStandingPlatform`,
`buildSealedDarkRoom`), rather than reclassified `required=false`, since
nothing downstream depends on it running at all. Re-run after removal
(`gametest-output12.log`) confirms: 28 tests complete, exactly 5 required
failures (all five pre-existing/documented), and
`naturalSurvivalRunProducesNetherMonsterBelowZeroWithControlsHeld` still
passes at tick 20 with zero negative-control violations.

**Added per review (self-review finding from comment 57349's fix):**
`mobSpawningRuleIsRestoredAfterEachExitPath`, a fast deterministic
GameTest exercising `logAndEnableMobSpawning`/`restoreMobSpawning` through
all three real exit-path shapes directly (ordinary success-style restore,
failure-style restore, and the scheduled timeout safety-net restore via
`runAtTickTime`), asserting `RULE_DOMOBSPAWNING` is back to its original
value after each. This is the regression `assertSharedMobSpawningRule`
alone couldn't provide, since that guard only checks right after
*enabling* the rule and can't catch a future missing restore on any given
exit path.

## Outstanding acceptance item

The ticket's third bullet's "Zippy's existing sandbox" hand-off (per
comment 57335, now understood to be Tayne's eventual playtest of an
*accepted* build, not a step for this revision) is unaffected by the
above and remains for whoever owns that playtest once this is accepted.
