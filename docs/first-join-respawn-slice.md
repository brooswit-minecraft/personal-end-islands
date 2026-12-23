# First-join and respawn slice (MINECRAFT-600)

Revised per review feedback on commit 9e55820 (shared-End grid rejected):
each player now gets a real, separate dimension, per MINECRAFT-599's
DynamicDimensions design — see docs/dynamicdimensions-dependency.md for
the dependency itself.

## What this slice does

- `IslandIds`: deterministic one-dimension-per-player naming,
  `personalend:island_<uuid-no-dashes>`. The owning UUID is recoverable
  directly from the dimension id, so no SavedData/registry is needed to
  track who owns which island.
- `PlayerEventHandler#onPlayerLoggedIn` / `#ensureIslandLoaded`: on login,
  calls `DynamicDimensionRegistry#loadDynamicDimension(id, generator, type)`
  for that player's dimension id, reusing vanilla's own End `ChunkGenerator`
  and `DimensionType` objects (both immutable config, safe to share across
  levels) — the terrain reads as "End-generated" without touching
  `minecraft:the_end`'s own registry entry, region files, or dragon state.
  `loadDynamicDimension` is create-if-missing-else-load-from-disk in one
  call, so this is also the restart/reload path — no separate "first join"
  flag needed.
- **No dragon fight is possible in these dimensions.** Verified against
  the real decompiled 1.21.1 source: `ServerLevel` only constructs an
  `EndDragonFight` when `this.dimension() == Level.END &&
  this.dimensionTypeRegistration().is(BuiltinDimensionTypes.END)` — a
  dimension id check, not a `DimensionType`-value check — and a dynamic
  dimension's key is `personalend:island_<uuid>`, never `Level.END`.
- `IslandGenerator`: places a flat End Stone platform plus a purpur
  "doorway" frame around an open interior cell, all idempotent (safe to
  call again on every reload).
- **The return portal does not reuse vanilla's `END_PORTAL` block.**
  Checked `EndPortalBlock#getPortalDestination` in the decompiled source:
  its destination logic is `currentLevel.dimension() == Level.END ?
  OVERWORLD : END` — so inside a *non*-`the_end` dimension it would send
  the player (and build a platform) into the real End, which is exactly
  the "use the vanilla exit to bypass our rules" failure mode flagged in
  review. Instead, the doorway is a plain position check (not a block
  type) in `PlayerEventHandler#onPlayerTickPost`; stepping into it calls
  `ServerPlayer#findRespawnPositionAndUseSpawnBlock(false, ...)` directly —
  the same vanilla method the real End-exit portal itself calls for its
  End→Overworld case — then `teleportTo` that resolved destination. Valid
  bed/respawn-anchor wins; otherwise Overworld world spawn, exactly
  vanilla's own fallback rule, not a custom one.
- `PlayerEventHandler#onRespawnPosition` (`PlayerRespawnPositionEvent`)
  forces death respawn to the player's own island regardless of any set
  bed, except `event.isFromEndFight()` (the real dragon-exit case), which
  is left untouched.
- `PlayerEventHandler#onPlayerTickPost` also handles visitor mode: while a
  player is in a `personalend:island_*` dimension that isn't their own,
  force Adventure; leaving (to anything other than another foreign island)
  reverts to Survival. Tracked per-UUID so only players this mod itself
  switched get reverted — an op's own Creative elsewhere is never touched.

## Manual test matrix (ticket acceptance)

Requires a running dedicated server + two client identities; not
executable in this environment.

| Case | Expected | Covered by |
|---|---|---|
| Player A first join | `personalend:island_<A>` created, platform + doorway present | `onPlayerLoggedIn` → `ensureIslandLoaded` → `IslandGenerator` |
| Player B first join | Separate dimension `personalend:island_<B>`, no overlap with A's | id is derived from B's own UUID |
| Server restart, A rejoins | Same dimension id reloaded (region files on disk), no regeneration/duplication | `loadDynamicDimension`'s load-existing-else-create semantics |
| A dies with no bed set | Respawns on own island (`personalend:island_<A>`) | `onRespawnPosition`, `copyOriginalSpawnPosition(false)` |
| A dies with a bed set in Overworld | Still respawns on own island, bed ignored | same — bed candidate is overridden unconditionally (non-dragon-exit case) |
| A steps into the doorway on their island | Returns to Overworld bed/anchor if valid, else world spawn | `findRespawnPositionAndUseSpawnBlock` + `teleportTo` |
| B visits A's island (teleport command) | B forced to Adventure while there | `onPlayerTickPost`, `IslandIds.ownerOf(dimension) != player` |
| B goes from A's island directly to C's island | Stays Adventure throughout (visitor-to-visitor) | same check re-applies on every foreign island, no revert in between |
| B leaves A's island for the Overworld | B reverts to Survival | `revertIfForced`, only for UUIDs this mod forced |
| Any player in the real `minecraft:the_end` | Unaffected; dragon fight and exit portal work normally | island dimensions are a disjoint namespace (`personalend:*`); nothing here touches `Level.END` |

## Build evidence

`./gradlew build -x test` succeeds end to end: NeoGradle userdev pulls the
pinned `dynamicdimensions-neoforge` build (see
docs/dynamicdimensions-dependency.md) from the task-local Maven repo,
`compileJava` compiles clean, and `jar` produces
`personalendislands-0.1.0.jar` containing `IslandIds`,
`PersonalEndIslandsMod`, `PlayerEventHandler` (with the `DimensionType`
clone and the restored `getEntity()` instanceof guard), and
`IslandGenerator`. No in-game/dedicated-server run performed — see the
GameTest fixture outline below for what that would look like and what it
still can't cover.

- Minecraft: 1.21.1
- NeoForge: 21.1.148 (both this mod and the pinned DynamicDimensions build
  target the same version, so they share one NeoForm decompile/patch
  pipeline instead of needing two)
- Java: Temurin 21.0.12.1 (the JRE actually used to run `javac` -- see
  docs/dynamicdimensions-dependency.md for why the system JDK path in this
  environment couldn't be used directly)
- NeoGradle userdev: 7.0.170; Parchment: 2024.11.17
- DynamicDimensions: `dev.galacticraft:dynamicdimensions-neoforge:0.10.0+cb83d221-dirty`,
  built from the pinned commit `cb83d221d3b6688dab267bafe496cf34f349846a`
  (see docs/dynamicdimensions-dependency.md)

## Disposable GameTest fixture (two synthetic identities)

A NeoForge `@GameTest` can register two `FakePlayer`s
(`net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft`, or
`GameTestHelper#makeMockServerPlayerInLevel`) with distinct UUIDs inside a
disposable `gameTestServer` run, and drive the mod's own logic directly
(it's all static methods on `PlayerEventHandler`, no event-bus ceremony
needed in-test):

1. Call `ensureIslandLoaded`-equivalent logic for UUID A and UUID B (the
   method itself is private; a test would call through
   `PlayerEvent.PlayerLoggedInEvent` or expose a package-private entry
   point) and assert the two resulting `ServerLevel`s have different
   `ResourceKey<Level>`s matching `IslandIds.dimensionKey(A)` /
   `dimensionKey(B)`.
2. Place a distinct marker block at a fixed offset from `IslandGenerator.ORIGIN`
   on each island (something the generator doesn't already place) and
   assert it round-trips.
3. Call `DynamicDimensionRegistry#unloadDynamicDimension` for both, then
   `loadDynamicDimension` again (the closest in-process analogue to a
   graceful restart without actually restarting the JVM) and assert both
   markers are still there and the dimension keys are unchanged.
4. Fire a synthetic `PlayerRespawnPositionEvent` for A (not from the dragon
   fight) and assert the resulting transition targets A's own island
   regardless of a bed set beforehand.
5. Teleport B into A's dimension and tick it; assert B's game mode flips to
   `ADVENTURE`; teleport B back to the Overworld and tick; assert it
   reverts to `SURVIVAL`.

This was not implemented in this environment (no running server to
develop/iterate the GameTest against), but every step above only needs
APIs already exercised by the real compiled jar above.

**What this fixture cannot cover, and still needs a real client/server
pair:**
- (No longer true: `TestLogin` now runs the real server login in game tests,
  and `RestartCheckGameTests` does it across a real server restart. Only the
  client's half is still uncovered.) Actual network join/login (a `FakePlayer` never goes through
  `PlayerList`'s real connection handshake), so the *first-join* trigger
  itself (`PlayerLoggedInEvent` firing from a genuine client connect) is
  unverified by this fixture.
- Anything rendered: seeing the island/doorway client-side, visible
  Adventure-mode UI changes, chat/action-bar feedback.
- A real bed (sleeping in it, the vanilla "spawn point set" message) --
  the fixture can only pre-set a respawn position via the same API a bed
  would call, not sleep in one.
- True process-level server restart (region files surviving an actual JVM
  shutdown/relaunch, not just an in-process unload/reload cycle).
- Multiple real human accounts interacting concurrently (network latency,
  packet ordering, concurrent chunk loading across two real connections).
