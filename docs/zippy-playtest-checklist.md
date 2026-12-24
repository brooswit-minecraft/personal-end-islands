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
   `personalend:island_<uuid>` than the first player's (from step
   2) -- two genuinely distinct dimensions, not the same one shared.

## 3. Marker survives unload/reload AND a vanilla Nether portal routes you back to your own island

John's correction (MINECRAFT-598 comment 57628): an initialized Overworld
login does **not** auto-return you to your island, and a Nether portal
**built on the island itself is not intercepted** -- the redirect only
fires for a portal built in the Overworld. Combining the old separate
§3/§6 into one sequence avoids relying on either wrong assumption.

5. As player 1 on your own island, **record your island's dimension id**
   (from F3, per section 1) for comparison later.
6. Place a distinct marker block (e.g. a gold block) at a
   clearly-remembered spot near spawn -- for example 5 blocks straight up
   from the island's own spawn point (block coordinates `X=0, Y=69, Z=0`
   relative to the island's own origin, matching the GameTest fixture's
   own marker offset).
7. Leave the island back to the Overworld. **Verify you are actually
   standing in the Overworld before the next step** -- production only
   suppresses the automatic island-teleport on a player's very first
   join; it does not move an already-initialized player back to the
   Overworld on reconnect, so simply disconnecting while still on the
   island does NOT satisfy this step.
8. **Fully restart the server process** (not just a relog) -- this
   guarantees a real unload-then-reload disk round trip of the dynamic
   dimension, the one behavior a `FakePlayer`-based GameTest's
   in-process-only unload/reload can't fully stand in for. (CI now restarts
   a real server too, see `RestartCheckGameTests`.)
9. Rejoin as player 1. You left from the Overworld, so you will land back
   there, **not** automatically on your island -- that is expected, not a
   bug. A player who logged out on an island comes back to that same spot
   on the island.
10. Build and light a normal Nether portal **in the Overworld** (not on
    the island -- an island-built portal is not intercepted).
11. **While still standing in the Overworld, before stepping through
    that portal**: place a bed nearby and sleep in it once, to set it
    as your valid Overworld respawn point for section 5 below (this
    fresh world has no bed yet, and the only tested way back to the
    Overworld from the island is this same portal, so set the bed up
    now while you're already here rather than returning later).
12. Now step through that lit portal with your feet at `Y>=0`.
13. Confirm you arrive back at the SAME island dimension id recorded in
    step 5, not the real Nether and not another player's island, and
    that the marker block from step 6 is still there, unchanged.

## 4. Visitor mode on a foreign island

John's correction: player 2 cannot reach player 1's island by following
their portal (an Overworld Nether portal always routes its own user back
to *their own* island, per section 3 above) -- visiting a foreign island
needs a real second login plus an operator teleport.

14. Confirm a second real test login is actually available for this
    playtest. **If a second real login is not available, mark this
    section unchecked/not verified rather than substituting a single
    account, a bot, or skipping ahead.**
15. With that second login, join in Survival, then have an operator
    `/teleport` that second player into player 1's already-loaded
    island dimension.
16. Confirm player 2 is forced into Adventure mode while present there
    (cannot break/place blocks).
17. Confirm player 2 reverts to Survival immediately on leaving.

## 5. Fountain's return priority and unrelated-transfer exemption

John's correction: the fountain's actual return priority is (1) a safe
landing beside the player's last-used **lit** Overworld Nether portal,
then (2) a valid Overworld bed, then (3) Overworld world spawn -- not
just bed-or-spawn. Also, the unrelated-transfer exemption must be
confirmed by the actual game event, not just by eye. The bed used below
is the one already placed and slept in back in section 3, step 11 --
while still in the Overworld, before stepping through that section's
portal -- since that portal is the only tested route between the
island and the Overworld.

18. On your own island, stand well away from the exit fountain
    (the prebuilt structure near `X=+5, Y=65, Z=0` relative to the
    island origin) and try any unrelated End-ward transfer available in
    this build (e.g. an admin teleport to the End, if permitted for
    testing). **Only count this as verified if you can confirm
    `EntityTravelToDimensionEvent` actually fired for a real End
    transfer with no interception** (e.g. via server logs/a debug
    command) -- if you cannot confirm the event fired, report this step
    as "not verified," not as a pass.
19. **Reset**: if that unrelated transfer succeeded, you are now in the
    real End. Have an operator teleport you back onto your own island
    (the dimension id recorded in section 3) before continuing.
20. Now walk onto the fountain's own End Portal block (within a few
    blocks of `X=+5, Y=65, Z=0`) and confirm THAT crossing IS intercepted.
    Exercise all three fallback tiers below, in this order, to prove
    both the branches and their priority (not just whichever one
    happens to be available). Each tier ends with you in the Overworld;
    since the later tiers deliberately remove your way back through a
    portal, use an operator `/teleport` back onto your island (the
    dimension id recorded in section 3) to set up and re-trigger the
    next tier -- do not rely on the fountain crossing itself to get you
    back to the island between tiers.
    a. With the lit Overworld Nether portal from section 3 still
       standing and the bed from section 3, step 11 still valid, cross
       the fountain portal and confirm you land safely beside that lit
       portal (highest priority, even with a valid bed also available).
    b. Operator-teleport back onto your island. Have an operator
       extinguish or break that Overworld Nether portal (keep the bed
       valid). Operator-teleport back onto your island's fountain
       crossing point, cross the fountain portal again, and confirm you
       now land at your valid Overworld bed.
    c. Operator-teleport back onto your island. Have an operator
       invalidate/remove that bed as well (no lit portal, no bed left).
       Operator-teleport back onto your island's fountain crossing
       point, cross the fountain portal a third time, and confirm you
       now land at Overworld world spawn.

## 6. Natural-survival spawn runs (the two heaviest GameTest removals)

21. In the Overworld, below the local seam (see
    `docs/overworld-nether-climate-sampling.md` for the current seam/
    boundary conventions), stand in a real Nether-biome area with
    `doMobSpawning` on and natural light conditions for several minutes.
    Confirm real Nether-type monsters (e.g. Zombified Piglin, Ghast,
    Piglin, Hoglin, Magma Cube -- see
    `docs/overworld-nether-floor-mobs-and-glowstone.md` for the full
    list) spawn naturally, without forcing/summoning anything.
22. Confirm ordinary surface Overworld spawns elsewhere on the map are
    unaffected (no Nether mobs spawning above the seam).

## Reporting

Record, per section above: pass/fail, the exact coordinates/dimension
ids you observed, and anything that looked wrong. Post the result on
MINECRAFT-614 (and the active story, MINECRAFT-598) per the ticket's
own handoff requirement. A verified pass on every section above, with no
unexplained failure, is what this ticket treats as "accepted."
