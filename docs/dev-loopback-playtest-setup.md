# MINECRAFT-614: loopback-only two-profile dev playtest (for Tayne on Zippy)

Per John's comments 57645/57646/57649/57651/57652. Covers the two Zippy
items marked NOT VERIFIED in comment 57642: foreign-island visitor
Survival→Adventure (try block use)→Survival, and proof that the
unrelated-End-transfer hook actually fires uncanceled. **No
already-authorized second client was found in this project's Jira
history** (checked); this assumes none exists.

This was prepared and compiled (never run end-to-end) on `servyboi`, which
has no display stack and only ~3.3GB free on its system disk. It needs
Zippy's verified desktop to actually execute. Pushed to `origin` as branch
`minecraft-614-dev-loopback-probe` (built on top of merged main `e1b69e4`)
-- **no PR opened, do not merge this branch.** It adds one nonshipping
diagnostic command (`DevOnlyTravelProbeCommand`), gated behind a system
property so it does not exist unless explicitly enabled. No other
production code changed. Delete the branch once this diagnostic session
is done.

Two rounds of corrections from John's source review (comments 57649,
57652), both fixed and reconfirmed compiling on this branch -- see the
class Javadoc in `DevOnlyTravelProbeCommand.java` for exactly what
changed:
- `RegisterCommandsEvent` registered on the wrong bus (fixed: the real
  NeoForge game bus, `NeoForge.EVENT_BUS`).
- Cancellation inferred from `changeDimension`'s return value instead of
  the real event object (fixed: a `LOWEST`-priority capture listener now
  records the actual `EntityTravelToDimensionEvent`).
- The probe didn't verify its own precondition -- that the source is
  genuinely the player's own island, clear of any End Portal block, not
  just that the destination happens to be the real End (fixed: the
  command now refuses to run and reports exactly why if the player isn't
  on their own island or is touching an `END_PORTAL` block, and the
  capture listener separately records the entity's actual source
  dimension at fire time as corroborating evidence, reported in the chat
  output alongside the cancellation result).

## 1. Exact build -- use this prebuilt jar, do not build on Zippy

Zippy's PATH `javac` is Java 17; this mod needs 21. Per comment 57649,
prefer a prebuilt jar over requiring a JDK/build there; per comment
57652, use the installed Windows `run.bat` with Java 21, adding the
dev-only flag via `user_jvm_args.txt` rather than a hand-built command
line.

- **`personalendislands-0.1.0.jar`**, built from this branch at commit
  `2547e11` (plus the precondition-check fix above, not yet pushed as its
  own commit -- see below) on top of merged main `e1b69e4`.
- SHA-256: `108d85b77c7896c0c21db82b3b9128f8d0cfb74feb6fb57cee669afcaf61793d`
- Confirmed on this branch, just now: `./gradlew compileJava` and
  `./gradlew build -x test` both `BUILD SUCCESSFUL`.
- This agent has no path to hand Tayne a file directly -- pull this exact
  commit from `origin/minecraft-614-dev-loopback-probe` and build once
  with a Java 21 JDK (the verified Modrinth Java 21 runtime per comment
  57651 works) to reproduce this same jar, or ask for the jar to be
  attached to this ticket if a build must be avoided entirely.
- `user_jvm_args.txt` (NeoForge's installed-server convention, read by
  the generated `run.bat`), one line:
  ```
  -Dpersonalendislands.devprobe=true
  ```

## 2. Required mods and their exact hashes -- all three, both sides

Per comment 57652: the pinned DynamicDimensions build's own
`neoforge.mods.toml` (`dependencies.dynamicdimensions`, `modId =
"badpackets"`, `versionRange = "[0.8,)"`, `side = "BOTH"`) requires
**Bad Packets** on both the client and the server, not just
DynamicDimensions + this mod. Three jars total, every one hashed:

| Mod | Coordinate | SHA-256 (as resolved/built in this agent's environment) |
|---|---|---|
| `personalendislands-0.1.0.jar` | this branch, commit `2547e11`+precondition fix | `108d85b77c7896c0c21db82b3b9128f8d0cfb74feb6fb57cee669afcaf61793d` |
| `dynamicdimensions-neoforge-0.10.0+cb83d221-dirty.jar` | `dev.galacticraft:dynamicdimensions-neoforge` | `52f3159e752627f7df78608ce4ea6b4c104250b7ccdf2e6034733099e1a7593d` |
| `badpackets-neo-0.8.2.jar` | `lol.bai:badpackets:neo-0.8.2` | `6e97bf8c2a66df484e8c100a1fc1b615b8beac70ec44f4c3bc07bb672dcd54c6` |

**DynamicDimensions hash note (comment 57651):** Zippy's sandbox already
has a pinned DynamicDimensions file present, hash
`a1f66422f9a12eb5afa345f9357915b96c183e046ec1e22478366adeef1bb56` --
**different** from this agent's own locally-built copy above, despite
both deriving from the identical pinned source commit
`cb83d221d3b6688dab267bafe496cf34f349846a` (`docs/dynamicdimensions-dependency.md`).
Do not assume the filename alone proves the bytes are the same -- they
aren't. This is very likely the same already-documented, benign variance
`build.yml`'s own comments call out (the published version coordinate
embeds build metadata that differs machine-to-machine, e.g. `0.10.0+2` in
real CI vs `0.10.0+cb83d221-dirty` built locally, which changes the jar's
manifest and hash without changing the dependency's actual code), but
that has not been proven byte-for-byte beyond that explanation.
**Recommendation: use Zippy's existing, already-verified-working
DynamicDimensions jar** (the one already proven to work in Zippy's own
sandbox for the real Zippy playtest in comment 57642), not a new one from
this agent's environment.

**Bad Packets** (`lol.bai:badpackets`) is published to Maven Central
under that exact coordinate -- unlike DynamicDimensions, there is no
"-dirty"/locally-rebuilt ambiguity here. Pulling `neo-0.8.2` directly
should reproduce the hash above exactly; if it doesn't, that's worth
flagging on its own.

## 3. Two separate dev profiles (Windows/Zippy)

Per comment 57651: use a **fresh `D:` test directory** (81.9 GiB free),
not the regular sandbox profile (`C:` only has 15.5 GiB free).

```
D:\pei-devtest\profile-a\
D:\pei-devtest\profile-b\
```

Each needs a NeoForge 21.1.148 / Minecraft 1.21.1 client install (per
https://docs.neoforged.net/docs/1.21.1/gettingstarted/#server-testing)
with all three jars from section 2 in its `mods\` folder. Use two
different in-game player names (offline-mode profiles) so they're
distinguishable as two separate players.

## 4. Disposable loopback-only dedicated server (Windows/Zippy)

```
D:\pei-devtest\server\
```

- Same three jars in `mods\`.
- `eula.txt`: `eula=true`
- `server.properties`:
  - `online-mode=false`
  - `server-ip=127.0.0.1` (binds loopback only -- **verify before either
    profile joins**, per comment 57652, with PowerShell:
    ```
    Get-NetTCPConnection -LocalPort 25565
    ```
    `LocalAddress` must read `127.0.0.1`, never `0.0.0.0` or a real
    interface IP)
  - world preset: the same `nether_floor_overworld` preset and
    **seed `0`** the existing Zippy checklist already uses.
- Use the installed server's generated `run.bat` (NeoForge's standard
  installed-server launch script) with the verified Modrinth Java 21
  runtime and `user_jvm_args.txt` from section 1 -- not a hand-built
  `java -jar` command line. This is a real dedicated server; it does not
  need a display, only the two **clients** do.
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
6. As Player A, **while standing on their own island**, well away from
   any fountain/portal structure, run:
   ```
   /pei_devprobe_end_transfer
   ```
   This drives the player through the real production entry point
   (`ServerPlayer#changeDimension`, the exact method the fountain
   handler itself calls) rather than just moving them, so it genuinely
   exercises the real `EntityTravelToDimensionEvent` hook. The command
   itself first checks -- and refuses to run, with a clear chat message,
   if not true -- that you are actually on your own island and not
   touching an `END_PORTAL` block. A capture listener then records the
   real event object (not an inference from the return value) plus the
   entity's own source dimension at fire time, so the chat output
   reports the event's own `isCanceled()`, its target dimension, and
   confirmation the recorded source matches your own island. A canceled
   result here (with every precondition satisfied) would itself be the
   bug John is asking to rule out.

## 6. Report back

Post on MINECRAFT-614: pass/fail for steps 4-6 above, the exact chat
output from `/pei_devprobe_end_transfer` (all of it, including the
precondition-check and source-dimension lines), and the
`Get-NetTCPConnection` output confirming loopback-only binding before
anyone joined. This is a one-time manual diagnostic, not a new permanent
gate -- the existing `build.yml` boot gate and release process are
completely unchanged by this branch.
