/*
  Accurate Hit Spin (`Mtm2Rules.hitSpin`), Community Patch 4 beta 0.56's option, and the prop's own centre of gravity
  from its model's MPHY record. Each test checks one rule read from the executable (its author published no source code).
*/
import test from "node:test";
import assert from "node:assert/strict";
import { cp4Sim as C, mtm2Sim as S, parseBin } from "../src/index.ts";

type T3 = [number, number, number];
const HIT: S.Mtm2Rules = { ...S.MTM2_RULES, hitSpin: true };
const DT = 1 / 25;
const ground = (rules: S.Mtm2Rules) => S.createTerrainGround(S.createTerrain(new Uint8Array(65536).fill(50)), null, 0, null, rules);
const cross = (a: T3, b: T3): T3 => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const near = (a: number, b: number, e = 1e-6) => assert.ok(Math.abs(a - b) <= e, `${a} is not ${b}`);

function truck(speed = 0) {
  const points: T3[] = [];
  for (const z of [9.2, -9.2]) for (const x of [-3.67, 3.67]) for (const y of [0, 2.56, -1]) points.push([x, y, z]);
  const params = S.createTruckParams({ scrapePoints: points }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState([1000, 104, 1000], 0, S.GEAR.FIRST, params);
  state.bvel[2] = speed;
  return { params, state };
}

/** A 4 ft crate in front of the truck, and its push of `f` at `at` (the crate's axes). */
function pushed(at: T3, f: T3, { speed = 0, point = null as S.MassPoint | null } = {}) {
  const { params, state } = truck(speed);
  const box = S.createBox([1000, 104, 1012], [4, 4, 4], 10);
  box.massPoint = point;
  const pair = {
    pushable: true, touch: { hit: null }, mEff: 10,
    box: { f: [...f] as T3, m: cross(at, f) }, truck: { f: [-f[0], -f[1], -f[2]] as T3, m: [0, 0, 0] as T3 },
  };
  C.shareHitSpin(state, params, box, pair, DT);
  return { pair, box };
}

test("a push through the centre is not shared, one off it is", () => {
  assert.deepEqual(pushed([0, 0, -2], [0, 0, 1000]).pair.box.f, [0, 0, 1000]);
  // Over or under the centre tips it, which is no turn about the vertical.
  assert.deepEqual(pushed([0, 1.5, -2], [0, 0, 1000]).pair.box.f, [0, 0, 1000]);
  // 2 ft to the side: 1 / (1 + m x² / I), I = m (4² + 4²) / 12.
  const { pair } = pushed([2, 0, -2], [0, 0, 1000]);
  const share = 1 / (1 + 4 / (32 / 12));
  near(pair.box.f[2], 1000 * share);
  near(pair.box.m[1], -2000 * share);
  near(pair.truck.f[2], -1000 * share);
});

test("a fast truck gives a prop less of a kick", () => {
  // 100 ft/s along the push: (100 - 58.7) * 0.4 off the 100 ft/s this push gives.
  const kick = (100 * 10) / DT;
  near(pushed([0, 0, -2], [0, 0, kick], { speed: 100 }).pair.box.f[2], kick * (1 - (41.3 * 0.4) / 100), 1e-3);
  assert.equal(pushed([0, 0, -2], [0, 0, kick], { speed: 58 }).pair.box.f[2], kick);
  assert.equal(pushed([0, 0, -2], [0, 0, 100], { speed: 100 }).pair.box.f[2], 0);
});

test("a prop with its own centre of gravity is pushed at it when the truck's front reaches it", () => {
  // The weight is 1.5 ft to the right, inside the truck's front: the push goes through it and turns nothing.
  const { pair, box } = pushed([0, 0, -2], [0, 0, 1000], { point: { at: [1.5, 0, 0], spin: 1 } });
  assert.equal(box.cogOn, true);
  near(pair.box.m[1], -1500);
  near(pair.box.f[2], 1000);
});

function run(rules: S.Mtm2Rules, set: (b: S.SimBox) => void, steps = 50) {
  const g = ground(rules);
  const box = S.createBox([1000, 102, 1000], [4, 4, 4], 10);
  S.postStepBox(box, g);
  set(box);
  const out: { rate: number; x: number; z: number; at: T3 }[] = [];
  for (let i = 0; i < steps; i++) {
    S.stepBox(box, g, DT);
    S.postStepBox(box, g);
    out.push({ rate: box.rates[2], x: box.pos[0], z: box.pos[2], at: [...box.pos] as T3 });
  }
  return { box, out };
}

test("a hit prop turns up to 8 rad/s, slows by the ground's friction and stops", () => {
  // A low slab, which a turn does not tip.
  const slab = (rules: S.Mtm2Rules) => {
    const g = ground(rules), box = S.createBox([1000, 100.5, 1000], [8, 1, 8], 10);
    S.postStepBox(box, g);
    box.force[1] = 0.01; box.moment[1] = 40000;
    const rates: number[] = [], spins: number[] = [];
    for (let i = 0; i < 60; i++) { S.stepBox(box, g, DT); S.postStepBox(box, g); rates.push(box.rates[2]!); spins.push(box.spin ?? 0); }
    return { rates, spins };
  };
  const now = slab(HIT), old = slab(S.MTM2_RULES);
  // The retail limit is 13 rad/s² for the step, whatever the hit.
  assert.ok(old.rates[0]! <= 13 * DT + 1e-9);
  // The first step's own friction is off its 8 already.
  assert.ok(now.rates[0]! > 7 && now.rates[0]! < 8, String(now.rates[0]));
  // sqrt(12 / (I / m)) * 0.5 * 0.5 * g * dt less each step it stands on the ground, whose friction is 0.9.
  const less = Math.sqrt(12 / (128 / 12)) * 0.25 * 0.9 * 32.174 * DT;
  const drops = now.spins.slice(1).map((v, i) => now.spins[i]! - v).filter((d) => d !== 0);
  assert.ok(drops.length > 20);
  for (const d of drops) near(d, less, 1e-9);
  for (let i = 1; i < 60; i++) assert.ok(now.rates[i]! <= now.rates[i - 1]! + 1e-9, `step ${i}`);
  assert.equal(now.rates.at(-1), 0);
});

test("a turning prop keeps its way in the world", () => {
  const air = (b: S.SimBox) => { b.pos[1] = 400; b.force[2] = 5000; b.moment[1] = 20000; };
  const { out } = run(HIT, air, 20);
  const x = Math.max(...out.map((o) => Math.abs(o.x - 1000)));
  assert.ok(x < 0.3 && out.at(-1)!.z > 1010, `${x} ${out.at(-1)!.z}`);
});

test("in the air a prop turns about its centre of gravity", () => {
  const point: S.MassPoint = { at: [1.5, 0, 0], spin: 1 };
  const g = ground(HIT);
  const box = S.createBox([1000, 400, 1000], [4, 4, 4], 10);
  box.massPoint = point; box.cogOn = true;
  // A pure turn: the weight stays where it was, the middle goes round it.
  box.force[1] = 0.01; box.moment[1] = 5000;
  S.stepBox(box, g, DT);
  assert.equal(box.cogOn, false);
  const m = box.matrix;
  near(box.pos[0] + m[0]! * 1.5, 1001.5, 1e-3);
  near(box.pos[2] + m[6]! * 1.5, 1000, 1e-3);
  assert.ok(Math.abs(box.pos[2] - 1000) > 0.05);
  assert.deepEqual([...box.points.slice(0, 3)], [-2, -2, 2]);
});

test("without the rule nothing changes", () => {
  const hit = (b: S.SimBox) => { b.force[2] = 5000; b.moment[1] = 20000; b.massPoint = { at: [1, 0, 0], spin: 2 }; };
  assert.deepEqual(run(S.MTM2_RULES, hit).out, run(S.MTM2_RULES, (b) => { b.force[2] = 5000; b.moment[1] = 20000; }).out);
});

function bin(...tail: number[]): Uint8Array {
  // MAGNIFY, an empty vertex list, EOL, then what is appended.
  const words = [20, 65536, 2, 0, 0, 0, ...tail];
  const out = new DataView(new ArrayBuffer(words.length * 4));
  words.forEach((w, i) => out.setInt32(i * 4, w, true));
  return new Uint8Array(out.buffer);
}
const MPHY = 0x5948504d;

test("the MPHY record of a .BIN", () => {
  const record = (flags: number, spin = 131072) => [1, flags, 256, -512, 128, spin, 32, MPHY];
  assert.deepEqual(parseBin(bin(...record(3))).physics, { centerFt: [1, -2, 0.5], spin: 2 });
  assert.deepEqual(parseBin(bin(...record(2, 65536 * 9))).physics, { centerFt: null, spin: 4 });
  assert.deepEqual(parseBin(bin(...record(1))).physics, { centerFt: [1, -2, 0.5], spin: null });
  assert.equal(parseBin(bin()).physics, null);
  const wrong = record(3); wrong[6] = 30;
  assert.equal(parseBin(bin(...wrong)).physics, null);
  assert.equal(parseBin(bin(5, ...record(3))).physics, null);
});

test("a level box takes its model's record, kept inside the box", () => {
  const source = {
    positionFt: [0, 0, 0] as T3, theta: 0, phi: 0, psi: 0, mass: 5, type: 0,
    physics: { centerFt: [1, 9, 0], spin: null },
  };
  const bounds = { min: [-2, 0, -4], max: [2, 4, 4] };
  assert.deepEqual(S.createLevelBox(source, bounds)!.massPoint, { at: [1, 1.9, 0], spin: 1 });
  assert.equal(S.createLevelBox({ ...source, mass: 0 }, bounds)!.massPoint, undefined);
  assert.equal(S.createLevelBox({ ...source, type: 10 }, bounds)!.massPoint, undefined);
  assert.equal(S.createLevelBox(source)!.massPoint, undefined);
});
