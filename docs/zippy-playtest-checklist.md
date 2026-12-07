# MINECRAFT-614: Zippy playtest checklist (real-engine-only coverage)

Jira MINECRAFT-614, continuation of MINECRAFT-607's migration plan
(`docs/ci-fast-checks-migration-plan.md`). This covers ONLY the behavior
that genuinely needs a real client/server pair and cannot be proven by
`runGameTestServer`'s `FakePlayer` or by no-boot JUnit -- per the
migration plan's "What genuinely needs the real engine" section. It does
not repeat MINECRAFT-606's already-accepted structure/biome playtest
(fortress/bastion_remnant/nether_fossil/ruined_portal_nether,
soul-sand/glowstone-below-seam, the five vanilla Nether biome IDs) --
that evidence stands and is not re-verified here.

**Exact build**: this PR's head commit (see the linked PR for the exact
40-char SHA) -- a build from `main` with no production-behavior changes,
only test-infrastructure and docs. Use the `personalendislands-jar`
artifact from this PR's own CI run, not a locally rebuilt jar.

**World**: new world, World Type **"Overworld (Nether Floor Preview)"**
(the `nether_floor_overworld` preset), **seed `0`** -- same deterministic
seed used by MINECRAFT-606/609's own playtest routes, so existing F3
evidence on those tickets stays a valid cross-check if anything looks
different here.

## 1. First join lands you on your own island

1. Join as a fresh player (no prior login on this world). You should be
   teleported directly to a small island, not the Overworld spawn point.
2. F3 should show a dimension id of the form
   `personalend:island_<uuid>` -- `IslandIds` deliberately mints island
   dimension ids under its own `personalend` namespace, distinct from
   this mod's `personalendislands` id (see `IslandIds`'s class Javadoc);
   that is expected, not a bug.
3. Stay on the island; do not leave yet (needed for step 5 below).

## 2. Two players get separate islands

4. Have a second player join. Confirm their dimension id is a different
   `personalendislands:island_<uuid>` than the first player's (from step
   2) -- two genuinely distinct dimensions, not the same one shared.

## 3. Marker survives unload/reload (explicitly required by this ticket)

5. As player 1, place a distinct marker block (e.g. a gold block) at a
   clearly-remembered spot near spawn -- for example 5 blocks straight up
   from the island's own spawn point (block coordinates `X=0, Y=69, Z=0`
   relative to the island's own origin, matching the GameTest fixture's
   own marker offset).
6. Leave the island back to the Overworld (or disconnect).
7. **Fully restart the server process** (not just a relog) -- this
   guarantees a real unload-then-reload disk round trip of the dynamic
   dimension, the one behavior a `FakePlayer`-based GameTest's
   in-process-only unload/reload can't fully stand in for.
8. Rejoin as player 1. Confirm you're routed back to the SAME island
   dimension id as step 2, and the marker block from step 5 is still
   there, unchanged.

## 4. Visitor mode on a foreign island

9. As player 2, travel to player 1's island (however this build exposes
   that -- e.g. following them through their portal, or an existing
   visit command if one exists in this build).
10. Confirm player 2 is forced into Adventure mode while present on
    player 1's island (cannot break/place blocks), and reverts to
    Survival immediately on leaving.

## 5. Fountain's unrelated-transfer exemption

11. On your own island, stand well away from the exit fountain
    (the prebuilt structure near `X=+5, Y=65, Z=0` relative to the
    island origin) and try any unrelated End-ward transfer available in
    this build (e.g. an admin teleport to the End, if permitted for
    testing) -- confirm it is NOT redirected back to the Overworld; it
    should behave like a normal transfer to the real End.
12. Now walk onto the fountain's own End Portal block (within a few
    blocks of `X=+5, Y=65, Z=0`) and confirm THAT crossing IS intercepted
    and redirects you to the Overworld (your saved bed/respawn point, or
    world spawn if none) instead of the real End.

## 6. Vanilla Nether portal redirects to your own island

13. Build and light a normal Nether portal on your island (or use an
    existing one if this preset provides one) and step through.
14. Confirm you land back on YOUR OWN island dimension, not the real
    Nether and not another player's island.

## 7. Natural-survival spawn runs (the two heaviest GameTest removals)

15. In the Overworld, below the local seam (see
    `docs/overworld-nether-climate-sampling.md` for the current seam/
    boundary conventions), stand in a real Nether-biome area with
    `doMobSpawning` on and natural light conditions for several minutes.
    Confirm real Nether-type monsters (e.g. Zombified Piglin, Ghast,
    Piglin, Hoglin, Magma Cube -- see
    `docs/overworld-nether-floor-mobs-and-glowstone.md` for the full
    list) spawn naturally, without forcing/summoning anything.
16. Confirm ordinary surface Overworld spawns elsewhere on the map are
    unaffected (no Nether mobs spawning above the seam).

## 8. Real-generation/serialization spot-check

17. Fly/explore a short real stretch below the seam and confirm soul
    sand and glowstone appear where expected (cross-check against the
    fixed coordinates already documented and Zippy-verified on
    MINECRAFT-606/609 -- this step is a sanity re-check of those same
    documented spots after this ticket's test-infrastructure-only
    changes, not a new search).
18. Save and reload the world once (quit to title, reopen) and confirm
    the same terrain/biomes are still there (serialization round trip),
    independent of the dynamic-island-specific check in section 3.

## Reporting

Record, per section above: pass/fail, the exact coordinates/dimension
ids you observed, and anything that looked wrong. Post the result on
MINECRAFT-614 (and the active story, MINECRAFT-598) per the ticket's
own handoff requirement. A verified pass on every section above, with no
unexplained failure, is what this ticket treats as "accepted."
