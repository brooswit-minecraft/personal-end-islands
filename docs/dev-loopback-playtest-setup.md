# MINECRAFT-614: loopback-only two-profile dev playtest (for Tayne on Zippy)

Per John's comments 57645/57646/57649. Covers the two Zippy items marked
NOT VERIFIED in comment 57642: foreign-island visitor Survival→Adventure
(try block use)→Survival, and proof that the unrelated-End-transfer hook
actually fires uncanceled. **No already-authorized second client was found
in this project's Jira history** (checked); this assumes none exists.

This was prepared and compiled (never run end-to-end) on `servyboi`, which
has no display stack and only ~3.3GB free on its system disk. It needs
Zippy's verified desktop to actually execute. Pushed to `origin` as branch
`minecraft-614-dev-loopback-probe` (built on top of merged main `e1b69e4`)
-- **no PR opened, do not merge this branch.** It adds one nonshipping
diagnostic command (`DevOnlyTravelProbeCommand`), gated behind a system
property so it does not exist unless explicitly enabled. No other
production code changed. Delete the branch once this diagnostic session
is done.

John's comment 57649 found two real bugs in the first version of this
probe (wrong event bus for command registration; inferring cancellation
from `changeDimension`'s return value instead of the real event). Both
are fixed and reconfirmed compiling on this branch -- see the class
Javadoc in `DevOnlyTravelProbeCommand.java` for exactly what changed.

## 1. Exact build -- use this prebuilt jar, do not build on Zippy

Zippy's PATH `javac` is Java 17; this mod needs 21. Per John's comment
57649, prefer a prebuilt jar over requiring a JDK/build there.

- **`personalendislands-0.1.0.jar`**, built from this branch at commit
  `c561aeb` (plus the two source fixes above) on top of merged main
  `e1b69e4`.
- SHA-256: `10f9257ad3be0e53a0c4d8fc96c24e5de43e4b65d0ac3186bd3e4ede1c83d394`
- Confirmed on this branch, just now: `./gradlew compileJava` and
  `./gradlew build -x test` both `BUILD SUCCESSFUL` with both fixes in
  place.
- This agent has no path to hand Tayne a file directly -- pull this exact
  commit from `origin/minecraft-614-dev-loopback-probe` and build once
  with a Java 21 JDK (the verified Modrinth Java 21 runtime per comment
  57651 works for this) to reproduce this same jar, or ask for the jar to
  be attached to this ticket if a build must be avoided entirely.

## 2. DynamicDimensions dependency -- use Zippy's existing sandbox copy, not a new one

Comment 57651: Zippy's sandbox already has a pinned DynamicDimensions file
present, SHA-256 `a1f66422f9a12eb5afa345f9357915b96c183e046ec1e22478366adeef1bb56`.
This agent's own locally-built copy of the same pinned source commit
(`cb83d221d3b6688dab267bafe496cf34f349846a`, see
`docs/dynamicdimensions-dependency.md`) hashes differently:
`52f3159e752627f7df78608ce4ea6b4c104250b7ccdf2e6034733099e1a7593d`.

**Do not assume the filename alone proves these are the same bytes -- they
aren't identical, confirmed by hash.** This is very likely the same
already-documented, benign variance `build.yml`'s own comments call out:
the published version coordinate embeds build metadata that differs
machine-to-machine (e.g. `0.10.0+2` in real CI vs `0.10.0+cb83d221-dirty`
built locally) even from the identical pinned source commit, which changes
the jar's embedded manifest/version string and therefore its hash, without
changing the dependency's actual code. It has not been proven byte-for-byte
identical beyond that explanation.

**Recommendation: use Zippy's existing, already-verified-working
DynamicDimensions jar** (the one already proven to work in Zippy's own
sandbox for the real Zippy playtest in comment 57642) alongside the
`personalendislands-0.1.0.jar` above, rather than introducing a
differently-built DynamicDimensions jar from this agent's environment.
If you want to independently confirm they're the same pinned source, the
commit is `cb83d221d3b6688dab267bafe496cf34f349846a` on
`TeamGalacticraft/DynamicDimensions`, branch `minecraft/1.21`.

## 3. Two separate dev profiles (Windows/Zippy)

Per comment 57651: use a **fresh `D:` test directory** (81.9 GiB free),
not the regular sandbox profile (`C:` only has 15.5 GiB free).

```
D:\pei-devtest\profile-a\
D:\pei-devtest\profile-b\
```

Each needs a NeoForge 21.1.148 / Minecraft 1.21.1 client install (per
https://docs.neoforged.net/docs/1.21.1/gettingstarted/#server-testing)
with `personalendislands-0.1.0.jar` and Zippy's existing DynamicDimensions
jar (section 2) both in its `mods\` folder. Use two different in-game
player names (offline-mode profiles) so they're distinguishable as two
separate players.

## 4. Disposable loopback-only dedicated server (Windows/Zippy)

```
D:\pei-devtest\server\
```

- Same two jars in `mods\`.
- `eula.txt`: `eula=true`
- `server.properties`:
  - `online-mode=false`
  - `server-ip=127.0.0.1` (binds loopback only -- **verify before either
    profile joins**: `netstat -ano | findstr 25565` should show
    `127.0.0.1:25565`, never `0.0.0.0:25565` or a real interface IP)
  - world preset: the same `nether_floor_overworld` preset and
    **seed `0`** the existing Zippy checklist already uses.
- Start with the verified Modrinth Java 21 runtime's `java.exe`, e.g.
  (adjust the actual install path):
  ```
  "<path-to-modrinth-java21>\bin\java.exe" -Dpersonalendislands.devprobe=true -jar <neoforge-server-launcher>.jar nogui
  ```
  run from inside `D:\pei-devtest\server\`. This is a real dedicated
  server; it does not need a display, only the two **clients** do.
- Do not open any port beyond loopback, and do not touch any existing
  server install, account, or authentication -- this is a throwaway
  directory, deleted after the session.

## 5. The manual session (one pass, both checks)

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
   This drives the player through the real production entry point
   (`ServerPlayer#changeDimension`, the exact method the fountain
   handler itself calls) rather than just moving them, so it genuinely
   exercises the real `EntityTravelToDimensionEvent` hook. A capture
   listener records the real event object itself (not an inference from
   the return value), so the chat output reports the event's own
   `isCanceled()` and target dimension directly. A canceled result here
   (with no portal block nearby) would itself be the bug John is asking
   to rule out.

## 6. Report back

Post on MINECRAFT-614: pass/fail for steps 4-6 above, the exact chat
output from `/pei_devprobe_end_transfer`, and whether loopback-only
binding was confirmed before anyone joined. This is a one-time manual
diagnostic, not a new permanent gate -- the existing `build.yml` boot
gate and release process are completely unchanged by this branch.
