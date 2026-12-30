/*
  Trucks as bodies with weights: `contactTrucks`, the host's choice in the place of `collideTrucks`.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { mtm2Sim as S } from "../src/index.ts";

type T3 = [number, number, number];
/** BIGFOOT's hull points. */
const hull: T3[] = [
  [-3.67, 0, 9.2], [3.67, 0, 9.2], [-3.67, 2.56, 9.2], [3.67, 2.56, 9.2],
  [-2.61, 5.23, 1.89], [2.61, 5.23, 1.89], [-2.14, 5.23, -0.8], [2.1, 5.23, -0.8],
  [-3.67, 2.82, -9.2], [3.67, 2.82, -9.2], [-3.67, 0, -9.2], [3.67, 0, -9.2],
];

function truck(pos: T3, heading: number, speed: number) {
  const p = S.createTruckParams({ scrapePoints: hull }, { difficulty: S.DIFFICULTY.INTERMEDIATE });
  const s = S.createTruckState(pos, heading, S.GEAR.FIRST, p);
  s.bvel[2] = speed;
  // A step leaves the hull's points here.
  hull.flat().forEach((v, i) => { s.points[i] = v; });
  return { s, p };
}
const headOn = () => [truck([1000, 106, 1000], 0, 30), truck([1000.5, 106, 1018], Math.PI, 20)] as const;
const worldZ = (t: ReturnType<typeof truck>) => { const m = t.s.matrix, v = t.s.bvel; return m[6] * v[0] + m[7] * v[1] + m[8] * v[2]; };
const energy = (t: ReturnType<typeof truck>, m: number) => {
  const [roll, pitch, yaw] = t.p.inertia, [x, y, z] = t.s.rates, k = m / t.p.massSlug;
  return (m * t.s.bvel.reduce((n, v) => n + v * v, 0) + k * (roll * x * x + pitch * y * y + yaw * z * z)) / 2;
};

test("a head-on hit keeps the momentum, gains no energy and moves the heavier truck less", () => {
  const [a, b] = headOn(), masses = [600, 200] as const;
  const before = 600 * worldZ(a) + 200 * worldZ(b), had = energy(a, 600) + energy(b, 200);
  const kinds = new Set<number>();
  const met = S.contactTrucks(a, b, masses, (c) => {
    kinds.add(c.kind);
    assert.ok(c.closing > 0);
    assert.deepEqual(c.masses, [600, 200], "in the order given, whichever truck's point it is");
  });
  assert.ok(met.hull && met.impulse > 0 && kinds.has(0));
  assert.ok(Math.abs(600 * worldZ(a) + 200 * worldZ(b) - before) < 1e-6 * Math.abs(before) + 1e-6);
  assert.ok(energy(a, 600) + energy(b, 200) < had);
  console.log([met.impulse, a.s.bvel[2], b.s.bvel[2], a.s.pos[2], b.s.pos[2], a.s.rates[2]].join(" "));
  assert.ok(Math.abs(a.s.pos[2] - 1000) < Math.abs(b.s.pos[2] - 1018));
  // The Rust port has the same numbers.
  console.log([met.impulse, a.s.bvel[2], b.s.bvel[2], a.s.pos[2], b.s.pos[2], a.s.rates[2]].join(" "));
});

test("the hook can let two trucks through each other, and make them bounce", () => {
  const [a, b] = headOn();
  const before = JSON.stringify([a.s.pos, a.s.bvel, b.s.pos, b.s.bvel]);
  const none = S.contactTrucks(a, b, [400, 400], (c) => { c.strength = 0; c.push = 0; });
  assert.equal(none.impulse, 0);
  assert.equal(JSON.stringify([a.s.pos, a.s.bvel, b.s.pos, b.s.bvel]), before);
  const plain = headOn(), bouncy = headOn();
  S.contactTrucks(...plain, [400, 400], () => {});
  S.contactTrucks(...bouncy, [400, 400], (c) => { c.bounce = 1; });
  assert.ok(worldZ(bouncy[0]) < worldZ(plain[0]));
});

test("trucks apart or carried by the helicopter do not meet", () => {
  const far = [truck([1000, 106, 1000], 0, 30), truck([1000, 106, 1060], Math.PI, 20)] as const;
  const fail = () => assert.fail("no contact");
  assert.deepEqual(S.contactTrucks(...far, [400, 400], fail), { hull: false, wheels: false, impulse: 0 });
  const [a, b] = headOn();
  b.s.heliTimer = 1;
  assert.equal(S.contactTrucks(a, b, [400, 400], fail).impulse, 0);
});
