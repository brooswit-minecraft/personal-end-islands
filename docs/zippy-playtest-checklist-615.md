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

A portal-entry attempt that does NOT actually land the player (e.g. the
destination landing spot is unsafe, or `changeDimension` otherwise fails)
must leave the player's previously remembered portal untouched -- "latest
beats earlier" only applies to a travel that actually succeeds
(`PlayerEventHandler#onPlayerTickPre`'s `rememberLastPortal` call is
guarded by `changeDimension(...) != null`).

1. Step through a working Overworld Nether portal once; confirm (via the
   fountain's return behavior, section 3 of the MINECRAFT-614 checklist)
   that this portal is now your remembered return point.
2. Build a second Overworld Nether portal somewhere else, then make its
   landing spot unsafe on the destination side (e.g. surround the only
   open neighbor of its base row with blocks/lava) so entry cannot
   succeed cleanly.
3. Attempt to enter the second portal. Then use the fountain to return.
   Confirm you still land at the FIRST portal from step 1, not the
   second -- proving a failed/unsuccessful entry never overwrites the
   remembered portal.

## 2. Safe base-row exit after upper-row entry

Entering a tall lit portal with feet in an upper row must still produce a
safe landing beside the portal's base row, not the touched row
(`findSafeGroundOutsidePortal` always scans down to the base first).

4. Build a Nether portal frame at least 3 blocks tall so it has a real
   upper row distinct from its base.
5. Enter the portal with your feet in an upper row (e.g. by approaching
   from a raised platform), not the base.
6. Confirm you land safely beside the portal's BASE row on arrival (on
   your island, after the Overworld->island leg, or back in the
   Overworld via the fountain), not floating/stuck beside the upper row
   you actually touched.

## 3. Unchanged Nether anchor charge/respawn on fallback

Routing the fountain's exit through the bed-or-spawn fallback must never
read or spend a real charged respawn anchor's charge, and must never
route to the Nether even if the anchor is the player's actual saved
respawn point (`resolveBedOrOverworldSpawn` only ever reads an Overworld
bed; see `PlayerEventHandler#isEligibleForBedFallback`).

7. Place and charge a respawn anchor in the Nether (or on your island, if
   anchors work there) with a known charge level, and use it (sleep is
   not required for anchors) so it becomes your saved respawn point.
   Record its exact charge level.
8. Ensure you have no valid Overworld bed and no lit Overworld portal
   remembered (clear both, per section 5c of the MINECRAFT-614
   checklist).
9. Cross the island's fountain portal. Confirm you land at Overworld
   world spawn -- NOT the Nether, and not at the anchor.
10. Check the anchor's charge level again (e.g. by breaking and
    re-placing it, or its visual charge state). Confirm it is UNCHANGED
    from step 7 -- the fallback lookup never consumed it.

## Reporting

Record pass/fail per case above, with what you actually observed. Post
the result on MINECRAFT-615. A verified pass on all three cases, with no
unexplained failure, is what this ticket treats as covering the residual
gap Wroosbit's recommendation (57667) left for real-engine evidence.
