/*
  Community Patch 4's rules on MTM2's step (OpenMTM2 docs/CP4_EXE_ANALYSIS.md 10; its author published no
  source code). Each test checks one rule read from the CP4 executable against MTM2's behaviour.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { cp4Sim as C, mtm2Sim as S } from "../src/index.ts";

type T3 = [number, number, number];

function scrapePoints(): T3[] {
  const out: T3[] = [];
  for (const z of [9.2, -9.2]) for (const x of [-3.67, 3.67]) for (const y of [0, 2.56, -1]) out.push([x, y, z]);
  return out;
}

function ground(rules: S.Mtm2Rules, heights = new Uint8Array(65536).fill(50)) {
  return S.createTerrainGround(S.createTerrain(heights), null, 0, null, rules);
}

function truck(g: S.Mtm2Ground, pos: T3, ctxExtra: Partial<S.StepContext> = {}) {
  const params = S.createTruckParams({ scrapePoints: scrapePoints() }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const state = S.createTruckState(pos, 0, S.GEAR.FIRST, params);
  const ctx: S.StepContext = { ground: g, human: true, difficulty: S.DIFFICULTY.INTERMEDIATE, sonicTrack: false, ...ctxExtra };
  const keys = { accelerate: false, brake: false, left: false, right: false };
  const step = (dt: number) => {
    S.applyKeyboard(state.controls, keys, { dt, autoShift: true, forwardSpeed: state.bvel[2], dragMode: false, segments: 0 });
    S.stepTruck(state, params, ctx, dt);
    S.postStepTruck(state, params, g, dt);
  };
  return { params, state, ctx, step };
}

test("the rule set: CP4's defaults, MTM2 underneath, and the classic-box variant", () => {
  assert.equal(C.CP4_RULES.id, "cp4");
  assert.equal(C.isCp4Rules("cp4"), true);
  assert.equal(C.isCp4Rules("mtm2"), false);
  // MTM2's own rules come through unchanged.
  for (const k of Object.keys(S.MTM2_RULES) as (keyof S.Mtm2Rules)[]) {
    if (k !== "id") assert.equal(C.CP4_RULES[k], S.MTM2_RULES[k], k);
  }
  assert.equal(C.CP4_RULES.tickS, 0xa3d / 65536);
  assert.equal(C.CP4_RULES.suspVelMaxFtPerSec, 20);
  assert.equal(C.CP4_RULES.terrainComprMaxFt, 6);
  assert.equal(C.CP4_RULES.aiGrip, 1.3);
  assert.equal(C.CP4_RULES.collisionMode, 1);
  assert.equal(C.cp4Rules("classic").collisionMode, 0);
  assert.equal(C.cp4Rules("triangles"), C.CP4_RULES);
  // The clamps stay with classic boxes (11.10).
  assert.equal(C.cp4Rules(0).terrainComprMaxFt, 6);
});

test("substeps: one 40 ms step offline, four of 10 ms online or when asked", () => {
  assert.deepEqual(C.cp4Substeps(C.CP4_RULES, false), { n: 1, dt: C.CP4_RULES.tickS });
  const on = C.cp4Substeps(C.CP4_RULES, true);
  assert.equal(on.n, 4);
  assert.ok(Math.abs(on.dt - C.CP4_RULES.tickS! / 4) < 1e-12);
  // No split when the tick is not more than 1.25 substeps, nor with the substep off.
  assert.equal(C.cp4Substeps({ ...C.CP4_RULES, substepS: 0.035 }, true).n, 1);
  assert.equal(C.cp4Substeps({ ...C.CP4_RULES, substepS: 0 }, true).n, 1);
  // Clamped to 2..8.
  assert.equal(C.cp4Substeps({ ...C.CP4_RULES, substepS: 0.001 }, true).n, 8);
});

test("at 40 ms ticks a dropped truck lands and comes to rest", () => {
  const g = ground(C.CP4_RULES);
  const { state, step } = truck(g, [4000, 108, 4000]);
  for (let i = 0; i < 200; i++) step(C.CP4_RULES.tickS!);
  assert.ok([...state.pos, ...state.bvel].every(Number.isFinite));
  assert.deepEqual(Array.from(state.bvel), [0, 0, 0]);
  assert.ok(state.tires.every((t) => t.onGround));
});

test("the suspension's extension rate is clamped to 20 ft/s", () => {
  let worst = 0, worstMtm2 = 0;
  for (const rules of [C.CP4_RULES, S.MTM2_RULES]) {
    const g = ground(rules);
    const { state, step } = truck(g, [4000, 140, 4000]);
    for (let i = 0; i < 180; i++) {
      step(1 / 60);
      for (const t of state.tires) {
        if (rules === C.CP4_RULES) worst = Math.max(worst, Math.abs(t.extensionRate));
        else worstMtm2 = Math.max(worstMtm2, Math.abs(t.extensionRate));
      }
    }
  }
  assert.ok(worstMtm2 > 20, `MTM2 lands harder than the clamp: ${worstMtm2}`);
  assert.ok(worst <= 20 + 1e-9, `${worst}`);
});

test("the terrain's penetration is capped at 6 ft: a buried truck rises less in one post-step", () => {
  const rise = (rules: S.Mtm2Rules) => {
    const g = ground(rules);
    const { params, state } = truck(g, [4000, 100 - 9, 4000]);
    const y0 = state.pos[1];
    S.postStepTruck(state, params, g, 1 / 60);
    return state.pos[1] - y0;
  };
  const cp4 = rise(C.CP4_RULES), mtm2 = rise(S.MTM2_RULES);
  assert.ok(cp4 < mtm2, `${cp4} < ${mtm2}`);
});

test("a computer truck grips 1.3 times harder offline, not online, and 1.5 times in drag races", () => {
  // Settle once under MTM2, then take one step from that same state under each rule set.
  const g0 = ground(S.MTM2_RULES);
  const settled = truck(g0, [4000, 100 + 3.5, 4000], { human: false });
  for (let i = 0; i < 240; i++) settled.step(1 / 60);
  const mu = (rules: S.Mtm2Rules, extra: Partial<S.StepContext>) => {
    const state = structuredClone(settled.state);
    const ctx: S.StepContext = { ...settled.ctx, ground: ground(rules), ...extra };
    S.stepTruck(state, settled.params, ctx, 1 / 60);
    return state.tires[0];
  };
  const base = mu(S.MTM2_RULES, { human: false });
  const off = mu(C.CP4_RULES, { human: false });
  const online = mu(C.CP4_RULES, { human: false, online: true });
  const human = mu(C.CP4_RULES, { human: true });
  assert.ok(base.mu > 0);
  assert.ok(Math.abs(off.mu / base.mu - 1.3) < 1e-9, `${off.mu / base.mu}`);
  assert.ok(Math.abs(online.mu - base.mu) < 1e-12);
  assert.ok(Math.abs(human.mu - base.mu) < 1e-12);
  // Rookie has no friction circle, so the grip limit is read as set.
  const rookie = { human: false, difficulty: S.DIFFICULTY.ROOKIE };
  const dragBase = mu(S.MTM2_RULES, { ...rookie, dragMode: true });
  const drag = mu(C.CP4_RULES, { ...rookie, dragMode: true });
  assert.ok(Math.abs(drag.mu - dragBase.mu) < 1e-12, "no aiGrip in drag races");
  // Beta 0.54: an offline drag on a classic world runs the new drag AI, with the player's grip.
  assert.ok(Math.abs(drag.grip - dragBase.grip) < 1e-12, `${drag.grip / dragBase.grip}`);
  // The classic drag AI, online or on a version 6 world, still grips 1.5 times harder.
  for (const extra of [{ online: true }, { v6World: true }]) {
    const classic = mu(C.CP4_RULES, { ...rookie, dragMode: true, ...extra });
    assert.ok(Math.abs(classic.grip / dragBase.grip - 1.5) < 1e-9, `${JSON.stringify(extra)} ${classic.grip / dragBase.grip}`);
  }
});

test("Sonic: a computer truck on Professional grips at 3.0 instead of 2.0", () => {
  const read = (rules: S.Mtm2Rules) => {
    const g = ground(rules);
    const { state, params, ctx } = truck(g, [4000, 100 + 3.5, 4000], { human: false, online: true, difficulty: S.DIFFICULTY.PROFESSIONAL, sonicTrack: true });
    for (let i = 0; i < 120; i++) { S.stepTruck(state, params, ctx, 1 / 60); S.postStepTruck(state, params, g, 1 / 60); }
    S.stepTruck(state, params, ctx, 1 / 60);
    return state.tires[0].mu;
  };
  assert.ok(Math.abs(read(C.CP4_RULES) / read(S.MTM2_RULES) - 1.5) < 1e-9);
});

test("a lake is deep water at the tire's bottom under CP4, at the ground otherwise", () => {
  const terrain = S.createTerrain(new Uint8Array(65536).fill(5)); // 10 ft
  const tiles = new Uint8Array(65536).fill(1);
  S.setTerrainLakes(terrain, tiles, new Float32Array([0, 14])); // lake 1 at 14 ft
  const map = S.createSurfaceMap(new Uint16Array(65536).fill(1), new Int32Array([100, 712]));
  const cp4 = S.createTerrainGround(terrain, map, 0, null, C.CP4_RULES);
  const mtm2 = S.createTerrainGround(terrain, map, 0, null, S.MTM2_RULES);
  // A tire bottom at 20 ft (on a prop) is above the lake: its texture under CP4, water under MTM2.
  assert.equal(cp4.surface(100, 20, 100), 712);
  assert.equal(mtm2.surface(100, 20, 100), 1300);
  // At 12 ft it is in the lake for both.
  assert.equal(cp4.surface(100, 12, 100), 1300);
});

test("at rest the truck is frozen only with three ground contacts", () => {
  // Flat ground: four wheels down, so CP4 still freezes it, as the drop test shows. Airborne it never does.
  const g = ground(C.CP4_RULES);
  const { state, params, ctx } = truck(g, [4000, 300, 4000]);
  state.bvel.fill(0);
  S.stepTruck(state, params, ctx, C.CP4_RULES.tickS!);
  // MTM2 would zero a velocity under 0.1 ft/s; CP4 keeps gravity's first step in the air.
  assert.ok(state.bvel[1] < 0, `${state.bvel[1]}`);
});

test("meshFullSupport: a tire on a surface model presses with its whole load along the face (beta 0.54 hotfix 4)", () => {
  const g = ground(C.CP4_RULES);
  const settled = truck(g, [4000, 108, 4000]);
  for (let i = 0; i < 200; i++) settled.step(C.CP4_RULES.tickS!);
  // Every wheel on a face tilted 60 degrees (a loop's wall coming up), held by a triangle prop.
  const n: T3 = [Math.sin(Math.PI / 3), Math.cos(Math.PI / 3), 0];
  const forces = (rules: S.Mtm2Rules, source: number, surface: boolean) => {
    const state = structuredClone(settled.state);
    for (const t of state.tires) { t.normal = [...n]; t.supportSource = source; t.supportSurface = surface; }
    S.stepTruck(state, settled.params, { ...settled.ctx, ground: ground(rules) }, C.CP4_RULES.tickS!);
    return state.tires.map((t) => ({ force: [...t.force], load: t.load }));
  };
  const plain = forces(C.CP4_RULES, 3, false);
  const full = forces(C.CP4_RULES, 3, true);
  // Only §14.6's normal term changes: n (n . M (0, load * (1 - n.y), 0)), in body axes.
  const m = settled.state.matrix;
  for (let i = 0; i < 4; i++) {
    const L = plain[i]!.load * (1 - n[1]);
    assert.ok(plain[i]!.load > 0);
    const lw: T3 = [m[1]! * L, m[4]! * L, m[7]! * L];
    const s1 = n[0] * lw[0] + n[1] * lw[1] + n[2] * lw[2];
    const w: T3 = [n[0] * s1, n[1] * s1, n[2] * s1];
    const expect = [0, 1, 2].map((k) => m[k]! * w[0] + m[3 + k]! * w[1] + m[6 + k]! * w[2]);
    for (let k = 0; k < 3; k++) assert.ok(Math.abs(full[i]!.force[k]! - plain[i]!.force[k]! - expect[k]!) < 1e-6, `tire ${i} axis ${k}`);
    assert.ok(Math.hypot(...expect) > 1);
  }
  // Not on a classic box or the terrain, nor with the key off.
  assert.deepEqual(forces(C.CP4_RULES, 2, true), plain);
  assert.deepEqual(forces({ ...C.CP4_RULES, triangles: { ...C.CP4_TRIANGLES, meshFullSupport: false } }, 3, true), plain);
  assert.equal(C.CP4_TRIANGLES.meshFullSupport, true);
});

test("beta 0.56: no automatic gearbox penalty, and Reverse pulls at 800 rpm or better while the truck still rolls forward", () => {
  const human = { human: true, autoShift: true, difficulty: 1, sonicTrack: false };
  assert.equal(S.deliveredTorque(2000, 1, { ...human, autoShiftTorque: C.CP4_RULES.autoShiftTorque }), S.engineTorque(2000));
  // Past the curve's peak the floor holds the torque up; below it, it changes nothing.
  assert.equal(S.deliveredTorque(6000, 0.5, { ...human, autoShift: false, floorRpm: 800 }), 0.5 * S.engineTorque(800));
  assert.equal(S.deliveredTorque(2000, 1, { ...human, autoShift: false, floorRpm: 800 }), S.engineTorque(2000));
  // Rolling forward in Reverse at 90 ft/s with the throttle down, CP4's truck slows harder; with it up, alike.
  const after = (rules: S.Mtm2Rules, throttle: number, gear: number = S.GEAR.REVERSE) => {
    const g = ground({ ...S.MTM2_RULES, autoShiftTorque: 1, reverseTorqueRpm: rules.reverseTorqueRpm });
    const t = truck(g, [1000, 106, 1000]);
    for (let i = 0; i < 60; i++) t.step(1 / 60);
    t.state.bvel[2] = 90;
    for (let i = 0; i < 40; i++) {
      t.state.controls.gear = gear; t.state.controls.throttle = throttle;
      S.stepTruck(t.state, t.params, t.ctx, 1 / 60);
      S.postStepTruck(t.state, t.params, g, 1 / 60);
    }
    return t.state.bvel[2];
  };
  assert.ok(after(C.CP4_RULES, 0.3) < after(S.MTM2_RULES, 0.3) - 0.01, `${after(C.CP4_RULES, 0.3)} ${after(S.MTM2_RULES, 0.3)}`);
  assert.equal(after(C.CP4_RULES, 0), after(S.MTM2_RULES, 0));
  assert.equal(after(C.CP4_RULES, 1, S.GEAR.FIRST), after(S.MTM2_RULES, 1, S.GEAR.FIRST));
});

test("beta 0.56: a sunk prop comes out of the ground as it travels, where MTM2's pops out at once", () => {
  const push = (rules: S.Mtm2Rules, sunkFt: number) => {
    const g = ground(rules);
    // Ground at 100 ft; a 4 ft crate whose foot is `sunkFt` under it, shoved sideways.
    const crate = S.createBox([1000, 100 + 2 - sunkFt, 1000], [4, 4, 4], 10);
    crate.bvel[0] = crate.vel[0] = 20;
    const y: number[] = [];
    for (let i = 0; i < 120; i++) {
      crate.bvel[0] = crate.vel[0] = 20;
      crate.rates.fill(0);
      S.stepBox(crate, g, 1 / 60); S.postStepBox(crate, g);
      y.push(crate.pos[1] - 100);
    }
    return { y, crate };
  };
  const old = push(S.MTM2_RULES, 1.5).y, now = push(C.CP4_RULES, 1.5);
  assert.ok(old[0] > 1.5, `retail lifts it out in one step: ${old[0]}`);
  assert.ok(now.y[0] < 0.8, `it stays down: ${now.y[0]}`);
  assert.ok(now.y[5] < 1.6 && now.y[5] > now.y[0], `then rises: ${now.y[5]}`);
  assert.ok(now.y[119] > 1.5, `and is out: ${now.y[119]}`);
  assert.equal(now.crate.sunk, null);
  // One that stands on the ground is stepped as before.
  assert.deepEqual(push({ ...S.MTM2_RULES, sunkProps: true }, 0.1).y, push(S.MTM2_RULES, 0.1).y);
});
