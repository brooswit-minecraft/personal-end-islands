# MINECRAFT-616: Zippy playtest checklist (real-engine-only coverage)

Covers ONLY the behavior that genuinely needs a real client/server pair
and cannot be proven by `runGameTestServer`'s `FakePlayer` (which has no
real network `Connection`, so it cannot complete an actual cross-dimension
hop — see `IslandGameTests`/`HomePortalItemGameTests`' class docs) or by
no-boot JUnit. Does not repeat MINECRAFT-614's already-accepted coverage
of first join, two separate islands, marker survival across unload/
reload, or visitor Adventure/Survival mode — that evidence stands. No new
Minecraft-boot test gate is added or needed for any of this — every step
below is a manual, real-engine observation.

**Exact build**: this PR's head commit (see the linked PR for the exact
40-char SHA). Use the `personalendislands-jar` artifact from this PR's own
CI run, not a locally rebuilt jar.

**World**: new world, vanilla **"Default"** World Type (the opt-in
`nether_floor_overworld` preset no longer exists — see
`docs/nether-floor-removal-and-old-saves.md`), any seed.

## 1. Vanilla Nether portals and Eyes of Ender are completely unaffected

1. Build and light a normal Nether portal in the Overworld. Step through
   it. Confirm you arrive in the real Nether (NOT redirected to your own
   island) — the old private-island redirect is removed.
2. Throw an Eye of Ender toward a stronghold as normal. Confirm nothing
   mod-specific happens — no Eye-based teleport exists in this mod.

## 2. Tomb of Home Portal: craft, travel home, and round trip

3. Craft a **Tomb of Home Portal** (1 book + 1 ender pearl in a crafting
   grid). Confirm the result is named "Tomb of Home Portal" and the
   ingredients are consumed.
4. In the Overworld, far from where you started, right-click to use the
   Tomb. Confirm you arrive on your own private island, at its spawn
   point, and land safely (not stuck in a block).
5. Immediately use the Tomb again, now standing on your own island.
   Confirm it sends you back to the same safe block in the Overworld you
   used it from in step 4 (report the same block, not exact sub-block
   position) — not your original first-join location, not world spawn.
6. Confirm the Tomb was NOT consumed by either use (still in your
   inventory, same item).
7. Repeat steps 4–5 from a second, different Overworld location. Confirm
   the round-trip target updates to the NEW location (latest wins), not
   the one from step 4.

## 3. Fountain vs. Tomb return are two independent stores

John's correction (comment 57737): using the Tomb to go home sets BOTH
the fountain's visit origin and the Tomb's own round-trip target from the
same block, so steps 4–7 alone cannot prove they're actually separate
data. This section forces them apart using a self-crafted Scroll (which
only ever touches the fountain's visit origin, never the Tomb's data).

8. Mark the Overworld block you used the Tomb from in step 7 as **block
   A** (the Tomb's current round-trip target).
9. Travel to a clearly different Overworld location and mark it **block
   B**.
10. Craft a **Scroll of Home Portal** (1 paper + 1 ender pearl) bound to
    yourself. From block B, use that self-crafted scroll. Confirm you
    arrive at your own island spawn and the scroll is consumed.
11. Walk onto the fountain. Confirm you are returned to **block B**, not
    block A — this proves the fountain reads the Scroll's own
    per-visit-origin record, completely independent of the Tomb's stored
    target.
12. From block B again, use a second self-crafted scroll (or re-enter by
    whatever means) to get back onto your own island.
13. While on the island this time, use the **Tomb** (not the fountain).
    Confirm it returns you to **block A**, not block B — this proves the
    Tomb's own round-trip target is a separate store that the intervening
    Scroll visits in steps 10–12 never touched.

## 4. Fountain fallback: no visit origin, and death clears a stale one

14. From a fresh account that has never used a Tomb or Scroll (first join
    only): walk onto your own island's fountain. Confirm you land at a
    valid Overworld bed if you have slept in one, or world spawn if you
    have not — never stuck, never routed through any stale location.
15. From a block **C**, use the Tomb (or a self-crafted Scroll) to reach
    your own island, so a visit origin is now recorded at C. Then die
    (on the island or elsewhere) so a death respawn sends you back to
    your island (existing behavior, unchanged). From there, walk onto the
    fountain. Confirm it does **NOT** return you to block C — death must
    clear that prior visit origin, not just skip recording a new one — it
    falls through to your bed/world spawn exactly like step 14 (review
    finding, PR #17 comment 7522568784: a death respawn used to leave an
    earlier visit origin sitting in persisted data for the fountain to
    reuse).
16. Immediately after step 15, use the Tomb again (now on your island
    after the death respawn). Confirm it STILL returns you to block C —
    the Tomb's own round-trip target is a separate store and must survive
    the death respawn even though the fountain's visit origin did not.

## 5. Friend invitation: two real accounts, independent return

**This section needs two real logins — if a second account is not
available, mark it unchecked/not verified rather than substituting a
single account, a bot, or skipping ahead.**

17. As player 1 (the crafter), **shift-click craft** (bulk craft) at
    least two **Scroll of Home Portal**s in one action (1 paper + 1
    ender pearl each). Confirm EACH resulting scroll is individually
    named "Scroll of `<player 1's name>`'s Home Portal" — bulk craft must
    bind every resulting stack, not just the first.
18. Give one of those scrolls to player 2 (drop it, or use a container).
19. As player 2, in the Overworld, right-click to use the scroll. Confirm
    player 2 is sent to player 1's island spawn, lands safely, and is
    forced into Adventure mode immediately (existing visitor protection,
    unchanged) — and that the scroll is consumed from player 2's
    inventory.
20. Confirm player 1 was NOT moved or affected by player 2's use at all.
21. As player 2, walk onto the fountain on player 1's island. Confirm
    player 2 is returned to the exact Overworld spot they used the scroll
    from in step 19 — independent of whatever player 1's own Tomb/visit
    data says (per section 3 above).
22. As player 2, leave the island (back through the fountain) and confirm
    Survival mode is restored immediately (existing behavior, unchanged).
23. Try using a scroll while already standing on the crafter's own
    island. Confirm it refuses (no travel, scroll not consumed, a message
    is shown) rather than doing anything.

## 6. Server config: start-with-Tomb

24. With `startWithHomePortalTomb` at its default (`true`) in the server
    config, join as a brand-new player. Confirm a Tomb of Home Portal is
    in their inventory immediately after the first-join teleport.
25. Have that same player disconnect and reconnect. Confirm they do NOT
    receive a second Tomb — first join only.
26. Set `startWithHomePortalTomb` to `false`, restart the server, and join
    as a different brand-new player. Confirm NO Tomb is given on first
    join.
27. Confirm an already-initialized player from step 24/25 is unaffected
    by the config change in step 26 either way (no Tomb added or removed
    retroactively).

## 7. No duplicate visitor route

28. Confirm the ONLY way to reach another player's island as a visitor is
    a Scroll bound to them — there is no Nether portal, no Eye of Ender,
    and no other item/mechanic that places you on a foreign island.

## Reporting

Record, per section above: pass/fail, the exact coordinates/dimension ids
you observed, and anything that looked wrong. Post the result on
MINECRAFT-616. A verified pass on every section above (section 5 marked
unchecked only if a genuine second account was unavailable) is what this
ticket treats as "accepted".
