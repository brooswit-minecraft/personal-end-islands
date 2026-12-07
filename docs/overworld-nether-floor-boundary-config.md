# Configurable Nether boundary + sealed bedrock floor (MINECRAFT-612)

Two independent fixes to the opt-in `nether_floor_overworld` preset
(MINECRAFT-601/606/608/609/611), both scoped to that preset only: regular
Overworld worlds, the real Nether/End, personal End islands, and portal
routing (`PlayerEventHandler`, still a fixed Y=0 split) are unaffected.

## 1. Configurable seam-fluctuation bounds

John: "nether fluctuation height should be configurable, but the height
should by default go between -64 and 0."

MINECRAFT-608 introduced a seam that bows smoothly with X/Z instead of
sitting at a flat Y=0, but hard-coded the swing to a fixed +/-6 blocks
around Y=0. This slice replaces that fixed amplitude with two server
config values:

- `netherFloorLowerY` (default **-64**, this preset's own world floor)
- `netherFloorUpperY` (default **0**, the original Y=0 midpoint)

(`NetherFloorBoundaryConfig`, a `SERVER`-type `ModConfigSpec` -- per-world,
like the sibling Dynamic Terrain mod's own worldgen config.) The seam at
any column now linearly interpolates between these bounds as
`minecraft:overworld/continents` swings across its full [-1, 1] range:
`continentalness == -1` → `lowerY`, `+1` → `upperY`, `0` → their midpoint
(`NetherFloorOverworldPreset#seamHeightFromContinentalness`). Each config
value is independently clamped to this preset's own world Y limits (-64 to
320, matching `nether_floor_overworld.json`'s `noise.min_y`/`height`) by
the `ModConfigSpec` range itself; the remaining requirement -- `lowerY`
strictly less than `upperY` -- can't be expressed as a single-field range,
so `NetherFloorBoundaryConfig#currentBounds()` checks it explicitly
(`NetherFloorOverworldPreset#isValidBoundary`) and falls back to the
documented defaults, logging a warning once, rather than ever handing an
inverted or degenerate range to terrain generation.

**When it takes effect:** this is a per-world `SERVER` config, loaded with
that world's save (not the global/common config), and read live by every
seam-relative system in this mod -- it is not baked into the world at
creation time. Changing it on an existing world changes the seam for
newly-generated chunks going forward; chunks already generated keep
whatever shape/biomes/materials they already have (ordinary Minecraft
chunk-generation behavior -- this mod does not rewrite existing chunks on
a config change, consistent with the "no blanket existing-world rewrites"
constraint everywhere else in this preset).

**Every seam-relative system tracks the same bounds, not just biome
selection:**

- Terrain shape: `nether_floor_overworld.json`'s
  `noise_router.final_density.input` no longer bakes a literal `-6.0`
  multiplier; it now invokes a registered custom density function,
  `personalendislands:nether_floor_seam_gate`
  (`NetherFloorSeamGateDensityFunction`, registered via `ModDensityFunctions`),
  which reads the same live config at generation time.
- Biome selection: `NetherFloorBiomeSource#isBelowSeam` reads the same
  config and passes it explicitly into the same pure formula.
- Mob spawns, glowstone, the Nether-brick ruin, zombification: all already
  called `NetherFloorOverworldPreset#seamHeight`/`#isActiveBelowZero`,
  which now read the config internally -- no call-site changes needed.

The pure arithmetic itself
(`NetherFloorOverworldPreset#seamHeightFromContinentalness`,
`#isBelowSeamGivenContinentalness`, `#isValidBoundary`) takes bounds as
explicit parameters rather than reading the config directly, so it stays
loadable with zero engine/registry bootstrap -- see
`NetherFloorSeamArithmeticTest`, which covers defaults, valid nondefault
bounds, invalid (inverted/non-finite) bounds, deterministic variation, and
bound-clamping priority over out-of-range continentalness samples, all
without booting Minecraft.

## 2. Sealed bedrock floor

John: "you gotta make sure the very bottom is covered with bedrock. i
found big holes out of the bottom to the void."

`nether_floor_overworld.json`'s `surface_rule` already has an
unconditional vanilla-Nether-style bedrock-floor rule (a
`vertical_gradient` whose bottom layer, `above_bottom: 0`, is always
bedrock whenever a surface rule actually runs there). The holes come from
columns where it never runs at all: surface rules only replace material on
blocks the density function already decided to make solid. Wherever a
cave, lava pocket, or aquifer carves all the way down to the world floor
(entirely plausible with this preset's Nether-style terrain below the
seam), that bottom layer is left as whatever the carver/fluid left it --
air or lava -- never bedrock.

`NetherFloorBedrockFloorHandler` is the guaranteed, unconditional seal
surface rules can't provide: on a freshly-generated chunk
(`ChunkEvent.Load#isNewChunk()`, deferred to the next level tick for the
same chunk-loading-deadlock reason `NetherFloorGlowstoneHandler` and
`NetherFloorRuinHandler` already defer), it forces every one of that
chunk's 16x16 columns to bedrock at `level.getMinBuildHeight()` --
independent of what carving, aquifers or lava left there. No special
chunk-seam handling is needed: every world column belongs to exactly one
chunk, so sealing each chunk's own columns in full already seals every
seam between neighbors.

**Fresh chunks only, deliberately not retried on later loads** -- the same
accepted trade-off `NetherFloorRuinHandler` already documents: gating
strictly on `isNewChunk()` guarantees this never retroactively rewrites a
chunk a player already generated and explored under an older build (the
"no blanket existing-world rewrites" constraint), at the cost of a queued
seal being lost (not retried) if the server stops before its one-per-tick
turn. A durable "not yet sealed" attachment (the pattern
`NetherFloorGlowstoneHandler` uses for retry-safety) was considered and
rejected specifically because it re-checks on every load regardless of
`isNewChunk()` -- which would also retrofit the seal onto chunks generated
by a pre-MINECRAFT-612 build of this mod.

## Manual verification (fresh Zippy sandbox, one pass)

Per the ticket's test plan -- not a GameTest, not part of normal CI:

1. Confirm the seam actually varies with X/Z under the new default bounds
   (not flat), using `netherFloorLowerY`/`netherFloorUpperY` defaults.
2. Confirm a continuous bottom (no visible void holes) across several
   chunks, including at least one cave/lava crossing near the world floor.
3. Confirm the bedrock seal is fresh-chunks-only: a chunk generated before
   this change (or before revisiting with an older build) is not
   retroactively resealed just by reloading it.
