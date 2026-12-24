/*
  MTM2 collisions with immovable boxes (OpenMTM2 docs/MTM2_PHYSICS.md §7.3, §14.14).
*/
import test from "node:test";
import assert from "node:assert/strict";
import { mtm2Sim as S } from "../src/index.ts";

type T3 = [number, number, number];
const near = (a: number, b: number, eps = 1e-9) => assert.ok(Math.abs(a - b) <= eps, `${a} != ${b}`);

function scrapePoints(): T3[] {
  const out: T3[] = [];
  for (const z of [9.2, -9.2]) for (const x of [-3.67, 3.67]) for (const y of [0, 2.56, -1]) out.push([x, y, z]);
  return out;
}

test("ground boxes: the 3 x 3 cells around a point whose heights differ", () => {
  const ra0 = new Uint8Array(65536), ra1 = new Uint8Array(65536);
  // Cell (col 31, row 32): from 10 ft to 30 ft.
  ra0[32 * 256 + 31] = 5; ra1[32 * 256 + 31] = 15;
  // Same heights: no box.
  ra0[32 * 256 + 32] = 7; ra1[32 * 256 + 32] = 7;
  const boxes = S.groundBoxesAround(ra0, ra1, 32 * 32 + 5, 32 * 32 + 5);
  assert.equal(boxes.length, 1);
  assert.deepEqual(boxes[0].pos, [31 * 32 + 16, 20, 32 * 32 + 16]);
  assert.deepEqual(boxes[0].half, [16, 10, 16]);
  assert.equal(boxes[0].mass, 0);
  near(boxes[0].radius, Math.hypot(16, 10, 16));
  // Two cells away: out of range.
  assert.equal(S.groundBoxesAround(ra0, ra1, 34 * 32 + 5, 32 * 32 + 5).length, 0);
});

/** Flat terrain at 100 ft with ground boxes from `ra0` / `ra1`; one truck. */
function world(ra0: Uint8Array, ra1: Uint8Array, pos: T3, heading = 0) {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState(pos, heading, S.GEAR.FIRST, params);
  const ctx = { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const dt = 1 / 60;
  const step = () => {
    S.stepTruck(state, params, ctx, dt);
    for (const box of S.groundBoxesAround(ra0, ra1, state.pos[0], state.pos[2])) {
      S.collideTruckImmovableBox(state, params, box, dt);
    }
    S.postStepTruck(state, params, ground, dt);
  };
  return { state, params, step };
}

function platform(lo: number, hi: number, c0: number, c1: number, r0: number, r1: number) {
  const ra0 = new Uint8Array(65536), ra1 = new Uint8Array(65536);
  for (let r = r0; r <= r1; r++) for (let c = c0; c <= c1; c++) { ra0[r * 256 + c] = lo; ra1[r * 256 + c] = hi; }
  return { ra0, ra1 };
}

test("a truck parks on a ground-box platform at its usual ride height above it", () => {
  const flat = world(new Uint8Array(65536), new Uint8Array(65536), [1000, 110, 1000]);
  for (let i = 0; i < 300; i++) flat.step();
  const rideHeight = flat.state.pos[1] - 100;
  // A 10 ft platform (100 to 110 ft) under cells 28-34.
  const { ra0, ra1 } = platform(50, 55, 28, 34, 28, 34);
  const on = world(ra0, ra1, [1000, 125, 1000]);
  for (let i = 0; i < 300; i++) on.step();
  const above = on.state.pos[1] - 110;
  assert.ok(Math.abs(above - rideHeight) < 0.4, `ride ${above} on the box vs ${rideHeight} on the ground`);
  assert.ok(on.state.tires.every((t) => t.onGround), "all wheels on the box");
  assert.ok(Math.abs(on.state.euler[0]) < 0.02 && Math.abs(on.state.euler[1]) < 0.02, "level");
});

test("no tunnelling: a truck at 150 ft/s stops at a ground-box wall", () => {
  // A wall 20 ft high across x, cells row 40 (z 1280 to 1312).
  const { ra0, ra1 } = platform(50, 60, 0, 255, 40, 40);
  const t = world(ra0, ra1, [1000, 106.2, 1150]);
  for (let i = 0; i < 120; i++) t.step();
  t.state.bvel[2] = 150;
  let maxZ = 0;
  for (let i = 0; i < 180; i++) { t.step(); maxZ = Math.max(maxZ, t.state.pos[2]); }
  assert.ok(maxZ < 1280, `front reached z ${maxZ}`);
  assert.ok([...t.state.pos, ...t.state.bvel].every(Number.isFinite));
  assert.ok(t.state.bvel[2] < 20, `still ${t.state.bvel[2]} ft/s into the wall`);
});

test("hull contacts on a vertical plane get no support (2 and 3 contacts)", () => {
  // §14.12: when the solver's plane normal has y exactly 0, every share is 0.
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  for (const touching of [[0, 3], [0, 1, 3]]) {
    const s = S.createTruckState([1000, 200, 1000], 0, S.GEAR.FIRST, params);
    s.depths.fill(-10);
    for (const j of touching) { s.depths[j] = 0; s.normals.set([0, 0, -1], j * 3); }
    s.contactCount = touching.length;
    const weight = S.truckWeight(params);
    const out = S.solveHullContacts(s, params.inertia, ground, [0, -weight, 0], weight / 32.174, weight, 1 / 60);
    assert.equal(out.count, touching.length);
    assert.deepEqual(out.force.map((f) => Math.abs(f)), [0, 0, 0], `${touching.length} contacts`);
  }
});

test("level boxes: types 6, 7 and 8 never collide; priority above the detail level does not", () => {
  for (const type of [0, 1, 2, 3, 4, 5, 9, 10, 11]) assert.ok(S.levelBoxCollides({ type }), `type ${type}`);
  for (const type of [6, 7, 8]) assert.ok(!S.levelBoxCollides({ type }), `type ${type}`);
  assert.ok(S.levelBoxCollides({ type: 0, priority: 2 }, 2));
  assert.ok(!S.levelBoxCollides({ type: 0, priority: 2 }, 1));
});

test("a level box is centred on its position and sized by its model's bounds", () => {
  const src = { positionFt: [100, 20, 300] as T3, theta: 0, phi: 0, psi: Math.PI / 2, sizeFt: [64, 64, 64] as T3, mass: 0, type: 1 };
  // Bounds off-centre on purpose: the game ignores the offset.
  const box = S.createLevelBox(src, { min: [-2, 0, -10], max: [4, 8, 2] })!;
  assert.deepEqual(box.pos, [100, 20, 300]);
  assert.deepEqual(box.half, [3, 4, 6]);
  near(box.radius, Math.hypot(3, 4, 6));
  assert.equal(box.type, 1);
  // psi turns the box's z onto world x.
  near(box.matrix[2], 1, 1e-12);
  // No model: the SIT's length (z), width (x), height (y).
  assert.deepEqual(S.createLevelBox(src)!.half, [32, 32, 32]);
  assert.equal(S.createLevelBox({ ...src, positionFt: undefined }), null);
});

test("camera-facing type 9 takes the larger footprint side for both, halved", () => {
  const box = S.createLevelBox({ positionFt: [0, 0, 0], theta: 0, phi: 0, psi: 0, mass: 0, type: 9 }, { min: [-3, 0, -1], max: [3, 10, 1] })!;
  assert.deepEqual(box.half, [1.5, 5, 1.5]);
});

test("a box is pushable only when it is lighter than the truck and has a mass", () => {
  assert.ok(S.boxIsImmovableFor({ mass: 0 }, 300));
  assert.ok(S.boxIsImmovableFor({ mass: 300 }, 300));
  assert.ok(S.boxIsImmovableFor({ mass: 559 }, 300));
  assert.ok(!S.boxIsImmovableFor({ mass: 77.7 }, 300));
});

/** Flat ground at 100 ft, one truck and some boxes, stepped in the game's order (§14.16, §14.17). */
function scene(pos: T3, boxes: ReturnType<typeof S.createBox>[], heading = 0) {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState(pos, heading, S.GEAR.FIRST, params);
  const ctx = { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const dt = 1 / 60;
  /** World pair force on the truck and on the boxes at the end of the last pair tests. */
  const pairForces = () => {
    const ft = Array.from(state.extForce), m = state.matrix;
    const tw = [0, 1, 2].map((r) => m[r * 3] * ft[0] + m[r * 3 + 1] * ft[1] + m[r * 3 + 2] * ft[2]);
    const bw = [0, 0, 0];
    for (const b of boxes) for (let r = 0; r < 3; r++) bw[r] += b.matrix[r * 3] * b.force[0] + b.matrix[r * 3 + 1] * b.force[1] + b.matrix[r * 3 + 2] * b.force[2];
    return { truck: tw, boxes: bw };
  };
  const step = (onPairs?: () => void) => {
    S.stepTruck(state, params, ctx, dt);
    for (const b of boxes) S.stepBox(b, ground, dt);
    for (const b of boxes) S.collideTruckBox(state, params, b, dt);
    onPairs?.();
    S.postStepTruck(state, params, ground, dt);
    for (const b of boxes) S.postStepBox(b, ground);
  };
  return { state, params, ground, step, pairForces, dt };
}

test("box inertias are m (a^2 + b^2) / 12 of the full sizes, in the truck's I1, I2, I3 slots", () => {
  const b = S.createBox([0, 0, 0], [2, 4, 6], 12); // w, h, l
  assert.deepEqual(S.boxInertia(b), [12 * (16 + 4) / 12, 12 * (16 + 36) / 12, 12 * (4 + 36) / 12]);
  assert.deepEqual(Array.from(b.points.slice(0, 6)), [-1, -2, 3, 1, -2, 3]);
  // 0x5498d5 tests the mass's bits (`jg`), its sign: a cone's 0.093 slugs is a rigid body too.
  assert.ok(b.dynamic && S.createBox([0, 0, 0], [1, 1, 1], 0.093243).dynamic && !S.createBox([0, 0, 0], [1, 1, 1], 0).dynamic, "dynamic from any mass");
});

test("a box at rest with nothing on it is not stepped; a dropped one settles on the ground", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const resting = S.createBox([500, 140, 500], [4, 4, 4], 10);
  for (let i = 0; i < 60; i++) { S.stepBox(resting, ground, 1 / 60); S.postStepBox(resting, ground); }
  assert.deepEqual(resting.pos, [500, 140, 500], "floating box left alone");
  const dropped = S.createBox([500, 104, 500], [4, 4, 4], 10);
  dropped.vel[1] = -0.5;
  for (let i = 0; i < 600; i++) { S.stepBox(dropped, ground, 1 / 60); S.postStepBox(dropped, ground); }
  const bottom = dropped.pos[1] - 2;
  assert.ok(bottom > 99.5 && bottom < 100.1, `bottom at ${bottom}`);
  assert.deepEqual(dropped.vel, [0, 0, 0], "at rest");
});

test("a wheel's rays start at its hub: a hub over a box's top meets no wall of it, however high the truck's centre (14.14)", () => {
  // A car 3.5 ft high (top at 103.5), its near side at z 1008. The front hubs are 1.25 ft over its top and 2 ft short of
  // that side, moving forward; the truck's centre is 4 ft over them. The line from the centre through a hub meets the
  // side below the top within a tire's reach of the hub, which once made it a wall in front of a wheel that is over it.
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const car = S.createBox([1000, 101.75, 1011], [20, 3.5, 6], 0);
  const pos: T3 = [1000, 103.5 + 1.25 + 4, 1006 - params.hubs[0][2]];
  const state = S.createTruckState(pos, 0, S.GEAR.FIRST, params);
  state.prevPos.set([pos[0], pos[1], pos[2] - 0.3]);
  state.prevMatrix.set(state.matrix);
  state.tires.forEach((t, i) => { t.hub = [...params.hubs[i]] as T3; });
  state.depths.fill(-9999);
  S.collideTruckImmovableBox(state, params, car, 1 / 60);
  for (const j of [12, 13]) assert.ok(!(state.depths[j] > 0), `tire point ${j} ${state.depths[j]} ft into the car's side`);
});

test("pushing a box: the pair forces are equal and opposite, and the box moves on", () => {
  const box = S.createBox([1000, 102, 1030], [6, 4, 6], 50);
  const t = scene([1000, 106.2, 1000], [box]);
  for (let i = 0; i < 60; i++) t.step();
  t.state.bvel[2] = 40;
  let pairs = 0;
  for (let i = 0; i < 120; i++) {
    t.step(() => {
      const { truck, boxes } = t.pairForces();
      if (Math.hypot(...boxes) === 0) return;
      // A box corner leaving a wheel only wakes the box with (0, 0.01, 0) and gives the truck nothing (14.17).
      if (Math.hypot(...truck) === 0 && Math.hypot(...boxes) <= 0.0100001) return;
      pairs++;
      for (let k = 0; k < 3; k++) near(truck[k], -boxes[k], 1e-6 * Math.max(1, Math.abs(boxes[k])));
    });
  }
  assert.ok(pairs > 0, "the truck met the box");
  assert.ok(box.pos[2] > 1040, `box pushed to z ${box.pos[2]}`);
  assert.ok([...box.pos, ...t.state.pos].every(Number.isFinite));
});

test("a box heavier than the truck is ground for it even though it has a mass", () => {
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const heavy = S.createBox([1000, 105, 1000], [40, 10, 40], S.truckWeight(params) / 32.174 * 2);
  const t = scene([1000, 116, 1000], [heavy]);
  for (let i = 0; i < 300; i++) t.step();
  assert.ok(t.state.tires.every((x) => x.onGround), "on the heavy box");
  assert.ok(t.state.pos[1] > 112, `truck at ${t.state.pos[1]}`);
});

test("a cone met only by a wheel is shoved by the box corners against the wheel (0x49f920)", () => {
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const fr = params.hubs[0];
  // A 1.5 ft cone ahead of the front right wheel, outside the hull points (x 3.67).
  const cone = S.createBox([1000 + fr[0] + 0.5, 100.75, 1025], [1.5, 1.5, 1.5], 6);
  const t = scene([1000, 106.2, 1000], [cone]);
  for (let i = 0; i < 60; i++) t.step();
  t.state.bvel[2] = 30;
  for (let i = 0; i < 90; i++) t.step();
  assert.ok(Math.hypot(cone.pos[0] - (1000 + fr[0] + 0.5), cone.pos[2] - 1025) > 2, `cone at ${cone.pos}`);
});

test("a moving object (type 10) slides along its bvel on the ground, rides a ground-box deck it is above, and wraps (14.18)", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50)); // 100 ft
  // A deck from 104 to 110 ft over cell (40, 40).
  const ra0 = new Uint8Array(65536), ra1 = new Uint8Array(65536);
  ra0[40 * 256 + 40] = 52; ra1[40 * 256 + 40] = 55;
  near(S.groundBoxHeightAt(terrain, ra0, ra1, 40 * 32 + 5, 40 * 32 + 5, 120), 110);
  near(S.groundBoxHeightAt(terrain, ra0, ra1, 40 * 32 + 5, 40 * 32 + 5, 103), 100, 1e-9);
  near(S.groundBoxHeightAt(terrain, ra0, ra1, 41 * 32 + 5, 40 * 32 + 5, 120), 100, 1e-9);

  const obj = S.createBox([39 * 32 + 16, 112.5, 40 * 32 + 16], [17, 5, 85], 0);
  S.stepMovingObject(obj, [32, 0, 0], terrain, ra0, ra1, 1);
  assert.deepEqual(obj.pos, [40 * 32 + 16, 112.5, 40 * 32 + 16], "on the deck: 110 + 2.5");
  S.stepMovingObject(obj, [32, 0, 0], terrain, ra0, ra1, 1);
  near(obj.pos[1], 102.5);
  const edge = S.createBox([8190, 102.5, 100], [17, 5, 85], 0);
  S.stepMovingObject(edge, [10, 0, -200], terrain, null, null, 1);
  assert.deepEqual(edge.pos, [8, 102.5, 8092]);
});

test("a ramp is a wedge on its position, rising to its height at its front (+z) (14.19)", () => {
  const r = S.createRamp({ positionFt: [500, 100, 500], theta: 0, phi: 0, psi: 0, sizeFt: [40, 20, 10], mass: 0 })!;
  near(r.radius, Math.hypot(10, 10, 20));
  near(S.rampHeightAt(r, 500, 520)!, 110); // front edge
  near(S.rampHeightAt(r, 500, 480)!, 100); // back edge
  near(S.rampHeightAt(r, 505, 500)!, 105);
  assert.equal(S.rampHeightAt(r, 511, 500), null, "outside the width");
  // Turned by psi = 90 degrees, the front points along +x.
  const t = S.createRamp({ positionFt: [500, 100, 500], theta: 0, phi: 0, psi: Math.PI / 2, sizeFt: [40, 20, 10], mass: 0 })!;
  near(S.rampHeightAt(t, 520, 500)!, 110, 1e-9);
  near(S.rampHeightAt(t, 480, 500)!, 100, 1e-9);
});

test("listed ramps raise the ground's height but not its normal, first one wins", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const r = S.createRamp({ positionFt: [500, 100, 500], theta: 0, phi: 0, psi: 0, sizeFt: [40, 20, 10], mass: 0 })!;
  near(ground.height(500, 520), 100, 1e-9);
  ground.ramps.push(r);
  near(ground.height(500, 520), 110);
  const n: T3 = [0, 0, 0];
  ground.normal(500, 510, n);
  assert.deepEqual(n.map((v) => v + 0), [0, 1, 0]);
  ground.ramps.push(S.createRamp({ positionFt: [500, 50, 500], theta: 0, phi: 0, psi: 0, sizeFt: [40, 20, 10], mass: 0 })!);
  near(ground.height(500, 520), 110, 1e-9);
});

test("pushable force law: the box gets m_box * closing / dt, the truck the same opposite (14.17)", () => {
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const s = S.createTruckState([1000, 105, 1000], 0, S.GEAR.FIRST, params);
  for (let i = 0; i < 4; i++) S.tireGeometry(s, params, i);
  const dt = 1 / 60, v = 30;
  s.bvel[2] = v;
  s.prevPos.set([1000, 105, 1000 - v * dt]);
  // A wide 50 slug box whose back face the four front hull points (z 9.2) have just crossed.
  const box = S.createBox([1000, 105, 1000 + 9.2 - 0.25 + 5], [40, 10, 10], 50);
  S.collideTruckBox(s, params, box, dt);
  const F = Math.hypot(box.force[0], box.force[1], box.force[2]);
  near(F, 50 * v / dt, 1e-6 * F);
  near(Math.hypot(s.extForce[0], s.extForce[1], s.extForce[2]), F, 1e-6 * F);
});

/** BIGFOOT's hull points in the TRK's order (front bottom, front top, roof, rear top, rear bottom). */
const TRK_HULL: T3[] = [
  [-3.67, 0, 9.2], [3.67, 0, 9.2], [-3.67, 2.56, 9.2], [3.67, 2.56, 9.2],
  [-2.61, 5.23, 1.89], [2.61, 5.23, 1.89], [-2.14, 5.23, -0.8], [2.1, 5.23, -0.8],
  [-3.67, 2.82, -9.2], [3.67, 2.82, -9.2], [-3.67, 0, -9.2], [3.67, 0, -9.2],
];

test("a head-on hit between equal trucks ends with equal speeds (14.20)", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const make = (z: number, heading: number) => {
    const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    return { s: S.createTruckState([1000, 106.2, z], heading, S.GEAR.NEUTRAL, p), p };
  };
  const a = make(1000, 0), b = make(1060, Math.PI);
  const ctx = { ground, human: false, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const dt = 1 / 60;
  const step = () => {
    for (const t of [a, b]) S.stepTruck(t.s, t.p, ctx, dt);
    S.collideTrucks(a, b, dt);
    for (const t of [a, b]) S.postStepTruck(t.s, t.p, ground, dt);
  };
  for (let i = 0; i < 60; i++) step();
  a.s.bvel[2] = 30; b.s.bvel[2] = 30;
  let met = false;
  for (let i = 0; i < 120; i++) {
    step();
    if (b.s.pos[2] - a.s.pos[2] < 19) met = true;
  }
  assert.ok(met, "they met");
  const v = (t: typeof a) => Math.hypot(...Array.from(t.s.bvel));
  assert.ok(b.s.pos[2] - a.s.pos[2] > 17, `no overlap: ${b.s.pos[2] - a.s.pos[2]} ft apart`);
  assert.ok(Math.abs(v(a) - v(b)) < 1, `speeds ${v(a)} and ${v(b)}`);
  assert.ok([...a.s.pos, ...b.s.pos].every(Number.isFinite));
});

test("box against box: a dropped box rests on an immovable one, and boxes stack (14.21)", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50)); // 100 ft
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const base = S.createBox([500, 105, 500], [20, 10, 20], 0); // top at 110
  const lower = S.createBox([500, 113, 500], [6, 4, 6], 10);
  const upper = S.createBox([500.5, 118, 500], [4, 4, 4], 5);
  lower.vel[1] = upper.vel[1] = -0.5;
  const boxes = [base, lower, upper];
  const dt = 1 / 60;
  for (let i = 0; i < 600; i++) {
    for (const b of boxes) S.stepBox(b, ground, dt);
    for (let a = 0; a < boxes.length; a++) for (let b = a + 1; b < boxes.length; b++) S.collideBoxes(boxes[a], boxes[b], dt);
    for (const b of boxes) S.postStepBox(b, ground);
  }
  assert.ok(Math.abs(lower.pos[1] - 2 - 110) < 0.5, `lower box bottom at ${lower.pos[1] - 2}`);
  assert.ok(Math.abs(upper.pos[1] - 2 - (lower.pos[1] + 2)) < 0.5, `upper box bottom at ${upper.pos[1] - 2}, lower top ${lower.pos[1] + 2}`);
  assert.deepEqual(base.pos, [500, 105, 500], "the base never moves");
  // Two immovable boxes do nothing to each other.
  const a = S.createBox([0, 0, 0], [4, 4, 4], 0), b = S.createBox([1, 0, 0], [4, 4, 4], 0);
  S.collideBoxes(a, b, dt);
  assert.deepEqual(Array.from(a.depths), new Array(8).fill(-9999));
});

test("wheels against wheels: side by side, the tyres overlap and push the trucks apart where the hulls do not touch (14.20)", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50));
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const make = (x: number) => {
    const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    return { s: S.createTruckState([x, 106.2, 1000], 0, S.GEAR.NEUTRAL, p), p };
  };
  const ctx = { ground, human: false, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const dt = 1 / 60;
  // Settle each truck alone, far apart, so the hubs and axles have their resting values.
  const a = make(1000), b = make(1100);
  for (let i = 0; i < 90; i++) for (const t of [a, b]) { S.stepTruck(t.s, t.p, ctx, dt); S.postStepTruck(t.s, t.p, ground, dt); }
  // b beside a, 9 ft to its right: its left tyres overlap a's right tyres by about 3 ft, the
  // hull boxes (+-3.67 ft) stay 1.7 ft apart. b moves towards a.
  b.s.pos[0] = a.s.pos[0] + 9;
  b.s.bvel[0] = -5;
  const gap0 = b.s.pos[0] - a.s.pos[0];
  S.collideTrucks(a, b, dt);
  assert.ok(b.s.pos[0] - a.s.pos[0] > gap0, `pushed apart: ${b.s.pos[0] - a.s.pos[0]} ft (was ${gap0})`);
  assert.ok(a.s.extForce[0] < 0 && b.s.extForce[0] > 0, `forces ${a.s.extForce[0]}, ${b.s.extForce[0]}`);
  // Without the overlap, nothing.
  const c = make(1200), d = make(1300);
  for (let i = 0; i < 90; i++) for (const t of [c, d]) { S.stepTruck(t.s, t.p, ctx, dt); S.postStepTruck(t.s, t.p, ground, dt); }
  d.s.pos[0] = c.s.pos[0] + 13;
  d.s.bvel[0] = -5;
  S.collideTrucks(c, d, dt);
  assert.equal(c.s.extForce[0], 0);
  assert.equal(d.s.pos[0] - c.s.pos[0], 13);
});

test("ramp walls: a truck driving into a ramp's side stops at it; one driving up the slope climbs (14.19)", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50)); // 100 ft
  const ground = S.createTerrainGround(terrain, null, 0, null);
  // 40 ft long (z), 20 ft wide (x), 10 ft tall at its front (+z) end.
  const ramp = S.createRamp({ positionFt: [500, 100, 500], theta: 0, phi: 0, psi: 0, sizeFt: [40, 20, 10], mass: 0 })!;
  ground.ramps.push(ramp);
  const ctx = { ground, human: false, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const dt = 1 / 60;
  const run = (pos: [number, number, number], heading: number, steps: number) => {
    const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    const s = S.createTruckState(pos, heading, S.GEAR.NEUTRAL, p);
    for (let i = 0; i < 60; i++) { S.stepTruck(s, p, ctx, dt); S.postStepTruck(s, p, ground, dt); }
    s.bvel[2] = 20;
    let maxY = 0;
    for (let i = 0; i < steps; i++) {
      S.stepTruck(s, p, ctx, dt);
      S.collideTruckRamp(ramp, s, p);
      S.postStepTruck(s, p, ground, dt);
      maxY = Math.max(maxY, s.pos[1]);
    }
    return { s, maxY };
  };
  // From the side (-x), heading +x: the wall at x = 490 holds the truck's hull points out.
  const side = run([460, 106.2, 505], Math.PI / 2, 150);
  const nose = side.s.pos[0] + 9.2;
  assert.ok(nose < 491, `the truck's nose went through the side wall to x ${nose}`);
  // From the back (-z), heading +z: up the slope, no wall.
  const up = run([500, 106.2, 450], 0, 150);
  assert.ok(up.maxY > 108, `climbed to ${up.maxY}`);
  assert.ok(up.s.pos[2] > 480, `went up the ramp to z ${up.s.pos[2]}`);
});

// The edge system (14.26).

function edgeTruck() {
  const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const s = S.createTruckState([1000, 106, 1000], 0, S.GEAR.NEUTRAL, p);
  // Hubs at the static anchors, as after a step on flat ground; probed depths reset.
  s.tires.forEach((t, i) => { t.hub[0] = p.hubs[i][0]; t.hub[1] = p.hubs[i][1]; t.hub[2] = p.hubs[i][2]; t.penetration = -9999; });
  s.depths.fill(-9999);
  return { s, p };
}
const still = { pos: [0, 0, 0], matrix: [1, 0, 0, 0, 1, 0, 0, 0, 1], vel: [0, 0, 0], rates: [0, 0, 0] };
const edgeCtx = { groundNormal: () => [0, 1, 0] as [number, number, number], dt: 1 / 60 };

test("edge against the hull box: a crossing becomes a hull contact at the nearest corner; zero face normals push straight up (14.26.2, 14.26.4)", () => {
  const { s, p } = edgeTruck();
  // A horizontal edge across the truck, 1 ft above its body origin near the front: it enters
  // the left face and leaves the right one.
  const y = 106 + 1.5, z = 1000 + 6;
  const es = S.createEdgeState();
  S.edgeAgainstTruck([980, y, z], [1020, y, z], { ...still, pos: [1000, 100, 1000] }, s, p, es, edgeCtx);
  const hits = [...s.depths].map((d, j) => [d, j] as const).filter(([d]) => d > -9999);
  assert.ok(hits.length >= 1, "a hull contact");
  for (const [, j] of hits) {
    assert.deepEqual([s.normals[j * 3], s.normals[j * 3 + 1], s.normals[j * 3 + 2]], [0, 1, 0]);
    // The contact point C = H + depth e lies at the front (z > 0): slots 1 to 4.
    assert.ok(j <= 3, `a front corner, slot ${j + 1}`);
    assert.ok(s.contactPoints[j * 3 + 2] > 0);
  }
  // Away from the truck (outside its radius), nothing.
  const t2 = edgeTruck();
  S.edgeAgainstTruck([980, y, 1100], [1020, y, 1100], still, t2.s, t2.p, es, edgeCtx);
  assert.ok([...t2.s.depths].every((d) => d === -9999));
});

test("edge as ground for a wheel: only with an effective mass of 1 or more; writes the wheel's penetration (14.26.9 A)", () => {
  const { s, p } = edgeTruck();
  const A = p.hubs[0];
  // An edge along z under the front right wheel's anchor, 1 ft above the bottom of the tyre.
  const yEdge = 106 + A[1] - p.tireRadiusFt + 1;
  const W0 = [1000 + A[0], yEdge, 1000 + A[2] - 5], W1 = [1000 + A[0], yEdge, 1000 + A[2] + 5];
  const es = S.createEdgeState();
  S.edgeAgainstTruck(W0, W1, still, s, p, es, edgeCtx);
  assert.equal(s.tires[0].penetration, -9999, "no test A without an effective mass");
  const t2 = edgeTruck();
  es.mEff = 300;
  S.edgeAgainstTruck(W0, W1, still, t2.s, t2.p, es, edgeCtx);
  near(t2.s.tires[0].penetration, 1, 1e-9);
  assert.equal(t2.s.tires[0].onGround, true);
  near(t2.s.tires[0].lever, Math.hypot(p.tireRadiusFt, A[0]), 1e-9);
});

test("edge against a tyre's side: the truck is pushed back along its motion across the edge, unless the other body is the mover (14.26.9 B)", () => {
  const run = (mover: number) => {
    const { s, p } = edgeTruck();
    const c = s.tires[0].hub;
    // A vertical edge 0.5 ft inside the front right tyre's outer face, the truck moving +x into it.
    const x = 1000 + c[0] + p.tireWidthFt / 2 - 0.5;
    s.bvel[0] = 10;
    const es = S.createEdgeState();
    es.mover = mover;
    es.mEff = 0;
    const f = S.edgeAgainstTruck([x, 106 + c[1] - 10, 1000 + c[2]], [x, 106 + c[1] + 10, 1000 + c[2]], still, s, p, es, edgeCtx);
    return { s, f };
  };
  const a = run(2);
  assert.ok(a.s.pos[0] < 1000, `pushed back: x ${a.s.pos[0]}`);
  assert.ok(a.f, "a force record");
  const b = run(1);
  assert.equal(b.s.pos[0], 1000, "the mover is the other body: the truck stays");
});

// Top-crush cars (14.27).

function crushCar() {
  // Body 16 x 8 x 5 ft (length, width, height) on flat ground at 100 ft, cab 10 x 7 x 9.
  return S.createTopCrush({
    positionFt: [500, 102.5, 500], position2Ft: [500, 0, 500], theta: 0, phi: 0, psi: 0,
    sizeFt: [16, 8, 5], size2Ft: [10, 7, 9], mass: 0, bvel: [0, 0, 0], rates: [0, 0, 0],
  });
}
/** A small truck whose 12 hull points sit 1 ft around its origin, so they all land on the cab roof. */
function crushTruck(y: number, fall = 200) {
  const pts: T3[] = [];
  for (let k = 0; k < 12; k++) pts.push([k % 2 ? 1 : -1, 0, k < 6 ? 1 : -1]);
  const p = S.createTruckParams({ scrapePoints: pts }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const s = S.createTruckState([500, y, 500], 0, S.GEAR.NEUTRAL, p);
  // Nothing under the wheels: tests one hull point contact on the roof.
  s.tires.forEach((t) => { t.penetration = -9999; t.hub[1] = 50; });
  s.depths.fill(-9999);
  s.bvel[1] = -fall; // last step's reference above the roof
  return { s, p };
}
const crushCtx = () => ({ groundNormal: () => [0, 1, 0] as [number, number, number], dt: 1 / 60, edges: S.createEdgeState() });

test("top-crush setup: the cab stands on the body's bottom; the radius mixes the parts (14.27.2)", () => {
  const car = crushCar();
  near(car.pos2[1], 102.5 - 2.5 + 4.5, 1e-12);
  near(car.radius, Math.sqrt(9 * 9 + 16 * 16 + 8 * 8), 1e-12);
  assert.equal(car.crush, 0);
});

test("crushing: 15% of the depth beyond 0.625 ft comes off the cab roof per contact, and off the truck's depths (14.27.5)", () => {
  const car = crushCar();
  // Hull points 2 ft into the cab roof. The hull test centres the cab's box on the body (a quirk
  // the game has), so its roof is at 102.5 + 4.5 = 107, not 109 where the cab is drawn.
  const { s, p } = crushTruck(105);
  S.collideTruckTopCrush(car, s, p, crushCtx());
  // Each of the 12 points crushes in turn: the depth is the roof (cab axes) less the point's 2.5.
  let top = 4.5;
  for (let k = 0; k < 12; k++) {
    const D = top - 2.5;
    if (D > 0.625) top -= 0.15 * (D - 0.625);
  }
  near(car.cab.top, top, 1e-9);
  near(car.crush, 1 - (top + 4.5) / 9, 1e-9);
  assert.equal(car.body.top, 2.5, "the body never crushes");
});

test("crushing stops at the body's top plus 0.25 ft, so f is at most 1 - (H + 0.25) / H2 (14.27.5)", () => {
  // A cab only 0.4 ft taller than the body: its roof, in the hull test's frame, stays above the
  // body's, so hull points can take it down to the floor.
  const car = S.createTopCrush({
    positionFt: [500, 102.5, 500], position2Ft: [500, 0, 500], theta: 0, phi: 0, psi: 0,
    sizeFt: [16, 8, 5], size2Ft: [10, 7, 5.4], mass: 0, bvel: [0, 0, 0], rates: [0, 0, 0],
  });
  for (let k = 0; k < 50; k++) {
    const { s, p } = crushTruck(102.5, 400);
    S.collideTruckTopCrush(car, s, p, crushCtx());
  }
  near(car.crush, 1 - (5 + 0.25) / 5.4, 1e-9);
  near(car.cab.top, 2.5 - 0.2 + 0.25, 1e-9);
});

test("a truck dropped onto a top-crush car rests on it and flattens the cab (14.27)", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(50)); // 100 ft
  const ground = S.createTerrainGround(terrain, null, 0, null);
  // A long car so the whole truck lands on it: body 30 x 14 x 3, cab 26 x 12 x 6.
  const car = S.createTopCrush({
    positionFt: [500, 101.5, 500], position2Ft: [500, 0, 500], theta: 0, phi: 0, psi: 0,
    sizeFt: [30, 14, 3], size2Ft: [26, 12, 6], mass: 0, bvel: [0, 0, 0], rates: [0, 0, 0],
  });
  const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const s = S.createTruckState([500, 118, 500], 0, S.GEAR.NEUTRAL, p);
  const ctx = { ground, human: false, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const cctx = { groundNormal: () => [0, 1, 0] as [number, number, number], dt: 1 / 60, edges: S.createEdgeState() };
  for (let i = 0; i < 240; i++) {
    S.stepTruck(s, p, ctx, 1 / 60);
    S.collideTruckTopCrush(car, s, p, cctx);
    S.postStepTruck(s, p, ground, 1 / 60);
  }
  assert.ok([...s.pos].every(Number.isFinite));
  assert.ok(car.crush > 0, "the cab is crushed");
  assert.ok(car.crush <= 1 - (3 + 0.25) / 6 + 1e-9);
  // Resting on the car: above where it would sit on the bare ground.
  const onGround = S.createTruckState([600, 108, 600], 0, S.GEAR.NEUTRAL, p);
  for (let i = 0; i < 240; i++) { S.stepTruck(onGround, p, ctx, 1 / 60); S.postStepTruck(onGround, p, ground, 1 / 60); }
  assert.ok(s.pos[1] > onGround.pos[1] + 1, `on the car at ${s.pos[1]}, on the ground at ${onGround.pos[1]}`);
});

test("a truck under a bridge of ground boxes is not thrown up by it; one on it is carried", () => {
  // Terrain at 100 ft. A row of boxes across z = 480..544 from 112 to 116 ft: a deck whose underside is 12 ft over the
  // ground, just over a truck's roof.
  const heights = new Uint8Array(65536).fill(50), ra0 = new Uint8Array(65536).fill(50), ra1 = new Uint8Array(65536).fill(50);
  for (let col = 10; col <= 20; col++) for (const row of [15, 16]) { ra0[row * 256 + col] = 56; ra1[row * 256 + col] = 58; }
  const terrain = S.createTerrain(heights);
  const ground = S.createTerrainGround(terrain, null, 0, null);
  const ctx = { ground, human: false, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const dt = 1 / 60;
  const run = (start: T3, steps: number) => {
    const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    const s = S.createTruckState(start, 0, S.GEAR.NEUTRAL, p);
    s.bvel[2] = 40;
    let highest = -Infinity, lowest = Infinity;
    for (let i = 0; i < steps; i++) {
      S.stepTruck(s, p, ctx, dt);
      for (const box of S.groundBoxesAround(ra0, ra1, s.pos[0], s.pos[2], [])) S.collideTruckImmovableBox(s, p, box, dt);
      S.postStepTruck(s, p, ground, dt);
      highest = Math.max(highest, s.pos[1]);
      lowest = Math.min(lowest, s.pos[1]);
    }
    return { s, highest, lowest };
  };
  // Under the deck, along +z from z 400 to past 640 at 40 ft/s: it stays on the ground.
  const under = run([500, 106, 400], 420);
  assert.ok(under.s.pos[2] > 560, `drove through to z ${under.s.pos[2]}`);
  assert.ok(under.highest < 107.5, `never lifted: highest ${under.highest} ft over ground at 100`);
  // On the deck (its top at 116 ft), along +x: carried by it.
  const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const on = S.createTruckState([400, 123, 512], Math.PI / 2, S.GEAR.NEUTRAL, p);
  for (let i = 0; i < 200; i++) {
    S.stepTruck(on, p, ctx, dt);
    for (const box of S.groundBoxesAround(ra0, ra1, on.pos[0], on.pos[2], [])) S.collideTruckImmovableBox(on, p, box, dt);
    S.postStepTruck(on, p, ground, dt);
  }
  assert.ok(on.pos[1] > 120 && on.pos[1] < 124, `rests on the deck at ${on.pos[1]}`);
  assert.ok(on.tires.every((t) => t.onGround), "on its wheels");
});

test("a ground box taller than the hub is a wall, a low one is climbed: no step is carried up (§14.14 step 3)", () => {
  // Terrain at 100 ft; a row of cells across x from z = 512 to 544 standing `stepFt` over it.
  const run = (stepFt: number) => {
    const heights = new Uint8Array(65536).fill(50), ra0 = new Uint8Array(65536).fill(50), ra1 = new Uint8Array(65536).fill(50);
    for (let col = 5; col <= 25; col++) ra1[16 * 256 + col] = 50 + stepFt / 2;
    const terrain = S.createTerrain(heights);
    const ground = S.createTerrainGround(terrain, null, 0, null);
    const ctx = { ground, human: false, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
    const p = S.createTruckParams({ scrapePoints: TRK_HULL }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    const s = S.createTruckState([500, 106, 440], 0, S.GEAR.NEUTRAL, p);
    const dt = 1 / 60;
    let highest = -Infinity;
    for (let i = 0; i < 480; i++) {
      s.bvel[2] = Math.max(s.bvel[2], 20);
      S.stepTruck(s, p, ctx, dt);
      for (const box of S.groundBoxesAround(ra0, ra1, s.pos[0], s.pos[2], [])) S.collideTruckImmovableBox(s, p, box, dt);
      S.postStepTruck(s, p, ground, dt);
      highest = Math.max(highest, s.pos[1]);
    }
    return { s, highest };
  };
  // 8 ft, well over the hub: the truck stops at the wall and is never lifted onto the top at 108.
  const wall = run(8);
  assert.ok(wall.s.pos[2] < 512, `held at the wall: z ${wall.s.pos[2]}`);
  assert.ok(wall.highest < 108, `never on top: highest ${wall.highest}`);
  // 2 ft, under the hub: the wheels land on it and the truck drives on over it and off its far side.
  const curb = run(2);
  assert.ok(curb.s.pos[2] > 560, `over the curb: z ${curb.s.pos[2]}`);
});

test("ground boxes of a level whose height step is not 2 ft (Hellbender's 1.5)", () => {
  const ra0 = new Uint8Array(65536), ra1 = new Uint8Array(65536);
  ra0[5 * 256 + 5] = 10; ra1[5 * 256 + 5] = 20;
  const [mtm] = S.groundBoxesAround(ra0, ra1, 5 * 32 + 16, 5 * 32 + 16, []);
  assert.deepEqual([mtm.pos[1], mtm.half[1]], [30, 10]);
  const [hb] = S.groundBoxesAround(ra0, ra1, 5 * 32 + 16, 5 * 32 + 16, [], 1.5);
  assert.deepEqual([hb.pos[1], hb.half[1]], [22.5, 7.5]);
});

test("a wall face stops a truck driven at it, and only over the triangle (the port's, collide/truck-face.ts)", () => {
  // A wall across z at 1030, facing the truck (-z), 40 ft wide and 20 ft high: two triangles.
  const lo = 100, hi = 120;
  const faces = [
    S.createFace([980, lo, 1030], [1020, lo, 1030], [1020, hi, 1030], [0, 0, -1])!,
    S.createFace([980, lo, 1030], [1020, hi, 1030], [980, hi, 1030], [0, 0, -1])!,
  ];
  assert.deepEqual(faces[0].normal.map((v) => v + 0), [0, 0, -1]);
  const run = (x: number) => {
    const t = scene([x, 106.2, 1000], []);
    for (let i = 0; i < 60; i++) t.step();
    let furthest = -Infinity;
    for (let i = 0; i < 240; i++) {
      t.state.bvel[2] = Math.max(t.state.bvel[2], i < 120 ? 60 : 0);
      S.stepTruck(t.state, t.params, { ground: t.ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false }, t.dt);
      for (const f of faces) S.collideTruckFace(t.state, t.params, f, t.dt);
      S.postStepTruck(t.state, t.params, t.ground, t.dt);
      furthest = Math.max(furthest, t.state.pos[2]);
    }
    return furthest;
  };
  const stopped = run(1000);
  assert.ok(stopped < 1030, `the truck's centre reached z ${stopped}, past the wall`);
  // Beside the wall (its edge at x 1020, the truck 30 ft past it), nothing is in the way.
  const beside = run(1050);
  assert.ok(beside > 1060, `beside the wall the truck stopped at z ${beside}`);
});

test("a face takes its side from `outward`, and one with no area is none", () => {
  const f = S.createFace([0, 0, 0], [1, 0, 0], [0, 1, 0], [0, 0, -5])!;
  assert.deepEqual(f.normal.map((v) => v + 0), [0, 0, -1]);
  assert.equal(S.createFace([0, 0, 0], [1, 0, 0], [2, 0, 0]), null);
});

test("a box's contact is reported only when the truck touches it, not when it lands hard beside it (0x428bc0)", () => {
  // A fence 1 ft thick and 60 ft long, 10 ft high, its near face 4 ft beyond the truck's right side.
  const fence = S.createBox([1000 + 3.67 + 2 + 4.5, 105, 1000], [1, 10, 60], 0);
  const t = scene([1000, 116, 1000], [fence]);
  t.state.bvel[1] = -40; // a hard landing beside it
  let touches = 0;
  for (let i = 0; i < 90; i++) {
    S.stepTruck(t.state, t.params, { ground: t.ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false }, t.dt);
    if (S.collideTruckImmovableBox(t.state, t.params, fence, t.dt)) touches++;
    S.postStepTruck(t.state, t.params, t.ground, t.dt);
  }
  assert.equal(touches, 0, "the landing beside the fence is no contact with it");
  // Now slide sideways into it.
  let hardest = 0;
  for (let i = 0; i < 120 && !hardest; i++) {
    const right = t.state.matrix;
    t.state.bvel[0] = 20 * right[0];
    S.stepTruck(t.state, t.params, { ground: t.ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false }, t.dt);
    const hit = S.collideTruckImmovableBox(t.state, t.params, fence, t.dt);
    if (hit) hardest = Math.max(hardest, hit.speed + 1e-9);
    S.postStepTruck(t.state, t.params, t.ground, t.dt);
  }
  assert.ok(hardest > 1, `the truck sliding into the fence touches it, closing at ${hardest} ft/s`);
});
