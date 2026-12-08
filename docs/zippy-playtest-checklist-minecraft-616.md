# MINECRAFT-616: Zippy playtest checklist (real-engine-only coverage)

Covers ONLY the behavior that genuinely needs a real client/server pair
and cannot be proven by `runGameTestServer`'s `FakePlayer` (which has no
real network `Connection`, so it cannot complete an actual cross-dimension
hop — see `IslandGameTests`/`HomePortalItemGameTests`' class docs) or by
no-boot JUnit. Does not repeat MINECRAFT-614's already-accepted coverage
of first join, two separate islands, marker survival across unload/
reload, or visitor Adventure/Survival mode — that evidence stands.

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
   Confirm it sends you back to the EXACT spot in the Overworld you used
   it from in step 4 (not your original first-join location, not world
   spawn) — the Tomb's own round-trip target, independent of the
   fountain.
6. Confirm the Tomb was NOT consumed by either use (still in your
   inventory, same item).
7. Repeat steps 4–5 from a second, different Overworld location. Confirm
   the round-trip target updates to the NEW location (latest wins), not
   the one from step 4.

## 3. Bedrock fountain: returns to where this visit began, not the Tomb's own target

8. While on your own island (arrived there via the Tomb, per step 4/7
   above), walk onto the fountain's own End Portal block near the
   island's spawn (do NOT use the Tomb to leave). Confirm you are
   returned to the Overworld location you most recently traveled from —
   the same place the Tomb's own round trip in step 5 would also return
   you to, since both were set by the same Tomb-away use, but confirm
   these are two independently working mechanisms: after this fountain
   exit, use the Tomb to go home again, then check the fountain still
   returns you correctly a second time (it should, since the fountain
   reads its own separately-stored visit origin, not the Tomb's data).
9. From a fresh account that has never used a Tomb (first join only, no
   Tomb use yet): walk onto your own island's fountain. Confirm you land
   at a valid Overworld bed if you have slept in one, or world spawn if
   you have not — never stuck, never routed through any stale location.
10. Die while on your own island (or elsewhere) so a death respawn sends
    you back to your island (existing behavior, unchanged). From there,
    walk onto the fountain. Confirm it does NOT try to return you to
    wherever you died — death never records a visit origin — it falls
    through to your bed/world spawn exactly like step 9.

## 4. Scroll of Home Portal: two real accounts, independent return

**This section needs two real logins — if a second account is not
available, mark it unchecked/not verified rather than substituting a
single account, a bot, or skipping ahead.**

11. As player 1 (the crafter), craft a **Scroll of Home Portal** (1 paper
    + 1 ender pearl). Confirm its name is "Scroll of `<player 1's name>`'s
    Home Portal".
12. Give that scroll to player 2 (drop it, or use a container).
13. As player 2, in the Overworld, right-click to use the scroll. Confirm
    player 2 is sent to player 1's island spawn, lands safely, and is
    forced into Adventure mode immediately (existing visitor protection,
    unchanged) — and that the scroll is consumed from player 2's
    inventory.
14. Confirm player 1 was NOT moved or affected by player 2's use at all.
15. As player 2, walk onto the fountain on player 1's island. Confirm
    player 2 is returned to the exact Overworld spot they used the scroll
    from in step 13 — independent of whatever player 1's own Tomb/visit
    data says.
16. As player 2, leave the island (back through the fountain) and confirm
    Survival mode is restored immediately (existing behavior, unchanged).
17. Repeat steps 11–13 with player 1 crafting a SECOND scroll and giving
    it to player 1 themself (or using the first scroll a second time
    before it's consumed, if still held) from a DIFFERENT Overworld
    location. Confirm that use's fountain return (step 15 repeated) now
    targets the new location, not the one from step 13 — "latest visit
    wins", same as the Tomb.
18. Try using a scroll while already standing on the crafter's own island.
    Confirm it refuses (no travel, scroll not consumed, a message is
    shown) rather than doing anything.

## 5. Server config: start-with-Tomb

19. With `startWithHomePortalTomb` at its default (`true`) in the server
    config, join as a brand-new player. Confirm a Tomb of Home Portal is
    in their inventory immediately after the first-join teleport.
20. Have that same player disconnect and reconnect. Confirm they do NOT
    receive a second Tomb — first join only.
21. Set `startWithHomePortalTomb` to `false`, restart the server, and join
    as a different brand-new player. Confirm NO Tomb is given on first
    join.
22. Confirm an already-initialized player from step 19/20 is unaffected by
    the config change in step 21 either way (no Tomb added or removed
    retroactively).

## 6. No duplicate visitor route

23. Confirm the ONLY way to reach another player's island as a visitor is
    a Scroll bound to them — there is no Nether portal, no Eye of Ender,
    and no other item/mechanic that places you on a foreign island.

## Reporting

Record, per section above: pass/fail, the exact coordinates/dimension ids
you observed, and anything that looked wrong. Post the result on
MINECRAFT-616. A verified pass on every section above (section 4 marked
unchecked only if a genuine second account was unavailable) is what this
ticket treats as "accepted".
