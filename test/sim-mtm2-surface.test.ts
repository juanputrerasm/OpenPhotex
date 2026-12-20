/*
  MTM2 ground surfaces and water (OpenMTM2 docs/MTM2_PHYSICS.md §2.3, §2.4), hand-computed.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { createTerrain } from "../src/sim/mtm2/world/terrain.ts";
import {
  createGroundBoxTops, createSurfaceMap, cutFactor, groundBoxWordAt, surfaceDragDensity, surfaceMu, surfaceSinkFt, surfaceType,
  terrainSurfaceValue, textureTypeValues, tireMu,
} from "../src/sim/mtm2/world/surface.ts";
import { fixedSin, waterLevelFt } from "../src/sim/mtm2/world/water.ts";
import { WEATHER } from "../src/sim/mtm2/constants.ts";

const near = (a: number, b: number, eps = 1e-9) => assert.ok(Math.abs(a - b) <= eps, `${a} != ${b}`);

test("texture types: matched by name, last entry wins, unmatched 0, empty TTY all dirt", () => {
  const names = ["GRASS", "road", "MUD", "road"];
  const values = textureTypeValues(names, [
    { name: "ROAD", value: 100 }, { name: "GRASS", value: 600 }, { name: "ROAD", value: 112 },
    { name: "NOTHERE", value: 900 },
  ]);
  // The second "road" is never matched: entries attach to the first texture of a name.
  assert.deepEqual([...values], [600, 112, 0, 0]);
  assert.deepEqual([...textureTypeValues(names, [])], [200, 200, 200, 200]);
});

function level(heightStep: number, clrWord: number) {
  const terrain = createTerrain(new Uint8Array(65536).fill(heightStep));
  const clr = new Uint16Array(65536).fill(clrWord);
  return { terrain, clr };
}

test("terrain surface: the cell's CLR texture, then water at or below the level", () => {
  const { terrain, clr } = level(5, 0xc001); // 10 ft; texture 1, rotation bits set
  clr[3 * 256 + 7] = 2;
  const map = createSurfaceMap(clr, new Int32Array([100, 712, 300]));
  assert.equal(terrainSurfaceValue(terrain, map, 1, 1, null), 712);
  assert.equal(terrainSurfaceValue(terrain, map, 7 * 32 + 1, 3 * 32 + 1, null), 300);
  assert.equal(terrainSurfaceValue(terrain, map, 1, 1, 9.5), 712);
  assert.equal(terrainSurfaceValue(terrain, map, 1, 1, 10), 1300);
  assert.equal(terrainSurfaceValue(terrain, map, 1, 1, 12, true), 800);
  // Ground at exactly 0 ft is Default (0x502210 returns 3; 0x503060 reads past its table), with water over it or not,
  // whatever its texture: TD's River Run's river bed under a 1 ft level drags nothing in the game.
  const flat = level(0, 1);
  const flatMap = createSurfaceMap(flat.clr, new Int32Array([0, 200]));
  assert.equal(terrainSurfaceValue(flat.terrain, flatMap, 5, 5, null), 0);
  assert.equal(terrainSurfaceValue(flat.terrain, flatMap, 5, 5, 1), 0);
  // In Snow the ground is raised to the level first: no longer 0, it is ice.
  assert.equal(terrainSurfaceValue(flat.terrain, flatMap, 5, 5, 1, true), 800);
  // Off the flat bed, between a corner at 0 and one at 2 ft, ground under the level is deep water.
  const bank = createTerrain(new Uint8Array(65536).fill(0).map((_, i) => (i % 256 === 11 ? 1 : 0)));
  assert.equal(terrainSurfaceValue(bank, flatMap, 10 * 32 + 16, 5, 1), 1300);
  // A texture past the table reads 0.
  const far = level(5, 40);
  assert.equal(terrainSurfaceValue(far.terrain, createSurfaceMap(far.clr, new Int32Array(2)), 5, 5, null), 0);
});

test("type, sink depth, mu, drag density", () => {
  assert.equal(surfaceType(712), 7);
  near(surfaceSinkFt(712), 1);
  near(surfaceSinkFt(406), 0.5);
  const mu = [1, 1, 0.9, 0.4, 0.4, 0.7, 0.7, 0.6, 0.2, 0.3, 0.8, 0.8, 0.6, 0.4, 1, 1];
  mu.forEach((m, type) => assert.equal(surfaceMu(type), m, `type ${type}`));
  assert.equal(surfaceDragDensity(3), 0.15);
  assert.equal(surfaceDragDensity(13), 0.15);
  assert.equal(surfaceDragDensity(4), 0.002377);
});

test("tire mu = cut factor x 1.75 x mu x weather, for every type", () => {
  const cuts: [number, number, number][] = [
    [1, 1, 1], [1, 0.9, 0.8], [0.9, 1, 0.9], [0.8, 0.9, 1], [0.8, 0.9, 1], [0.8, 0.9, 1], [0.9, 1, 0.9],
    [0.8, 0.9, 1], [0.6, 0.8, 1], [0.6, 0.8, 1], [0.9, 1, 0.9], [0.9, 1, 0.9], [0.8, 0.9, 1], [1, 1, 1],
  ];
  cuts.forEach((row, type) => row.forEach((f, cut) => {
    assert.equal(cutFactor(type, cut), f);
    near(tireMu(type, cut, WEATHER.CLEAR), f * 1.75 * surfaceMu(type));
  }));
  near(tireMu(1, 0, WEATHER.RAIN), 1.75 * 0.8);
  near(tireMu(8, 2, WEATHER.SNOW), 1.75 * 0.2 * 0.6);
  near(tireMu(2, 1, WEATHER.CLEAR, 2), 2 * 0.9);
});

test("the game's fixed-point sine", () => {
  assert.equal(fixedSin(0), 0);
  assert.equal(fixedSin(0x4000), 65536);
  assert.equal(fixedSin(0xc000), -65536);
  assert.equal(fixedSin(0x100), Math.trunc(Math.sin(0.02454369260546875) * 65536));
  // Halfway between table entries 0 and 1.
  assert.equal(fixedSin(0x80), Math.trunc(Math.trunc(Math.sin(0.02454369260546875) * 65536) / 2));
});

test("water level: the LVL value is half feet; it bobs 0.25 ft over 8 s, still in snow, none at 0", () => {
  assert.equal(waterLevelFt(0, 3), null);
  assert.equal(waterLevelFt(null), null);
  near(waterLevelFt(135, 0)!, 67.5);
  near(waterLevelFt(135, 2)!, 67.75);
  near(waterLevelFt(135, 4)!, 67.5);
  near(waterLevelFt(135, 6)!, 67.25);
  near(waterLevelFt(135, 8)!, 67.5);
  near(waterLevelFt(135, 6, true)!, 67.5);
  // Between peaks the wave is truncated to 1/256 ft.
  const l = waterLevelFt(135, 1)!;
  near(l * 256, Math.round(l * 256));
  near(l, 67.5 + 0.25 * Math.SQRT1_2, 1 / 128);
});

// MONSTER.EXE 0x502210: a cell's ground box is the point's where its bottom is below the point (a box overhead, a bridge
// over water, is not), and on a cell's exact west or south edge the neighbour across it with the higher top is taken.
test("a ground box is the point's where its bottom is below it", () => {
  // 2 x 2 cells: cell 0 a box 200..220 ft (texture word 1), cell 1 a box 0..4 ft (word 2), the rest none.
  const cl0 = new Uint8Array(4 * 12);
  cl0[8] = 1;
  cl0[12 + 8] = 2;
  const boxes = createGroundBoxTops([100, 0, 0, 0], [110, 2, 0, 0], cl0, 2, 0, 2)!;
  assert.equal(groundBoxWordAt(boxes, 1, 230, 1), 1, "on top");
  assert.equal(groundBoxWordAt(boxes, 1, 210, 1), 1, "inside");
  assert.equal(groundBoxWordAt(boxes, 1, 21, 1), null, "under it");
  assert.equal(groundBoxWordAt(boxes, 33, 21, 1), 2, "over a box below the ground");
  assert.equal(groundBoxWordAt(boxes, 1, 230, 33), null, "no box");
  assert.equal(groundBoxWordAt(boxes, 32, 230, 1), 1, "on the edge, the higher neighbour");
  assert.equal(createGroundBoxTops([0, 0, 0, 0], [0, 0, 0, 0], null, 2), null);
});
