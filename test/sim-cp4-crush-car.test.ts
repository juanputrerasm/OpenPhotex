/*
  Vehicles that crush by their model's MCRU record (Community Patch 4 beta 0.56): the record's reader, the car made of it,
  its joined sides and the roof that comes down to the tires. Each test checks one rule read from the executable (its
  author published no source code).
*/
import test from "node:test";
import assert from "node:assert/strict";
import { cp4Sim as C, mtm2Sim as S, parseBin } from "../src/index.ts";

type T3 = [number, number, number];
const near = (a: number, b: number, e = 1e-9) => assert.ok(Math.abs(a - b) <= e, `${a} is not ${b}`);

const MPHY = [1, 2, 0, 0, 0, 65536, 32, 0x5948504d];
const VERTICES = [0, 0, 0, 512, 0, 0, 0, 1024, 0];
/** MRGL_MAGNIFY, three vertices, MRGL_EOL, then what is appended. */
function bin(tail: number[], { count = 3 } = {}): Uint8Array {
  const words = [20, 65536, 2, 0, count, ...VERTICES, 0, ...tail];
  const out = new DataView(new ArrayBuffer(words.length * 4));
  words.forEach((w, i) => out.setInt32(i * 4, w, true));
  return new Uint8Array(out.buffer);
}
/** The record: version, an unread word, the height, four unread words, the count, the vertices, size, tag, 0. */
const mcru = ({ version = 1, count = 3, size = 32 + 48 + 12, end = 0 } = {}) =>
  [version, 0, 256, 0, 0, 0, 0, count, 1, 2, 3, 99, 512, 0, 4, 99, 0, 300, 5, 99, size, 0x5552434d, end];

test("the MCRU record of a .BIN, alone and before an MPHY record", () => {
  const crush = { sink: 256, vertices: Int32Array.from([1, 2, 3, 512, 0, 4, 0, 300, 5]) };
  assert.deepEqual(parseBin(bin(mcru())).crush, crush);
  const both = parseBin(bin([...mcru(), ...MPHY]));
  assert.deepEqual(both.crush, crush);
  assert.equal(both.physics?.spin, 1);
  assert.equal(parseBin(bin([])).crush, null);
  assert.equal(parseBin(bin(MPHY)).crush, null);
});

test("an MCRU record that does not fit its model is passed over", () => {
  assert.equal(parseBin(bin(mcru({ version: 0 }))).crush, null);
  assert.equal(parseBin(bin(mcru({ count: 4 }))).crush, null);
  assert.equal(parseBin(bin(mcru({ count: 2 }))).crush, null);
  assert.equal(parseBin(bin(mcru({ size: 88 }))).crush, null);
  assert.equal(parseBin(bin(mcru({ size: 4000 }))).crush, null);
  assert.equal(parseBin(bin(mcru({ end: 7 }))).crush, null);
  assert.equal(parseBin(bin(mcru().slice(0, -1))).crush, null);
});

const BOUNDS = { min: [-3, 0, -8], max: [3, 5, 8] };
const car = (x = 500, z = 500, { sink = 2, psi = 0, y = 100, bounds = BOUNDS } = {}) =>
  C.createCrushCar({ positionFt: [x, y, z], theta: 0, phi: 0, psi }, bounds, sink);

test("a crush car: the whole box as its cab, the footprint up to a little under the record's height as its body", () => {
  const c = car();
  assert.deepEqual(c.cab, { a: 3, b: 8, bottom: -2.5, top: 2.5, height: 5 });
  assert.deepEqual(c.body, { a: 3, b: 8, bottom: -0.875, top: 0.875, height: 1.75 });
  assert.deepEqual([c.pos, c.pos2], [[500, 100.875, 500], [500, 102.5, 500]]);
  near(c.radius, Math.sqrt(36 + 25 + 256));
  // A height under a tenth of the car, or none, is a tenth; one over it is all of it.
  near(car(500, 500, { sink: -4 }).body.height, 0.25);
  near(car(500, 500, { sink: 90 }).body.height, 4.75);
  // A model off its origin stands where it is drawn, turned with its box.
  const off = car(500, 500, { psi: Math.PI / 2, bounds: { min: [1, 0, -8], max: [7, 5, 8] } });
  const m = off.matrix;
  near(off.pos2[0], 500 + 4 * m[0]);
  near(off.pos2[2], 500 + 4 * m[6]);
});

test("cars parked side by side are joined along the sides that face each other", () => {
  const LEFT = 1, RIGHT = 2, FRONT = 16, BACK = 32;
  const row = [car(500), car(508), car(516)];
  C.joinCrushCars(row);
  assert.deepEqual(row.map((c) => c.joined), [RIGHT, LEFT | RIGHT, LEFT]);
  const line = [car(500, 500), car(500, 517)];
  C.joinCrushCars(line);
  assert.deepEqual(line.map((c) => c.joined), [FRONT, BACK]);
  const none = (...cars: S.SimTopCrush[]) => { C.joinCrushCars(cars); assert.deepEqual(cars.map((c) => c.joined), cars.map(() => 0)); };
  none(car(500), car(510.5)); // 4.5 ft between them
  none(car(500, 500), car(508, 509)); // under half of the side
  none(car(500), car(508, 500, { psi: 0.1 }));
  none(car(500), car(508, 500, { y: 103 }));
  // Over the edge of the world.
  const edge = [car(8190), car(6)];
  C.joinCrushCars(edge);
  assert.deepEqual(edge.map((c) => c.joined), [RIGHT, LEFT]);
});

test("a solid vehicle box joins a car's side when it covers it", () => {
  const box = (x: number, size: T3) => S.createBox([x, 100 + size[1] / 2, 500], size);
  const joined = (b: S.SimBox) => { const c = car(); C.joinCrushCars([c], [b]); return c.joined; };
  assert.equal(joined(box(508, [6, 5, 16])), 2);
  assert.equal(joined(box(508, [6, 5, 12])), 0);
  assert.equal(joined(box(511, [6, 5, 16])), 0);
});

/** A truck standing still with its four tires' bottoms at `y`. */
function standing(y: number, x = 500): C.CrushTruck {
  const params = S.createTruckParams({ scrapePoints: [] }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState([x, 0, 500], 0, S.GEAR.NEUTRAL, params);
  state.tires.forEach((t, i) => { t.hub = [i % 2 ? 2 : -2, 0, i < 2 ? 5 : -5]; });
  state.pos[1] = y + params.tireRadiusFt;
  return { state, params };
}

test("the roof comes down to the tires in it, a tick at a time, and stops over the body", () => {
  const c = car();
  assert.equal(C.seatOnCrushCar(c, [standing(104.9)]), false, "0.1 ft in: left as it is");
  assert.equal(C.seatOnCrushCar(c, [standing(104)]), true);
  near(c.cab.top, 2.5 - 0.8 * 0.8);
  near(c.crush, 0.64 / 5);
  for (let k = 0; k < 60; k++) C.seatOnCrushCar(c, [standing(103)]);
  near(c.cab.top, 0.7, 1e-6);
  for (let k = 0; k < 60; k++) C.seatOnCrushCar(c, [standing(101)]);
  // The body's top is at 101.75 ft, the stop a quarter foot over it.
  near(c.cab.top + c.pos2[1], 102);
  assert.equal(C.seatOnCrushCar(car(), [standing(104, 520)]), false, "beside the car");
});

test("a tire coming over from a joined car holds the roof to a foot over its bottom", () => {
  const low = () => { const t = standing(101.2); t.params = { ...t.params, tireRadiusFt: 2 }; t.state.pos[1] = 103.2; return t; };
  const alone = car();
  assert.equal(C.seatOnCrushCar(alone, [low()]), false);
  const c = car();
  c.joined = 2;
  assert.equal(C.seatOnCrushCar(c, [low()]), true);
  near(c.cab.top + c.pos2[1], 102.2);
});

test("a joined side is not met; the same side of a car alone is", () => {
  const hit = (joined: number) => {
    const params = S.createTruckParams({ scrapePoints: [[0, 0, 0]] }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    // Going left at 60 ft/s, its middle half a foot inside the car's right side.
    const s = S.createTruckState([502.5, 101, 500], 0, S.GEAR.NEUTRAL, params);
    s.tires.forEach((t) => { t.hub[1] = 50; });
    s.depths.fill(-9999);
    s.bvel[0] = -60;
    const c = car();
    c.joined = joined;
    S.collideTruckTopCrush(c, s, params, { groundNormal: () => [0, 1, 0], dt: 1 / 60, edges: S.createEdgeState() });
    return s.depths[0];
  };
  near(hit(0), 0.5);
  assert.equal(hit(2), -9999);
});
