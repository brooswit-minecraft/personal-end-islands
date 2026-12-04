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

## Open question for the team

Pick one, since vendoring a locally-built jar is not something this task
can decide unilaterally:
1. Grant a `read:packages`-scoped GitHub token for the `teamgalacticraft`
   org so CI/release builds can pull the real published artifact, or
2. Accept building from the pinned public source (as above) as the
   permanent approach, and add the two-step build as an explicit CI step
   rather than relying on a developer's local Maven cache.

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
