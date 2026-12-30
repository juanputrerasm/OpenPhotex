/*
  Community Patch 4 beta 0.56's loops of boxes, edge limit and modern ramp changes (src/sim/cp4/box-loops.ts,
  modern-ramp.ts, mtm2/collide/edges.ts; OpenMTM2 docs/CP4_056_FEATURES.md 5.3).
*/
import test from "node:test";
import assert from "node:assert/strict";
import { mtm2Sim as S, cp4Sim as C } from "../src/index.ts";

type T3 = [number, number, number];
const scrape: T3[] = [];
for (const z of [9.2, -9.2]) for (const x of [-3.67, 3.67]) for (const y of [0, 2.56, -1]) scrape.push([x, y, z]);
const R = 45, CY = 100 + R, CZ = 1000;

/** Plates 1 ft thick around a level axis along x, the first `from` degrees from the floor, facing in. */
function ring(count: number, from: number, step: number, type = 0): S.SimBox[] {
  const long = 2 * (R + 1) * Math.tan((step * Math.PI) / 360) + 0.4;
  return Array.from({ length: count }, (_, i) => {
    const b = S.createBox([0, 0, 0], [60, 1, long], 0, [((from + i * step) * Math.PI) / 180, 0, 0]);
    const n = [b.matrix[1]!, b.matrix[4]!, b.matrix[7]!];
    b.type = type;
    b.pos = [1000, CY - n[1]! * (R + 0.5), CZ - n[2]! * (R + 0.5)];
    return b;
  });
}

test("a closed ring of flat boxes is a loop, marked on its inner side", () => {
  const boxes = ring(24, 0, 15);
  assert.equal(C.markBoxLoops(boxes).length, 24);
  for (const b of boxes) {
    const n = [b.matrix[1]!, b.matrix[4]!, b.matrix[7]!];
    assert.ok(C.onLoopSide(b, n), "inner side");
    assert.ok(!C.onLoopSide(b, n.map((v) => -v)), "outer side");
    assert.ok(!C.onLoopSide(b, [1, 0, 0]), "edge");
  }
});

test("what is no loop is not marked", () => {
  assert.equal(C.markBoxLoops(ring(13, 90, 15)).length, 0, "an arch has no floor");
  assert.equal(C.markBoxLoops(ring(7, -45, 15)).length, 0, "a dip has no roof");
  assert.equal(C.markBoxLoops(ring(8, 0, 45)).length, 0, "turned 45 degrees");
  assert.equal(C.markBoxLoops(ring(24, 0, 15, 10)).length, 0, "moving objects");
  assert.equal(C.markBoxLoops(ring(24, 0, 15).filter((_, i) => i % 2 === 0)).length, 0, "gaps");
  const heavy = ring(24, 0, 15);
  for (const b of heavy) b.mass = 10;
  assert.equal(C.markBoxLoops(heavy).length, 0, "pushable boxes");
});

/** A truck sent into the loop at `speed`: how far up it is still on its wheels, degrees from the floor. */
function drive(marked: boolean, speed: number): number {
  const ground = S.createTerrainGround(S.createTerrain(new Uint8Array(65536).fill(50)), null, 0, null);
  const params = S.createTruckParams({ scrapePoints: scrape }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const boxes = ring(24, 0, 15);
  if (marked) C.markBoxLoops(boxes);
  const s = S.createTruckState([1000, 106, 1000], 0, S.GEAR.FIRST, params);
  const ctx = { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false }, dt = 1 / 60;
  let best = 0;
  const step = () => {
    S.stepTruck(s, params, ctx, dt);
    for (const b of boxes) S.collideTruckImmovableBox(s, params, b, dt);
    S.postStepTruck(s, params, ground, dt);
  };
  for (let i = 0; i < 60; i++) step();
  s.bvel[2] = speed;
  for (let i = 0; i < 240; i++) {
    step();
    if (!s.tires.some((t) => t.supportSource === 2)) continue;
    const at = (Math.atan2(s.pos[2] - CZ, CY - s.pos[1]) * 180) / Math.PI;
    if (Math.abs(at - best) < 90) best = Math.max(best, at);
  }
  return best;
}

test("a marked loop carries a truck over its top; the same boxes unmarked do not", () => {
  const loop = drive(true, 130), plain = drive(false, 130);
  assert.ok(loop > 150, `reached ${loop}`);
  assert.ok(plain < loop - 20, `unmarked ${plain}, marked ${loop}`);
});

test("the camera's line stops where it enters a marked box", () => {
  const plates = C.markBoxLoops(ring(24, 0, 15));
  const f = C.loopPlatesHit(plates, [1000, CY, CZ], [1000, CY - 2 * R, CZ])!;
  assert.ok(Math.abs(f - 0.5) < 1e-9, `${f}`);
  assert.equal(C.loopPlatesHit(plates, [1000, CY, CZ], [1000, CY - R * 0.9, CZ]), null, "short of it");
  assert.equal(C.loopPlatesHit(plates, [1000, CY - R - 0.5, CZ], [1000, CY - R - 20, CZ]), null, "from inside a plate");
  assert.ok(Math.abs(C.loopPlatesHit(plates, [1000 + 8192, CY, CZ], [1000 + 8192, CY - 2 * R, CZ], 8192)! - 0.5) < 1e-9, "round the world");
  assert.equal(C.loopPlatesHit([], [0, 0, 0], [1, 1, 1]), null);
});

test("CommPatch4's rules look for loops and limit the edges; classic collision only the edges", () => {
  assert.equal(C.CP4_RULES.boxLoops, true);
  assert.equal(C.CP4_RULES.edgeDepthRadii, 2);
  assert.equal(C.CP4_CLASSIC_RULES.boxLoops, false);
  assert.equal(C.CP4_CLASSIC_RULES.edgeDepthRadii, 2);
  assert.equal(S.MTM2_RULES.boxLoops, undefined);
  assert.equal(S.MTM2_RULES.edgeDepthRadii, undefined);
});

test("an edge met at a glancing angle moves the wheel no more than two tire radii", () => {
  const params = S.createTruckParams({ scrapePoints: scrape }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const r = params.tireRadiusFt;
  const moved = (maxDepthRadii?: number) => {
    const s = S.createTruckState([0, 0, 0], 0, S.GEAR.FIRST, params);
    for (const [i, t] of s.tires.entries()) for (let k = 0; k < 3; k++) t.hub[k] = params.hubs[i]![k]!;
    const hub = s.tires[0]!.hub;
    // A level edge at 45 degrees to the axle, just inside the bottom of the tread, met sideways and barely from above.
    s.bvel[0] = 21; s.bvel[1] = -0.02; s.bvel[2] = -21;
    const y = hub[1] - r * 0.95, z = hub[2];
    const obstacle = { pos: [0, 0, 0], matrix: [1, 0, 0, 0, 1, 0, 0, 0, 1], vel: [0, 0, 0], rates: [0, 0, 0] };
    S.edgeAgainstTruck([hub[0] - 4, y, z - 4], [hub[0] + 4, y, z + 4], obstacle, s, params, S.createEdgeState(),
      { groundNormal: () => [0, 1, 0], dt: 1 / 60, maxDepthRadii });
    return Math.hypot(s.pos[0]!, s.pos[1]!, s.pos[2]!);
  };
  const free = moved(), held = moved(2);
  assert.ok(free > 2 * r + 0.2, `free ${free}`);
  assert.ok(Math.abs(held - (2 * r + 0.2)) < 1e-9, `held ${held}`);
});

/** A truck in the air over the lip of a ramp 64 ft long and 16 ft high, rear axle `past` ft past it, falling nose. */
function overLip(o: { past?: number; pitch?: number; values?: T3; rearOn?: boolean; frontOn?: boolean; y?: number }) {
  const params = S.createTruckParams({ scrapePoints: scrape }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const ramp = S.createRamp({ positionFt: [1000, 100, 1000], theta: 0, phi: 0, psi: 0, sizeFt: [64, 40, 16], mass: 0, modernRamp: o.values ?? [100, 150, 100] })!;
  const rearZ = params.hubs[2][2];
  const s = S.createTruckState([1000, o.y ?? 125, 1032 + (o.past ?? params.tireRadiusFt + 1) - rearZ], 0, S.GEAR.FIRST, params);
  if (o.pitch) { S.eulerToMatrix(o.pitch, 0, 0, s.matrix); s.euler[0] = o.pitch; }
  const v: T3 = [0, 5, 60], M = s.matrix;
  for (let k = 0; k < 3; k++) s.bvel[k] = M[k]! * v[0] + M[3 + k]! * v[1] + M[6 + k]! * v[2];
  s.rates[1] = 0.5;
  for (const t of s.tires) t.compression = 0;
  if (o.rearOn) s.tires[2].compression = 0.2;
  if (o.frontOn) s.tires[0].compression = 0.2;
  const m = C.createModernRampState();
  m.held = ramp; m.overFoot = true;
  C.stepModernRamps(m, s, params, [ramp], () => 100, 1 / 60);
  return { held: !!m.held, up: S.bodyToWorld(s.matrix, s.bvel, [0, 0, 0])[1]!, rate: s.rates[1]! };
}

test("modern ramps: a rear axle on something level with the lip still leaves the ramp, launched by its own values only", () => {
  const free = overLip({});
  assert.ok(!free.held && free.up > 5 + 5, `launched ${free.up}`);
  assert.ok(Math.abs(free.rate) < 1e-12, "the nose stops dropping");
  assert.deepEqual(overLip({ rearOn: true }), free, "on a box behind the lip");
  const plain = overLip({ rearOn: true, values: [100, 100, 100] });
  assert.ok(!plain.held && Math.abs(plain.up - 5) < 1e-9 && plain.rate === 0.5, "100, 100, 100 is left alone");
  const low = overLip({ rearOn: true, y: 112 });
  assert.ok(!low.held && Math.abs(low.up - 5) < 1e-9 && low.rate === 0.5, "well under the lip it has only left");
  const front = overLip({ rearOn: true, frontOn: true });
  assert.ok(!front.held && Math.abs(front.up - 5) < 1e-9, "both axles down");
});

test("modern ramps: a truck standing on end is let go of without a launch", () => {
  const steep = overLip({ pitch: -1.3, y: 140 });
  assert.ok(!steep.held && Math.abs(steep.up - 5) < 1e-9 && steep.rate === 0.5, JSON.stringify(steep));
});

test("modern ramps: the slope is read from the tires where they stand on something the ground does not know", () => {
  const params = S.createTruckParams({ scrapePoints: scrape }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const rate = (raised: number, rearDown: boolean) => {
    const base = 100 + raised;
    const ramp = S.createRamp({ positionFt: [1000, base, 1000], theta: 0, phi: 0, psi: 0, sizeFt: [64, 40, 16], mass: 0, modernRamp: [100, 100, 100] })!;
    // Level, the front axle 1 ft onto the ramp and the rear one behind its foot, all at the height of the foot.
    const s = S.createTruckState([1000, base, 969 - params.hubs[0][2]], 0, S.GEAR.FIRST, params);
    s.pos[1] = base + params.tireRadiusFt - s.axles[0].travel;
    s.bvel[2] = 60;
    for (const t of s.tires) t.compression = 0;
    s.tires[0].compression = 0.2;
    if (rearDown) s.tires[2].compression = 0.2;
    const m = C.createModernRampState();
    C.stepModernRamps(m, s, params, [ramp], (x, z) => S.rampHeightAt(ramp, x, z) ?? 100, 1 / 60);
    assert.ok(m.held && m.overFoot);
    return m.rate!;
  };
  // On the ground's own height, on a deck 10 ft up, and in the air behind a ramp standing 10 ft up: the same small rise.
  const even = rate(0, true);
  assert.ok(even >= 0 && even < 1.5, `${even}`);
  assert.ok(Math.abs(rate(10, true) - even) < 1e-6, `${rate(10, true)}`);
  assert.ok(Math.abs(rate(10, false) - even) < 1e-6);
});
