# Warped/Crimson forest floors and giant fungi (MINECRAFT-611)

2026-12-06. Fourth slice on top of MINECRAFT-601/605/606/608/609: below the
seam in the opt-in `nether_floor_overworld` preset, Warped Forest and
Crimson Forest cave floors now generate real Warped/Crimson nylium (and
their wart-block variant) instead of plain netherrack, so vanilla's own
per-biome decoration features -- already active since MINECRAFT-606 made
the biomes real vanilla Nether biomes -- can place small vegetation and
naturally generated giant fungi on top of it. Built against `main` at
`07eac77` (MINECRAFT-609 merged).

## What this slice adds

`nether_floor_overworld.json`'s `surface_rule` gains one new top-level
sequence entry, inserted before the existing generic
`biome_is: [nether_wastes, soul_sand_valley, crimson_forest, warped_forest,
basalt_deltas] -> netherrack` catch-all (so it is tried first and the
catch-all remains the fallback for every other position, exactly
preserving the other four floors). The new entry:

- Gates on `ON_FLOOR` (`stone_depth`, `surface_type: floor`), matching the
  exposed cave-floor surface position only -- deep stone is untouched.
- Branches on `biome_is: [warped_forest]` / `biome_is: [crimson_forest]`.
- Reuses vanilla's own `SurfaceRuleData#nether()` thresholds verbatim:
  nylium is suppressed where `netherrack` noise &gt;= 0.54 (same as vanilla),
  and the wart-block variant (`warped_wart_block` / `nether_wart_block`)
  is used instead of plain nylium where `nether_wart` noise &gt;= 1.17 (same
  as vanilla).

## The Y=31 gate: not copied as-is

Vanilla's own nylium rule additionally gates on `yBlockCheck(absolute(31))`
-- i.e. `blockY >= 31`. That is calibrated for vanilla Nether's 0..127
height range (excluding only the ~24% of the dimension nearest its bedrock
floor). This preset's below-seam cave sits near Y=0 (the seam contour is
`NetherFloorOverworldPreset.SEAM_AMPLITUDE_BLOCKS` = +/-6) in a `min_y:
-64, height: 384` world, so `blockY >= 31` would almost never be true for
any below-seam position -- copying it verbatim would silently disable
nylium everywhere relevant.

Instead, this preset gates on `y_above` with an `above_bottom: 16` anchor
(16 blocks above this preset's own -64 world floor, i.e. `blockY >= -48`),
preserving the same intent (exclude only a band near this generator's own
world-bottom) in a form relative to this generator's own build height
rather than a borrowed absolute value tuned for a different height range.
`NetherFloorNyliumSurfaceRuleTest#nyliumGateIsOnFloorNotVanillasInapplicableAbsoluteYThirtyOne`
asserts the literal `"absolute": 31` string is absent from the shipped
JSON, specifically to catch a future accidental copy-paste of the
inapplicable vanilla gate.

## What this slice does NOT touch

- `NetherFloorBiomeSource`, `noise_router.final_density`, and every other
  part of `surface_rule` (the generic catch-all's biome list, the
  bedrock/soul-sand/gravel layering) are unchanged -- other floors, the
  contour, and biome classification are untouched.
- No giant-fungus/vegetation feature code is added. Vanilla's own
  `warped_forest`/`crimson_forest` biome generation settings (already live
  since MINECRAFT-606 made these real vanilla biomes) already carry the
  features that place small vegetation and giant fungi conditioned on
  nylium being present beneath them; this slice only needed to make that
  precondition true on the floor.
- No new `@GameTest`/game-boot diagnostics or CI gates. Real-world
  evidence (natural matching floor, stems and canopy at the ticket's
  Warped/Crimson checkpoints, with Basalt as a negative control) is Tayne's
  seed-0 Zippy sandbox preview, per the ticket's own handoff plan.

## Testing

`NetherFloorNyliumSurfaceRuleTest` (new, "no-boot" -- plain JUnit reading
the shipped JSON as text off the test classpath, no server/registry/
modlauncher bootstrap) confirms: nylium/wart-block placement exists for
both biomes, gated on vanilla's own real noise thresholds; the ON_FLOOR
gate is present; the inapplicable absolute Y=31 gate was not copied; the
new branch is ordered before the unconditional netherrack catch-all (so it
is actually reachable); and the other four floors' biome list is
unchanged.
