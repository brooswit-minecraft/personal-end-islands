# DynamicDimensions dependency (pinned public-source build)

`dev.galacticraft:dynamicdimensions-neoforge` is only published to GitHub
Packages Maven (`https://maven.pkg.github.com/teamgalacticraft/dynamicdimensions`),
which requires a `read:packages`-scoped, org-authorized GitHub token even to
read a public package. No broader token was requested; instead this pins
and builds the library from its own public MIT-licensed source.

- Repo: https://github.com/TeamGalacticraft/DynamicDimensions
- Branch: `minecraft/1.21`
- Pinned commit: `cb83d221d3b6688dab267bafe496cf34f349846a`
- License: MIT (Copyright (c) 2021-2026 Team Galacticraft) — notice must
  ship with any distributed build; see LICENSE in that repo at the pinned
  commit.

## Reproducing the build

```
git clone https://github.com/TeamGalacticraft/DynamicDimensions.git
cd DynamicDimensions
git checkout cb83d221d3b6688dab267bafe496cf34f349846a
./gradlew :neoforge:publishToMavenLocal
```

This publishes `dev.galacticraft:dynamicdimensions-neoforge:0.10.0` into the
local Maven cache. `build.gradle` here adds `mavenLocal()` and depends on
that coordinate, with a comment marking it dev-only: a CI/release build
needs the same two steps above run first (or a real credentialed pull from
GitHub Packages, if that becomes available), not a silent fallback to
whatever happens to already be in a developer's local cache.

## How it ships

The jar we hand out carries the library inside it, next to Bad Packets, which
the library needs to run. Players install one file on the server and on every
client. CI builds the library from the pinned source above on every run, so no
token is needed.

| Library | Where it comes from | License |
|---|---|---|
| Dynamic Dimensions 0.10.0 | the pinned commit above, built by our CI | MIT |
| Bad Packets 0.8.2 | the author's published file `lol.bai:badpackets:neo-0.8.2` from https://maven2.bai.lol; source at https://github.com/badasintended/badpackets, tag `0.8.2` (`b08c9f3e947c29f35d7e52286f2fc3ae55daf094`) | Apache License 2.0 |

- `build.gradle` lists both under `jarJar`, which copies them in unchanged and
  adds nothing they depend on in turn. If a player also has a separate copy of
  either one installed, the loader picks a single version.
- Credits and license texts are in `META-INF/licenses` inside the jar.
- `scripts/ci/check-jar-contents.py` lists every file in the jar and in both
  libraries on each CI run. It fails on anything else in there, such as another
  jar or native code.
- The restart check in CI runs that same jar from the mods folder with neither
  library installed separately.
- `build/libs` also gets a `-slim` jar without the libraries. It can't start on
  its own and isn't uploaded.

When you move the pin, also check the Bad Packets version that commit's
`gradle.properties` asks for, and update `badpackets_version`, its checksum in
`scripts/ci/check-jar-contents.py`, the notices in
`src/main/resources/META-INF/licenses` and this page.

## Note on a previously-cited build recipe

MINECRAFT-600's comments twice pointed at
`https://github.com/brooswit-minecraft/dynamic-verse/blob/e1a98b07e991127f3a14c7f139375298d6dce6e0/docs/provider-source-reproducibility.md`
as "the known 1.21.1 build recipe". That commit does not exist in
`brooswit-minecraft/dynamic-verse` (checked against a full, unshallowed
clone of the repo's only branch, `minecraft-470-feasibility`, 17 commits
total — no object with that SHA, and no commit at any point introduces a
`docs/provider-source-reproducibility.md`). Flagging this rather than
guessing at a recipe that isn't reachable; the build steps above were
derived directly from DynamicDimensions' own `neoforge/build.gradle.kts`
and verified against the real decompiled Minecraft 1.21.1 source instead.
