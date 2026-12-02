/*
  Community Patch 4 beta 0.54 hotfix 2's keyframed collision shapes (OpenMTM2 docs/CP4_EXE_ANALYSIS.md 20; its author
  published no source code): a synthetic animated cube (two frames, 2 ft apart in height), its pose on the 16.16 clock,
  hits where it is now, the surface's velocity, the entry side; and a truck riding a moving deck.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { cp4Sim as C, mtm2Sim as S } from "../src/index.ts";

type T3 = [number, number, number];

/** The 12 triangles of a box centred on `c`, half extents h. */
function boxTris(h: T3, c: T3 = [0, 0, 0]): number[] {
  const [x, y, z] = h;
  const v: T3[] = [[-x, -y, -z], [x, -y, -z], [x, y, -z], [-x, y, -z], [-x, -y, z], [x, -y, z], [x, y, z], [-x, y, z]];
  const quads = [[0, 3, 2, 1], [4, 5, 6, 7], [0, 4, 7, 3], [1, 2, 6, 5], [3, 7, 6, 2], [0, 1, 5, 4]];
  const out: number[] = [];
  for (const [a, b, cc, d] of quads) for (const t of [[a, b, cc], [a, cc, d]]) for (const k of t) out.push(v[k]![0] + c[0], v[k]![1] + c[1], v[k]![2] + c[2]);
  return out;
}

/** One second a frame, 16.16. */
const SECOND = 65536;
const near = (a: number, b: number, eps = 1e-6) => Math.abs(a - b) <= eps;

/** A 4 ft cube, frame 0 centred at the origin, frame 1 2 ft higher. */
function cube() {
  return C.buildKeyframedShape([boxTris([2, 2, 2]), boxTris([2, 2, 2], [0, 2, 0])], SECOND)!;
}

test("the pose: CP4's frames and 16.16 Catmull-Rom weights", () => {
  const p0 = C.keyframePose(0, 4, SECOND);
  assert.deepEqual(p0.frames, [3, 0, 1, 2]);
  assert.deepEqual(p0.weights, [0, 65536, 0, 0]);
  // Half way through frame 1: t = 0.5, the cubic's -1/16, 9/16, 9/16, -1/16.
  const half = C.keyframePose(SECOND * 1.5, 4, SECOND);
  assert.deepEqual(half.frames, [0, 1, 2, 3]);
  assert.deepEqual(half.weights, [-4096, 36864, 36864, -4096]);
  // The last frame wraps to the first two; the counter runs mod frames x frame time.
  const last = C.keyframePose(SECOND * (4 + 3.25), 4, SECOND);
  assert.equal(last.counter, SECOND * 3.25);
  assert.deepEqual(last.frames, [2, 3, 0, 1]);
  assert.equal(last.weights.reduce((a, b) => a + b, 0) <= 65536, true);
  assert.ok(last.weights.reduce((a, b) => a + b, 0) >= 65532);
});

test("the shape: swept bounds, its grid, one closed part, posed between the frames", () => {
  const s = cube();
  // The tops run 2..4 ft: widened by max(0.25, 0.25 x 2) = 0.5.
  assert.ok(near(s.max[1], 4.5) && near(s.min[1], -2.5), `${s.min[1]} ${s.max[1]}`);
  assert.ok(near(s.max[0], 2.25), `${s.max[0]}`);
  assert.ok(C.shapeUsable(s) && s.grid);
  assert.equal(s.partCount, 1);
  assert.equal(s.partClosed[0], 1);
  // Two frames on the spline: half way the cube is 1 ft up.
  C.poseKeyframedShape(s, SECOND / 2);
  const hit = C.rayQuery(s, [0.3, 10, 0.2], [0, -1, 0], 20)!;
  assert.ok(near(hit.t, 10 - 3, 1e-3), `top at ${10 - hit.t}`);
  // A flat animated plate still collides by its triangles (the gate skips the hull).
  const plate = C.buildKeyframedShape([[0, 0, 0, 4, 0, 0, 4, 0, 4], [0, 1, 0, 4, 1, 0, 4, 1, 4]], SECOND)!;
  assert.ok(C.shapeUsable(plate));
});

test("the surface's velocity: the motion over one tick, none across a jump", () => {
  const s = cube();
  const at = SECOND / 4;
  C.poseKeyframedShape(s, at);
  C.poseKeyframedShape(s, at + C.KF_TICK);
  const top = C.rayQuery(s, [0.5, 10, 0.5], [0, -1, 0], 20)!;
  const v = C.keyframedPointVelocity(s, top.tri, top.point);
  // On the two-frame loop the frames are [1, 0, 1, 0]: the cube stands 2 (w0 + w2) ft up.
  const y = (c: number) => { const w = C.keyframePose(c, 2, SECOND).weights; return 2 * (w[0] + w[2]) / 65536; };
  const expected = (y(at + C.KF_TICK) - y(at)) / 0.04;
  assert.ok(near(v[1], expected, 1e-4), `${v[1]} vs ${expected}`);
  assert.ok(v[1] > 0 && near(v[0], 0) && near(v[2], 0));
  // A clock that did not move on by one tick: nothing moves.
  C.poseKeyframedShape(s, at + 10 * C.KF_TICK);
  const still = C.keyframedPointVelocity(s, top.tri, top.point);
  assert.deepEqual(still.map((x) => x + 0), [0, 0, 0]);
});

test("inside a part, the swept crossing and the entry side", () => {
  const s = cube();
  C.poseKeyframedShape(s, 0);
  assert.equal(C.keyframedInside(s, 0, [0.1, 0.2, 0.3]), true);
  assert.equal(C.keyframedInside(s, 0, [0.1, 3, 0.3]), false);
  // A point dropping through the top (y = 2) from above: the top face, from its front.
  const hit = C.keyframedSweep(s, [0.5, 3, 0.5], [0.5, 1, 0.5], false)!;
  assert.ok(hit && hit.side === 1 && near(hit.s, 0.5));
  const n = C.keyframedEntryPlane(s, hit.tri, hit.side, [0.5, 1, 0.5])!;
  assert.deepEqual(n.normal.map((x) => Math.round(x) + 0), [0, 1, 0]);
  assert.ok(near(n.depth, 1));
  // The tracker keeps the face it came in by, even once the bottom is nearer.
  const tr = C.createKfTracker();
  assert.equal(C.updateKfTracker(s, tr, 1, [0.5, 3, 0.5]), false);
  assert.equal(C.updateKfTracker(s, tr, 2, [0.5, 1.5, 0.5]), true);
  assert.equal(C.updateKfTracker(s, tr, 3, [0.5, -1.5, 0.5]), true);
  const deep = C.keyframedEntryContact(s, tr.tri, tr.side, tr.part, [0.5, -1.5, 0.5])!;
  assert.deepEqual(deep.normal.map((x) => Math.round(x) + 0), [0, 1, 0]);
  // Capped at the part's thickness along the face (4 ft).
  assert.ok(near(deep.depth, 3.5), `${deep.depth}`);
  // Out of the part: forgotten.
  assert.equal(C.updateKfTracker(s, tr, 4, [0.5, 5, 0.5]), false);
  assert.equal(tr.part, -1);
  // A frame missed: no sweep, so no entry.
  const late = C.createKfTracker();
  C.updateKfTracker(s, late, 10, [0.5, 3, 0.5]);
  assert.equal(C.updateKfTracker(s, late, 12, [0.5, 1.5, 0.5]), false);
  // The part's plane: the entry whose worst depth over every probe in it is least.
  const a = { ...C.createKfTracker(), valid: true, tri: hit.tri, side: 1, part: 0, last: [0.5, 1.5, 0.5] as T3 };
  const side = C.keyframedSweep(s, [3, 0, 0.5], [1.5, 0, 0.5], false)!;
  const b = { ...C.createKfTracker(), valid: true, tri: side.tri, side: side.side, part: 0, last: [1.5, 0, 0.5] as T3 };
  const plane = C.keyframedPartEntry(s, [a, b], 0)!;
  assert.equal(plane.tri, side.tri, "the side face: its worst depth 2.5 against the top's 2");
});

test("contacts on a moving surface: the solver's friction is against the surface", () => {
  const body = {
    pos: [0, 0, 0], matrix: [1, 0, 0, 0, 1, 0, 0, 0, 1], bvel: [0, 0, 5], rates: [0, 0, 0],
    points: [0, -1, 0], depths: [0.01], normals: [0, 1, 0], contactCount: 1, impactForce: 0,
  };
  const ground = S.createTerrainGround(S.createTerrain(new Uint8Array(65536).fill(50)), null, 0, null, C.CP4_RULES);
  const run = (contactVel?: number[]) => S.solveHullContacts({ ...body, ...(contactVel ? { contactVel } : {}) }, [3000, 3000, 3000], ground, [0, -320, 0], 10, 320, 0.04);
  const still = run();
  const riding = run([0, 0, 5]);
  assert.ok(still.force[2] < -1, `braked along z: ${still.force[2]}`);
  assert.ok(Math.abs(riding.force[2]) < 1e-9, `no slide on a surface moving with it: ${riding.force[2]}`);
  // A zero surface velocity is the game's own arithmetic.
  assert.deepEqual(run([0, 0, 0]), still);
});

test("a truck on a keyframed deck: its support carries the deck's velocity", () => {
  const ride = (rules: S.Mtm2Rules) => {
    const ground = S.createTerrainGround(S.createTerrain(new Uint8Array(65536).fill(50)), null, 0, null, rules);
    const params = S.createTruckParams({}, { difficulty: S.DIFFICULTY.INTERMEDIATE });
    // A 40 x 10 x 40 deck whose two frames are 16 ft apart along x, 4 s a frame: 6 ft/s half way through a frame,
    // where the 250th tick (10 s) is.
    const box = S.createBox([1000, 105, 1000], [40, 10, 40], 0);
    box.type = 0;
    const kf = C.buildKeyframedShape([boxTris([20, 5, 20], [-8, 0, 0]), boxTris([20, 5, 20], [8, 0, 0])], 4 * SECOND)!;
    box.shape = kf;
    const state = S.createTruckState([1000, 122, 1000], 0, S.GEAR.FIRST, params);
    const ctx: S.StepContext = { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
    let clock = 0;
    C.poseKeyframedShape(kf, clock);
    for (let i = 0; i < 250; i++) {
      clock += C.KF_TICK;
      C.poseKeyframedShape(kf, clock);
      S.stepTruck(state, params, ctx, 0.04);
      S.collideTruckBox(state, params, box, 0.04, rules);
      S.postStepTruck(state, params, ground, 0.04);
    }
    return state;
  };
  const state = ride(C.CP4_RULES);
  assert.ok(state.tires.every((t) => t.onGround && t.supportSource === 3), "on the deck");
  const sv = state.supportVel!;
  // Up to a 1/65536 wobble a tick: CP4's truncated weights do not always add up to 1.
  for (let i = 0; i < 4; i++) assert.ok(near(sv[i * 3], 6, 0.05) && near(sv[i * 3 + 1], 0, 0.01), `tire ${i}: ${[...sv.slice(i * 3, i * 3 + 3)]}`);
  // Without kfSurfaceVel the deck still holds the truck up, and no surface moves.
  const off = ride({ ...C.CP4_RULES, triangles: { ...C.CP4_TRIANGLES, kfSurfaceVel: false } } as S.Mtm2Rules);
  assert.ok(off.tires.every((t) => t.supportSource === 3));
  assert.ok(!off.supportVel || off.supportVel.every((v) => v === 0));
});
