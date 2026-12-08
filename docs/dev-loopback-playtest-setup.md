# MINECRAFT-614: loopback-only two-profile dev playtest (for Tayne on Zippy)

Per John's comments 57645/57646. Covers the two Zippy items marked
NOT VERIFIED in comment 57642: foreign-island visitor Survival→Adventure
(try block use)→Survival, and proof that the unrelated-End-transfer hook
actually fires uncanceled. **No already-authorized second client was found
in this project's Jira history** (checked); this assumes none exists.

This was prepared on `servyboi`, which has no display stack and only
~3.3GB free on its system disk -- deliberately NOT exercised end-to-end
here for that reason. It needs a machine with a real GUI and normal free
disk (Zippy). Nothing here was pushed to `origin`; it lives only on the
local branch `minecraft-614-dev-loopback-probe`, built on top of merged
main (`e1b69e4`).

**Do not merge this branch.** It adds one nonshipping diagnostic command
(`DevOnlyTravelProbeCommand`), gated behind a system property so it does
not exist unless explicitly enabled -- see below. No other production
code changed. Delete the branch once this diagnostic session is done.

## 1. Build

```
./gradlew build -Pdynamicdimensions_version=0.10.0+cb83d221-dirty
```

(or whatever version `:neoforge:properties` reports after publishing
DynamicDimensions locally -- see `build.yml` for the exact dance if
starting from nothing). Produces `build/libs/personalendislands-*.jar`.
Confirmed compiling and building cleanly on this branch as of this
writeup (`BUILD SUCCESSFUL`, `compileJava`/`jar`/`assemble` all green).

## 2. Two separate dev profiles

Two **separate directories**, each with its own copy of the exact same
built jar and the exact same `dev.galacticraft:dynamicdimensions-neoforge`
version -- this is what "two distinct dev profiles" means here, not two
Mojang accounts:

```
~/pei-devtest/profile-a/
~/pei-devtest/profile-b/
```

Each needs a NeoForge 21.1.148 / Minecraft 1.21.1 client install (the
normal launcher dev setup, per
https://docs.neoforged.net/docs/1.21.1/gettingstarted/#server-testing)
with this mod's jar dropped into its `mods/` folder. Use two different
in-game player names (e.g. via offline-mode profiles) so they're
distinguishable as two separate players.

## 3. Disposable loopback-only dedicated server

A third, separate directory for the server itself:

```
~/pei-devtest/server/
```

- Same built jar in `mods/`.
- `eula.txt`: `eula=true`
- `server.properties`:
  - `online-mode=false` (no real Mojang auth needed for a loopback dev test)
  - `server-ip=127.0.0.1` (binds loopback only -- **verify this before
    either profile joins**: `ss -ltnp | grep 25565` should show
    `127.0.0.1:25565`, never `0.0.0.0:25565` or a real interface IP)
  - `level-type` / world preset: the same `nether_floor_overworld` preset
    and **seed `0`** the existing Zippy checklist already uses, for a
    like-for-like comparison with comment 57642's evidence.
- Start with `java -jar <neoforge server jar> nogui` (or the NeoForge
  server-install script) from that directory. This is a real dedicated
  server; it does not need a display, only the two **clients** do.
- To enable the diagnostic command below, add `-Dpersonalendislands.devprobe=true`
  to the server's JVM args.

Do not open any port beyond loopback, and do not touch any existing
server install, account, or authentication -- this is a throwaway
directory, deleted after the session.

## 4. The manual session (one pass, both checks)

1. Player A joins. Record their island dimension id (F3).
2. Player B joins. Record their (different) island dimension id.
3. Player B travels to Player A's island (operator `/teleport
   <PlayerB> <PlayerA's island dimension>` -- there's no in-game visit
   route, per MINECRAFT-598's own scope).
4. Confirm Player B is in Adventure mode there; **try to break or place a
   block** to confirm it's actually enforced, not just the HUD mode
   label.
5. Operator-teleport Player B back to the Overworld (or their own
   island). Confirm they revert to Survival.
6. As either player, stand well away from any fountain/portal structure
   and run:
   ```
   /pei_devprobe_end_transfer
   ```
   This is the nonshipping diagnostic added on this branch
   (`DevOnlyTravelProbeCommand`) -- unlike an ordinary `/tp`, it drives
   the player through the real production entry point
   (`ServerPlayer#changeDimension`, the exact method the fountain
   handler itself calls) rather than just moving them, so it actually
   exercises the real `EntityTravelToDimensionEvent` hook. It reports in
   chat whether the event fired **uncanceled** and which dimension the
   player actually landed in. A canceled result here (with no portal
   block nearby) would itself be the bug John is asking to rule out.

## 5. Report back

Post on MINECRAFT-614: pass/fail for steps 4-6 above, the exact chat
output from `/pei_devprobe_end_transfer`, and whether loopback-only
binding was confirmed before anyone joined. This is a one-time manual
diagnostic, not a new permanent gate -- the existing `build.yml` boot
gate and release process are completely unchanged by this branch.
