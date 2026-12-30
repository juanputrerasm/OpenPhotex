/* The host's own driveline (docs/SIM_MTM2.md "A driveline of the host's own"): not the game's. */
import test from "node:test";
import assert from "node:assert/strict";
import { mtm2Sim as S } from "../src/index.ts";

type Hook = NonNullable<Parameters<typeof S.stepTruck>[2]["driveline"]>;

function run(driveline: Hook | null, { steps = 300, heading = 0.3, slope = 0, throttle = 1 } = {}) {
  const heights = Uint8Array.from({ length: 65536 }, (_, k) => 60 + slope * (k >> 8) / 4);
  const ground = S.createTerrainGround(S.createTerrain(heights), null, 0, null);
  const params = S.createTruckParams({}, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState([4000, ground.height(4000, 4000) + 5, 4000], heading, S.GEAR.FIRST, params);
  for (let i = 0; i < steps; i++) {
    state.controls.throttle = throttle;
    S.stepTruck(state, params, { ground, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false, driveline }, 1 / 60);
    S.postStepTruck(state, params, ground, 1 / 60);
  }
  return state;
}

test("a driveline takes the place of the gearbox, the engine and the tires' forces", () => {
  const coast = run({ drive() {} });
  assert.equal(coast.controls.gear, S.GEAR.FIRST);
  assert.ok(Math.hypot(coast.bvel[0], coast.bvel[2]) < 0.5, "nothing drives it");
  const driven = run({ drive(t) { t.gear = 8; t.rpm = 4321; t.driving = true; for (const w of t.wheels) { w.spin = 9; if (w.onGround) w.force = 500; } } });
  assert.equal(driven.controls.gear, 8);
  assert.equal(driven.rpm, 4321);
  assert.ok(driven.tires.every((t) => t.spin === 9));
  // 2000 lb on the truck's mass for five seconds, less the drag.
  assert.ok(driven.bvel[2] > 15 && driven.bvel[2] < 35, String(driven.bvel[2]));
});

test("a side force pushes the truck sideways and a pitch moment lifts the nose", () => {
  const side = run({ drive(t) { t.driving = true; for (const w of t.wheels) if (w.onGround) w.sideForce = 200; } }, { steps: 120, heading: 0 });
  assert.ok(side.bvel[0] > 1);
  const nose = (pitchMoment: number) => run({ drive(t) { t.pitchMoment = pitchMoment; } }, { steps: 120 }).matrix[5];
  assert.ok(Math.abs(nose(-4000) - nose(0)) > 0.005);
});

test("on a slope the wheels are told the speed the step would end with, so a hold can stop it", () => {
  const hold: Hook = { drive(t) {
    const down = t.wheels.filter((w) => w.onGround).length;
    for (const w of t.wheels) if (w.onGround) { w.force = -w.roadSpeed * t.massSlug / t.dt / down; w.sideForce = -w.sideSpeed * t.massSlug / t.dt / down; }
  } };
  const free = run({ drive() {} }, { slope: 8, heading: 0, steps: 240 }), held = run(hold, { slope: 8, heading: 0, steps: 240 });
  assert.ok(Math.hypot(free.pos[0] - 4000, free.pos[2] - 4000) > 5);
  assert.ok(Math.hypot(held.pos[0] - 4000, held.pos[2] - 4000) < 1);
});
