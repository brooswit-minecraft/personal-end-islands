# Overworld Nether-floor structures (MINECRAFT-613)

2026-12-07. Follow-up on top of MINECRAFT-606/608/612 in the opt-in
`nether_floor_overworld` preset. Per John's direction (Jira comment 57364 on
MINECRAFT-606, reiterated on this ticket): "scrub out the custom structure we
build for the blaze, and instead let's add all nether structures to the
overworld," "nothing complicate! I just want to enable them in the overworld
to see how everything works." Built from merged `main` at `df8b786`
(MINECRAFT-612 merged).

## What this slice removes

- `NetherFloorRuinHandler.java` -- the MINECRAFT-606 hand-placed Nether-brick
  ruin (5x5 room, blaze spawner, Nether-wart patch), its chunk-event-driven
  placement, and its entry in `PersonalEndIslandsMod`. Nothing else about
  that slice's real-biome work (`NetherFloorBiomeSource`,
  `NetherFloorMobSpawnHandler`, `NetherFloorGlowstoneHandler`,
  `NetherFloorZombificationHandler`) is touched.
- The ruin-specific assertions in
  `gametest/NetherFloorBiomeGameTests.java` (`nether_wart`/`spawner`/
  `nether_bricks` checks tied to the removed handler). The soul-sand/
  glowstone real-generation check and the above-seam negative control are
  kept (renamed, logic otherwise unchanged).

## What this slice adds

Four preset-scoped structure definitions, reusing vanilla's own structure
types, jigsaw pools/templates, loot and spawn rules wherever the vanilla
Java logic allows a JSON-only height adjustment, and a minimal, Javadoc'd
Java override only where it does not:

| Structure | Vanilla type | Adjustment needed | How |
|---|---|---|---|
| Nether fortress | `minecraft:fortress` (hand-coded, no JSON height field at all) | Hardcodes its biome-check/generation point at Y=64 and all pieces into Y=48-70, regardless of biome | New `personalendislands:nether_floor_fortress` structure type (`NetherFloorFortressStructure.java`), reusing `NetherFortressPieces` 100% unmodified, repositioning only the two hardcoded Y constants |
| Bastion remnant | `minecraft:jigsaw` with `start_height` | `start_height` is a plain JSON field (height, not the leak problem below), moved from vanilla's `33` to `-40` | New `personalendislands:nether_floor_bastion_remnant` structure type (`NetherFloorBastionRemnantStructure.java`) -- a thin wrapper composing an internal, unmodified vanilla `JigsawStructure` delegate (that vanilla class is `final`, so composition was used instead of a subclass) |
| Nether fossil | `minecraft:nether_fossil` (hand-coded) | Its `findGenerationPoint` descends toward `chunkGenerator().getSeaLevel()` (63 in this preset, unchanged) and returns empty immediately if the sample is already at/below it -- lowering only the JSON `height` field is not sufficient (confirmed directly; see Jira comment 57567) | New `personalendislands:nether_floor_nether_fossil` structure type (`NetherFloorNetherFossilStructure.java`), reusing `NetherFossilPieces` 100% unmodified, replacing only the hardcoded sea-level floor with a fixed below-seam floor |
| Ruined portal (Nether variant) | `minecraft:ruined_portal`, `placement: in_nether` | `in_nether` hardcodes its Y to the fixed interval 27-100 in Java (`RuinedPortalStructure#findSuitableY`), with no JSON escape hatch -- a *different* enum value had to be chosen, not a new one invented | New `personalendislands:nether_floor_ruined_portal_nether` structure type (`NetherFloorRuinedPortalNetherStructure.java`), a direct subclass of vanilla `RuinedPortalStructure` (not `final`); JSON's own `placement` changed from `in_nether` to the existing vanilla `underground` enum value (still `replace_with_blackstone: true`, so it is still visually the Nether/blackstone-replaced variant, not a generic result -- see "Known limitation" below for why this is not deterministic) |

Each gets its own preset-local `structure_set` (`nether_floor_fortress.json`,
`nether_floor_bastion_remnant.json`, `nether_floor_nether_fossils.json`,
`nether_floor_ruined_portals.json`), each with a distinct `salt` from
vanilla's own equivalents so placement jitter does not collide, but each
otherwise keeping vanilla's own `spacing`/`separation` unchanged (27/4 for
fortress/bastion, 40/15 for ruined_portal, 2/1 for nether_fossil). An
earlier revision tightened the three sparser sets' spacing after a
real-generation GameTest run found zero of the four structures in CI; that
run's real cause turned out to be a GameTest-harness restriction (see
"Known limitation: GameTest disables structures" below), not placement
density, so per John's explicit instruction (Jira comment 57573/57574) that
spacing/separation change was reverted rather than kept as a workaround for
a problem it did not actually fix.

Each `biomes` field reuses vanilla's own existing `#minecraft:has_structure/...`
tags unchanged (these tags are intrinsic to the real vanilla biome registry
entries `NetherFloorBiomeSource` already returns below the seam -- see
MINECRAFT-606's own doc -- so no new biome tag was needed).

No custom placement engine, no new config knobs, and no change to the
default seam config (`NetherFloorBoundaryConfig`, still Y=-64..0) -- per the
explicit "nothing complicated" direction, every adjustment above is either a
single JSON field or a Java class whose only change from vanilla's own
source is which fixed Y value(s) it uses, plus the one dimension gate below.

## Dimension gate: these starts must not run in the real Nether

Review follow-up (Jira comment 57569 / MINECRAFT-598 comment 57570): "verify
the new starts cannot run in the real Nether, it shares the same biomes."
This is a real risk, not a hypothetical -- a vanilla `structure_set`'s
eligibility for a given world has no dimension filter of its own; it is
gated purely by whether the dimension's `BiomeSource` can ever produce a
biome one of its structures' own `biomes` tag matches. Since all four of
these structures reuse vanilla's own real Nether biome tags (so that
`NetherFloorBiomeSource`'s real Nether biomes below the seam are eligible at
all), the real Nether dimension -- which trivially has those same biomes
everywhere -- would, without a gate, also be eligible for all four
`structure_set`s.

Each of the four structure classes
(`NetherFloorFortressStructure`/`NetherFloorBastionRemnantStructure`/
`NetherFloorNetherFossilStructure`/`NetherFloorRuinedPortalNetherStructure`)
therefore checks the chunk generator's own noise-settings identity first in
`findGenerationPoint` -- the same `NoiseBasedChunkGenerator#stable` check
`NetherFloorOverworldPreset#isNetherFloorOverworld` already uses -- and
returns `Optional.empty()` immediately if it is not this preset's own
`personalendislands:nether_floor_overworld` settings. `JigsawStructure` is
`final` (composition, not subclassing, used for bastion remnant);
`RuinedPortalStructure` is not (direct subclass used for the ruined-portal
variant). Vanilla Overworld worlds are unaffected the same way every other
handler in this mod already is unaffected by this check (different noise
settings entirely), and the real Nether/End dimensions in this preset's own
`nether_floor_overworld.json` still point at vanilla's own untouched
settings, unchanged by this ticket.

**Biome-tag enforcement (self-review finding, addressed without a code
change):** a review pass raised that `NetherFloorFortressStructure` and
`NetherFloorNetherFossilStructure` only override `findGenerationPoint`,
not `isValidBiome`, so their JSON `biomes` tags might never actually
constrain where a start lands. Checked directly against vanilla source:
the real entry point every structure generates through is `Structure
#generate`, which is *not* overridden by any of these four classes --
it calls `this.findValidGenerationPoint(context)`, itself `this
.findGenerationPoint(context).filter(stub -> isValidBiome(stub,
context))`. Since `isValidBiome` reads `this.biomes()` (the same JSON
`biomes` field, inherited unmodified from the base `Structure.settings`
on all four classes), the biome-tag filter is applied automatically and
identically to how vanilla's own `NetherFortressStructure`/
`NetherFossilStructure` work -- neither of those override `isValidBiome`
or `findValidGenerationPoint` either, for the same reason. No code change
was needed; the two reviewed classes already enforce their own biome
tags exactly like vanilla's.

## Known limitation: fixed-reference-height checks against a fluctuating seam

Every one of vanilla's own structure-biome checks in this family samples a
single fixed point (Structure#isValidBiome's one call), not a per-column
search the way `NetherFloorOverworldPreset#seamHeight` or the old ruin
handler's own floor scan did. This preset's seam is a *contour* (varies with
X/Z, default range Y=-64..0), so a fixed Y chosen to usually sit below it
will still miss in columns where the local seam happens to dip close to the
world floor. This is a real, reported, out-of-proportion-to-fix limitation
of reusing fixed-reference-height vanilla structures against a fluctuating
seam (Jira comment 57567 confirms this directly for fortress/bastion/nether
fossil), not a bug in this slice -- consistent with the brief's own
instruction to use the smallest preset-local adjustment and report the
specific limit rather than build a new placement framework.

The Nether ruined-portal variant has an *additional* limitation of its own:
vanilla's `underground` placement samples uniformly across a wide Y interval
that is mostly *above* this preset's seam (interpolated between
`minBuildHeight+15` and roughly the local terrain surface height), so only a
fraction of its attempts land below the seam at all. This is a genuinely
probabilistic placement, not a deterministic one -- it can legitimately
fail to generate in a given sample/seed, same as the three structures above.

## Known limitation: GameTestServer disables structure generation entirely

Review follow-up (PR #12 CI run 47873499317; root-caused by both this
session and independently by John, Jira comment 57573): a first attempt at
`realGenerationProducesNetherFloorStructuresBelowSeam` found NONE of the
four structures over a 441-chunk sample. Debug instrumentation showed
`findGenerationPoint` was called exactly zero times -- not "found no
match," never invoked at all. Root cause, confirmed directly in vanilla
source: `net.minecraft.gametest.framework.GameTestServer` hardcodes
`WORLD_OPTIONS = new WorldOptions(0L, false, false)` -- `generateStructures`
is `false` -- and `ChunkStatusTasks#generateStructureStarts` checks exactly
that flag before ever calling `ChunkGenerator#createStructures`. This means
**no structure, vanilla or modded, can ever generate via an ordinary forced
`ChunkStatus.FULL` in this repo's `runGameTestServer` harness** -- a
vanilla, server-wide restriction with no gamerule or per-dimension
override, not something specific to this preset or these four structures.
This is also why no earlier ticket in this repo's history needed to deal
with it: MINECRAFT-613 is the first slice whose own acceptance actually
depends on a real vanilla `Structure` generating.

**Fix**: `realGenerationProducesNetherFloorStructuresBelowSeam` calls
`ChunkGenerator#createStructures` directly on each forced chunk -- the
exact same production method, with the same real arguments
(`RegistryAccess`, `ChunkGeneratorStructureState`, `StructureManager`,
the `ChunkAccess`, `StructureTemplateManager`), that
`ChunkStatusTasks#generateStructureStarts` itself calls, just without that
one flag gate in front of it. This still exercises 100% real production
structure-placement code (biome checks, `findGenerationPoint`, piece
generation) -- it does not reimplement or stub anything, and does not
weaken or bypass any other part of the standard CI gate.

**Follow-up (Jira comment 57578/57579/57582): the createStructures fix
alone did not pick where to look.** Once structures could generate at all,
an added GameTest still needed candidate chunks within whatever area it
forced -- reusing the shared 5x5 `GEN_SAMPLE_RADIUS_CHUNKS` grid found
none, because vanilla's own "random_spread" placement picks only one
pseudo-random candidate chunk per spacing-sized region (27/40 chunks,
unchanged from vanilla), so a 5-chunk-wide sample essentially never
contains that region's own candidate. A wider brute-force grid (confirmed
locally to find all four) cost tens of minutes for this one test; a
follow-up revision instead computed each structure_set's real candidate
chunk directly via vanilla's own public
`RandomSpreadStructurePlacement#getPotentialStructureChunk` (the same
method the engine's own `isStructureChunk` check calls internally), tried
nearest-region-first with an early exit per structure -- and, once
requiring all four individually (not just one, per a separate self-review
finding), that revision verified all four generate on this preset's real
seed-0 world: fortress @ `BlockPos{x=312, y=-42, z=330}`, bastion_remnant @
`BlockPos{x=235, y=-20, z=153}`, nether_fossil @ `BlockPos{x=-49, y=-44,
z=76}`, ruined_portal_nether @ `BlockPos{x=274, y=-46, z=-305}` (full
coordinates and the verified local `runGameTestServer` run are on the Jira
ticket).

**This GameTest was then removed** per John's explicit correction (Jira
comment 57587): any `runGameTestServer`-based check boots a real
Minecraft instance, which this repo's "no-boot checks where practical"
default does not want for an added CI gate here, and the real structure-
generation proof belongs in the one fresh Zippy playtest instead (see
"Playtest route" below, using the exact coordinates already found above).
No functional/production code changed as a result of this removal -- only
the now-deleted GameTest and its `ringOffsets` helper.

## Testing

`gametest/NetherFloorBiomeGameTests.java`:

- `realGenerationProducesSoulSandAndGlowstoneBelowSeam` (renamed from the
  MINECRAFT-606 ruin-era name; ruin-specific assertions dropped, soul-sand/
  glowstone assertions unchanged).
- `realGenerationNeverProducesGlowstoneOrNetherStructuresAboveSeam` (renamed;
  same negative-control logic, now also covers the real fortress's own
  spawner/Nether-wart pieces rather than the removed ruin's).

No GameTest asserts real generation of the four new structures (see
"Known limitation: GameTestServer disables structure generation entirely"
above for why, and why that path was tried and then removed) -- that
evidence is the fresh Zippy playtest below instead.

Built and verified with `./gradlew build -Pdynamicdimensions_version=0.10.0+cb83d221-dirty`
(compile + unit tests: BUILD SUCCESSFUL) on this exact head.

## Playtest route

See the Jira ticket comment for the exact world seed and verified X/Y/Z (or
nearby-search) coordinates for one generated example of each of the four
structures, captured from an actual `runGameTestServer` run in this
environment -- same methodology MINECRAFT-606's own doc used for the former
ruin.
