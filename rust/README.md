# OpenPhotex for Rust

A Rust port of OpenPhotex. The TypeScript library at the root of this repository is canonical. This workspace
follows it and is checked against it.

| Crate | Ports |
|---|---|
| `openphotex` | the formats (`src/` except `src/sim/`) |
| `openphotex-sim` | the simulations (`src/sim/`) |

## Fixtures

`scripts/rust-fixtures.mjs` runs the built TypeScript library and writes what it decodes as JSON. Each format group
is a plugin in `scripts/rust-fixtures/<group>.mjs`. Fixtures are not committed: regenerate them before testing.

```sh
npm run build
node scripts/rust-fixtures.mjs                 # synthetic cases only (no game data needed)
node scripts/rust-fixtures.mjs --games         # plus every file under $OPENPHOTEX_GAMES (default ~/games); about 1 GB
node scripts/rust-fixtures.mjs --games --group texture,level
cd rust && cargo test                          # test builds are optimized; the full run takes about 90 s
```

Integers, text, written bytes and error codes must match the TypeScript exactly. Floats agree within 1e-5
relative or 1e-6 absolute (`tests/common`): the port follows the game's behaviour, not JavaScript's floating point
bit for bit. `src/js.rs` holds the JavaScript rules that text formats need to read and write the same values
(`parseFloat`, `Number()`, `String(n)`, `toFixed`).

## Status

Phase 1 (the formats OpenMetalCrush needs) is ported: about 15,900 lines.

| Group | Ports (`src/`) | Checked against |
|---|---|---|
| pod | `pod/` parse, paths, lookup, POD1 writer | all 244 archives under ~/games (POD1, POD2, EPD) with payload hashes; the TS writer's bytes |
| texture | `texture/` act, raw, tiff, sky, bundled palettes, palette ranking, encode; `mtm/level-palette` | 60,575 palettes, 16,436 RAW, 1,653 TIF, 806 OPA, encode and fog maps, palette choice |
| media | `model/` bin, coll-soup; `truck/` common, mtm-trk, cpr-car; `audio/` probe, mod; `video/smk` | 2,890 models, 374 TRK/CAR, 4,651 sounds, 47 MOD songs rendered, all 80 Smacker films decoded |
| level | `mtm/` sit, heights, txv, srf; `terrain/` height, spline; `texture/` png, inflate | 272 SIT, 454 LVL, 7,393 SRF, 10,239 PNG, every heights format, the converters' v6 tracks |
| scenery | `mtm/` wtr, wfl, veg, loc, sun, cpt, cockpit, sound; `terrain/ground-boxes`; `tv/ani` (.ANI animated textures, with `toDataLines` from `tv/coords`) | 9,676 game fixtures, writers round-tripped; all 459 .ANI entries under ~/games (37 distinct, CP4 sandbox FOGTEST.ANI included) and 59 synthetic .ANI cases |
| tv | `tv/` lvl, def, nav, hb-nav, coords (the TV/F3 and Hellbender placement scales) | 356 .LVL (every game's, TV, Fury3 and Hellbender included), 215 .DEF with `defPlacementToEditor` of every placement on both scales, 95 .NAV through both readers (all 441 of Hellbender's points), 94 synthetic cases: header slots, display names, the 14- and 25-line records, short records, placement and count refusals, every nav type, label and terminator checks |
| saves | `mtm/` trn, series, ghost, cpx, replay, saved-game, player-pro, high-scores | 164 synthetic cases from the TS writers, Traxx's .CPX files byte for byte, stock tournaments |
| evo | `evo/` parts, trk; `truck/manifest`; `cpr/garage` | 271 Evo TRK (and the 133 MTM/CPR manifests they refuse), 404 manifests detected and parsed, Evo 2's PARTS.TXT, the 4 distinct CPR .GAR files read and rewritten, 33 synthetic cases |
| falls (`openphotex-sim`) | `sim/cp4/` falls, fall-sheet, fall-droplets: CP4's waterfall build | both .WFL tracks under ~/games (Fila's 0.53 sandbox, the v6 CRAZY4X) built on their terrain and lakes, 67 synthetic cases: the reader's statuses, record checks, refusals, budget, shortening, flow tubes, ribbons, streams, mist, sound, droplets; vertices within the float tolerance, indices exact |

Not yet: `mtm/write`, the POD2 writer and audit trail, and the rest of the other games' folders (`cpr/` cmd, road,
track; `evo/` beyond parts and trk; `tv/` beyond ani, lvl, def, nav, hb-nav and coords, `fly/`, `nocturne/`), which come with OpenMetalCrush's phase 7.
