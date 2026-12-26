/* The host's wheel hook (docs/SIM_MTM2.md "A wheel hook"): not the game's, and nothing when it is absent or idle. */
import test from "node:test";
import assert from "node:assert/strict";
import { mtm2Sim as S } from "../src/index.ts";

type Hook = NonNullable<Parameters<typeof S.stepTruck>[2]["wheelHook"]>;

const heights = Uint8Array.from({ length: 65536 }, (_, k) => 60 + 5 * Math.sin((k % 256) * 0.5) + 5 * Math.cos((k >> 8) * 0.37));

function run(wheelHook: Hook | null, { y = 140, steps = 600, throttle = 1, brake = 0 } = {}) {
  const ground = S.createTerrainGround(S.createTerrain(heights), null, 0, null);
  const params = S.createTruckParams({}, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState([4000, y, 4000], 0.3, S.GEAR.FIRST, params);
  for (let i = 0; i < steps; i++) {
    state.controls.throttle = throttle;
    state.controls.brakeFront = state.controls.brakeRear = brake;
    state.controls.steer = Math.sin(i / 40) * 0.3;
    S.stepTruck(state, params, { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false, wheelHook }, 1 / 60);
    S.postStepTruck(state, params, ground, 1 / 60);
  }
  return state;
}

test("a hook that changes nothing leaves the step as it was, to the bit", () => {
  assert.deepEqual(run({ beforeDrive() {}, afterDrive() {} }), run(null));
});

test("beforeDrive is called for every wheel, afterDrive after it for those on the ground", () => {
  let last = -1, air = 0, ground = 0;
  run({
    beforeDrive(w) {
      assert.equal(w.wheel, (last + 1) % 4);
      last = w.wheel;
      if (w.onGround) ground++; else { air++; assert.equal(w.roadSpeed, 0); }
      assert.equal(w.torqueRpm, w.rpm);
      assert.equal(w.torqueScale, 1);
    },
    afterDrive(w, f) {
      assert.equal(w.wheel, last);
      assert.ok(w.onGround);
      assert.ok(Math.abs(f.force) <= f.limit + 1e-9);
      assert.equal(f.gripScale, 1);
      ground--;
    },
  });
  assert.ok(air > 0);
  assert.equal(ground, 0);
});

test("the torque factor and the force, spin and grip given back are used", () => {
  const speed = (hook: Hook | null) => run(hook, { steps: 200 }).bvel[2];
  assert.ok(speed({ beforeDrive(w) { w.torqueScale = 0; }, afterDrive() {} }) < speed(null) / 2);
  const s = run({ beforeDrive() {}, afterDrive(_w, f) { f.force = 0; f.spin = 7; f.gripScale = 0; } }, { steps: 200 });
  for (const t of s.tires) if (t.onGround) { assert.equal(t.spin, 7); assert.equal(t.grip, 0); }
  assert.ok(s.tires.some((t) => t.onGround));
});

test("a brake in the air slows the engine as the game's own brake does", () => {
  const hook: Hook = { beforeDrive(w) { w.brake = 1; }, afterDrive() {} };
  assert.equal(run(hook, { y: 4000, steps: 30, throttle: 0 }).rpm, run(null, { y: 4000, steps: 30, throttle: 0, brake: 1 }).rpm);
});
