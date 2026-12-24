/*
  Community Patch 4 beta 0.55's modern ramps (src/sim/cp4/modern-ramp.ts; OpenMTM2 docs/CP4_EXE_ANALYSIS.md 25.2).
*/
import test from "node:test";
import assert from "node:assert/strict";
import { mtm2Sim as S, cp4Sim as C } from "../src/index.ts";

type T3 = [number, number, number];
const scrape: T3[] = [];
for (const z of [9.2, -9.2]) for (const x of [-3.67, 3.67]) for (const y of [0, 2.56, -1]) scrape.push([x, y, z]);

/** A truck sent up a 64 ft long, 16 ft high ramp at 60 ft/s over flat ground: its flight, or null values without one. */
function jump(modernRamp?: T3) {
  const ground = S.createTerrainGround(S.createTerrain(new Uint8Array(65536).fill(50)), null, 0, null);
  const params = S.createTruckParams({ scrapePoints: scrape }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const ramp = S.createRamp({ positionFt: [1000, 100, 1100], theta: 0, phi: 0, psi: 0, sizeFt: [64, 40, 16], mass: 0, modernRamp })!;
  ground.ramps.push(ramp);
  const s = S.createTruckState([1000, 106, 1000], 0, S.GEAR.FIRST, params);
  const ctx = { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false };
  const m = C.createModernRampState(), dt = 1 / 60;
  const step = () => { S.stepTruck(s, params, ctx, dt); S.postStepTruck(s, params, ground, dt); C.stepModernRamps(m, s, params, [ramp], (x, z) => ground.height(x, z), dt); };
  for (let i = 0; i < 120; i++) step();
  s.bvel[2] = 60;
  let top = -Infinity, air = 0, left: { pitch: number; rate: number; up: number } | null = null, held = false;
  for (let i = 0; i < 400; i++) {
    const was = !!m.held;
    step();
    held ||= !!m.held;
    top = Math.max(top, s.pos[1]);
    const flying = s.tires.every((t) => !(t.compression > 0));
    if (flying && s.pos[2] > 1132) air++;
    if (was && !m.held && flying) left = { pitch: -s.euler[0], rate: -s.rates[1], up: S.bodyToWorld(s.matrix, s.bvel, [0, 0, 0])[1] };
    if (left && !flying) break;
  }
  return { top, air, left, held };
}

test("a ramp with no M block never holds the truck; with one it holds it and lets go once in the air", () => {
  const plain = jump(), modern = jump([100, 100, 100]);
  assert.equal(plain.held, false);
  assert.ok(modern.held && modern.left, "held, then let go");
  // Its nose stays near the slope (14 degrees) where the plain ramp's nose has begun to drop, and it is not dropping.
  assert.ok(modern.left!.rate >= -1e-9, `nose rate ${modern.left!.rate}`);
  assert.ok(Math.abs(modern.left!.pitch - Math.atan(16 / 64)) < 0.1, `nose ${modern.left!.pitch}`);
});

test("the values: a higher centre jumps higher, front lifts the nose, rear drops it", () => {
  const even = jump([100, 100, 100]).left!, high = jump([100, 150, 100]).left!, low = jump([100, 50, 100]).left!;
  assert.ok(high.up > even.up + 3 && low.up < even.up - 3, `${low.up} ${even.up} ${high.up}`);
  assert.ok(Math.abs(high.rate - even.rate) < 1e-9, "the centre does not turn it");
  assert.ok(jump([130, 100, 100]).left!.rate > even.rate + 0.05);
  assert.ok(jump([100, 100, 130]).left!.rate < even.rate - 0.05);
});

test("the launch's arithmetic", () => {
  // Axles 8 ft either way; positive pitch is nose down, so the front's arm is -8.
  assert.equal(C.modernRampLaunch([100, 100, 100], 5, 5, -8, 8, 10), null);
  assert.equal(C.modernRampLaunch([150, 100, 100], 5, 5, -8, 8, 0), null, "not going up the ramp");
  assert.deepEqual(C.modernRampLaunch([150, 100, 150], 5, 5, -8, 8, 10), { up: 10, pitch: -0 });
  assert.deepEqual(C.modernRampLaunch([150, 100, 100], 5, 5, -8, 8, 10), { up: 7.5, pitch: -5 / 16 });
  assert.deepEqual(C.modernRampLaunch([100, 150, 100], 5, 5, -8, 8, 10), { up: 10, pitch: -0 });
});
