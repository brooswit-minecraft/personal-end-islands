# MINECRAFT-615: Zippy playtest checklist (change-triggered, single account)

Jira MINECRAFT-615, follow-up to MINECRAFT-614 and Story 598's cutover
recommendation (comment 57667). Covers only the three behaviors from that
recommendation that are NOT exercised by this ticket's own no-boot JUnit
additions (`IslandMobSpawnHandlerTest`,
`PlayerEventHandlerIslandRedirectEligibilityTest`,
`PlayerEventHandlerBedFallbackEligibilityTest`) -- each of those tests
pins a pure eligibility decision with injected values; the three cases
below need the real engine to observe the actual side effect (a
remembered portal, a real landing spot, a real anchor's charge). One
account is sufficient for all three; re-run only when
`PlayerEventHandler` or `IslandMobSpawnHandler` changes.

**Trigger**: re-run this checklist only when a change touches
`PlayerEventHandler.java` or `IslandMobSpawnHandler.java` (or their new
extracted pure methods above). Not required on every build.

**World**: the same world/seed used by the MINECRAFT-614 checklist
(`docs/zippy-playtest-checklist.md`) is fine to reuse -- no new world
needed.

## 1. Failed portal-entry retention

A portal-entry attempt that does NOT actually land the player must leave
the player's previously remembered portal untouched -- "latest beats
earlier" only applies to a travel that actually succeeds
(`PlayerEventHandler#onPlayerTickPre`'s `rememberLastPortal` call is
guarded by `changeDimension(...) != null`).

**Correction (John, Story 598 comment 57674 / MINECRAFT-615 comment
57675):** entry into the island from an Overworld portal is a fixed
teleport (`IslandGenerator.ORIGIN`) with no safe-spot search of its own,
so making a second portal's far side "unsafe" does not actually fail
that entry and would prove nothing -- do not stage that setup.

1. Step through a working Overworld Nether portal once; confirm (via the
   fountain's return behavior, section 3 of the MINECRAFT-614 checklist)
   that this portal is now your remembered return point.
2. Check whether a precisely scoped, already-existing way to cancel this
   specific entry exists (e.g. an operator-available command or
   permission denial that cancels the underlying travel event for this
   player only, with no other side effect). If one is actually
   available, use it on a second Overworld Nether portal, then use the
   fountain to return and confirm you still land at the FIRST portal
   from step 1, not the second.
3. If no such precisely scoped cancellation is actually available,
   **mark this case explicitly "not verified"** rather than staging an
   unrelated-mechanism workaround (e.g. an unsafe landing spot) or
   adding any new test harness -- an unverified report here is the
   correct outcome, not a failure to fix.

## 2. Safe base-row exit after upper-row entry

Entering a tall lit portal with feet in an upper row must still produce a
safe landing beside the portal's own BASE row on the fountain's RETURN
trip through that same portal, not the touched (upper) row
(`findSafeGroundOutsidePortal` always scans down to the base first, and
only runs inside `resolveFountainExit` -- the Overworld-to-island entry
itself is a fixed teleport with no base-row scan at all, so this policy
is only observable on the way back).

**Correction (John):** verify the fountain's actual return landing
beside the base of that same Overworld portal -- arrival on the island
after the entry leg does not exercise this scan at all and is not
evidence either way.

4. Build a Nether portal frame at least 3 blocks tall so it has a real
   upper row distinct from its base.
5. Enter the portal with your feet in an upper row (e.g. by approaching
   from a raised platform), not the base -- this is the portal position
   that gets remembered as your return point (whatever block your feet
   were actually touching, per `rememberLastPortal`).
6. On your island, cross the exit fountain to trigger the return. Confirm
   you land safely beside the BASE row of that SAME Overworld portal (not
   the upper row you entered through, and not floating/stuck), proving
   the base-row scan ran on the return leg.

## 3. Unchanged Nether anchor charge/respawn on fallback

Routing the fountain's exit through the bed-or-spawn fallback must never
read or spend a real charged respawn anchor's charge, and must never
route to the Nether even if the anchor is the player's actual saved
respawn point (`resolveBedOrOverworldSpawn` only ever reads an Overworld
bed; see `PlayerEventHandler#isEligibleForBedFallback`).

**Correction (John):** place the anchor in the vanilla Nether (not the
island), and read its charge and your saved respawn point before and
after purely by observation -- never by breaking or replacing the
anchor, which would itself change the thing being measured.

7. In the vanilla Nether, place and charge a respawn anchor at a known
   position `<x> <y> <z>` to a known charge level, and use it
   (right-click while it has charge) so it becomes your saved respawn
   point. Record the exact charge level via a non-destructive read
   explicitly scoped to the Nether (so it inspects that block
   regardless of which dimension you are standing in when you run it):
   `/execute in minecraft:the_nether run data get block <x> <y> <z> Charges`.
   Record your saved respawn point the same read-only way, as an
   operator -- `/data get entity` accepts exactly one NBT path per
   call, so run these four separately: `/data get entity @s
   SpawnDimension`, `/data get entity @s SpawnX`, `/data get entity @s
   SpawnY`, and `/data get entity @s SpawnZ`. These read the player's
   own saved-respawn NBT fields directly and never modify them.
8. Ensure you have no valid Overworld bed and no lit Overworld portal
   remembered (clear both, per section 5c of the MINECRAFT-614
   checklist).
9. Cross the island's fountain portal. Confirm you land at Overworld
   world spawn -- NOT the Nether, and not at the anchor.
10. Re-run the exact same five read-only commands from step 7 at the
    same `<x> <y> <z>` -- the `/execute in minecraft:the_nether run
    data get block ...` anchor read (now run from the Overworld, which
    is exactly why the dimension is pinned explicitly rather than left
    to whichever dimension you happen to be standing in), then the four
    separate `/data get entity @s SpawnDimension`/`SpawnX`/`SpawnY`/`SpawnZ`
    calls -- without breaking, replacing, or otherwise interacting with
    the anchor. Confirm every value is UNCHANGED from step 7 -- the
    fallback lookup never read or consumed the real anchor data.

## Reporting

Record pass/fail per case above, with what you actually observed. Post
the result on MINECRAFT-615. A verified pass on all three cases, with no
unexplained failure, is what this ticket treats as covering the residual
gap Wroosbit's recommendation (57667) left for real-engine evidence.
