/*
  Hull contacts with the ground (MTM2_PHYSICS.md §6, §14.12): force-based quasi-statics, not
  impulses. The support is gravity and drag pushed into the contact plane, split among up to four
  contacts by the game's lever rules, raised to the recovery force that would stop the points
  sinking, then each contact gets its friction.

  The game's two-contact split is the reverse of the lever rule, and its sliding friction uses
  |vt + v| rather than |vt|; both are kept (§14.12).
*/
import { groundWeatherGrip } from "../world/ground.ts";
import type { Mtm2Ground } from "../world/ground.ts";
import { surfaceMu, surfaceType } from "../world/surface.ts";

/**
 * What the solver reads and writes: a truck (16 points) or a box (8 corners, §14.16). Points are
 * body feet; depths and normals (world) are the stored contacts; `contactCount` 0 means none.
 */
export interface ContactBody {
  pos: ArrayLike<number>;
  matrix: ArrayLike<number>;
  bvel: ArrayLike<number>;
  /** p, q, r. */
  rates: ArrayLike<number>;
  points: ArrayLike<number>;
  /** A truck's contact-point slots (+0x670), which the solver reads instead of `points` when given (§14.26.6). */
  contactPoints?: ArrayLike<number>;
  depths: ArrayLike<number>;
  normals: ArrayLike<number>;
  contactCount: number;
  impactForce: number;
  /**
   * Community Patch 4 beta 0.54 hotfix 2 (OpenMTM2 CP4_EXE_ANALYSIS.md 20.5): the moving surface's world velocity under
   * each contact point, three numbers each; the recovery, the friction and the impulse cap use the body's velocity
   * less it. Absent (or zero) for every surface that does not move, as the game.
   */
  contactVel?: ArrayLike<number>;
  /** A prop turning about its own centre of gravity (`Mtm2Rules.hitSpin`): two contacts share the weight by the lever rule. */
  cogOn?: boolean;
}

export interface ContactResult {
  /** Contact force and moment (about the body origin), body axes. */
  force: [number, number, number];
  moment: [number, number, number];
  /** Contacts in this step's list (before keeping four). */
  count: number;
  /** The surface friction coefficient under the last contact in use; absent with none. */
  mu?: number;
}

type V = [number, number, number];
const sub = (a: V, b: V): V => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
const add = (a: V, b: V): V => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
const scale = (a: V, k: number): V => [a[0] * k, a[1] * k, a[2] * k];
const dot = (a: V, b: V) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
const cross = (a: V, b: V): V => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const len = (a: V) => Math.hypot(a[0], a[1], a[2]);
const unit = (a: V): V => { const l = len(a); return l === 0 ? [0, 1, 0] : [a[0] / l, a[1] / l, a[2] / l]; };

interface Contact { body: V; world: V; normal: V; j: number }

/** The foot of point q on the line from a in direction u (unit), and its distance from a. */
function foot(a: V, u: V, q: V): { point: V; along: number } {
  const t = dot(u, sub(q, a));
  return { point: add(a, scale(u, t)), along: t };
}

/** Q: the body origin moved straight down onto the plane through `c` with normal `n`. */
function originOnPlane(pos: V, c: V, n: V): V {
  const d = Math.abs(dot(n, sub(pos, c)));
  return [pos[0], pos[1] - d / n[1], pos[2]];
}

/**
 * Where the line from `from` through `q` meets the edge through `edgeFoot` with direction `u`:
 * |QX| from the foot's distance and the angle, then along the edge by Pythagoras (§14.12).
 */
function edgeCrossing(from: V, q: V, edgeFoot: V, u: V): { qx: number; x: V; fromQ: number } {
  let v = unit(sub(q, from));
  if (dot(v, sub(edgeFoot, from)) < 0) v = scale(v, -1);
  const w = sub(edgeFoot, q);
  const wl = len(w);
  const cosAngle = Math.abs(dot(unit(w), v));
  const qx = wl / cosAngle;
  const big = Math.max(qx, wl), small = Math.min(qx, wl);
  let along = big * big - small * small >= 0 ? Math.sqrt(big * big - small * small) : 0;
  if (dot(u, v) < 0) along = -along;
  return { qx, x: add(edgeFoot, scale(u, along)), fromQ: len(sub(q, from)) };
}

/** `inertia` is I1, I2, I3 (about z, x, y). */
export interface HullFriction {
  /** The friction limit's factor on the support (MTM2 0.5, `HULL_FRICTION_K`). */
  factor: number;
  /** The surface's friction coefficient by ground type. */
  mu(type: number): number;
}

export function solveHullContacts(
  s: ContactBody, inertia: ArrayLike<number>, ground: Mtm2Ground, external: V, mass: number, weight: number, dt: number,
  friction?: HullFriction,
): ContactResult {
  const out: ContactResult = { force: [0, 0, 0], moment: [0, 0, 0], count: 0 };
  // This step's contact force only: a step with no contact has none, not the last one met.
  s.impactForce = 0;
  if (s.contactCount === 0) return out;
  const m = s.matrix;
  const toWorld = (v: V): V => [m[0] * v[0] + m[1] * v[1] + m[2] * v[2], m[3] * v[0] + m[4] * v[1] + m[5] * v[2], m[6] * v[0] + m[7] * v[1] + m[8] * v[2]];
  const toBody = (v: V): V => [m[0] * v[0] + m[3] * v[1] + m[6] * v[2], m[1] * v[0] + m[4] * v[1] + m[7] * v[2], m[2] * v[0] + m[5] * v[1] + m[8] * v[2]];
  const pos: V = [s.pos[0], s.pos[1], s.pos[2]];

  const all: Contact[] = [];
  for (let j = 0; j < s.depths.length; j++) {
    if (!(s.depths[j] >= -0.25)) continue;
    const cp = s.contactPoints ?? s.points;
    const body: V = [cp[j * 3], cp[j * 3 + 1], cp[j * 3 + 2]];
    const normal: V = [s.normals[j * 3], s.normals[j * 3 + 1], s.normals[j * 3 + 2]];
    const world = add(add(pos, toWorld(body)), scale(normal, s.depths[j]));
    all.push({ body, world, normal, j });
  }
  out.count = all.length;
  if (all.length === 0) return out;
  const used = all.slice(0, 4);
  const G = toWorld(external);

  // Support shares (§14.12).
  let planeN: V;
  let shares: number[] = [1];
  const k = used.length;
  const [c1, c2, c3, c4] = used;
  if (k === 1) {
    planeN = c1.normal;
  } else if (k === 2) {
    planeN = unit(add(c1.normal, c2.normal));
  } else {
    planeN = unit(cross(sub(c2.world, c1.world), sub(c3.world, c1.world)));
    if (planeN[1] < 0) planeN = scale(planeN, -1);
  }
  if (k >= 2 && planeN[1] === 0) {
    // A vertical plane has no point below the origin: the game gives every contact nothing.
    shares = new Array(k).fill(0);
  } else if (k === 2) {
    const q = originOnPlane(pos, c1.world, planeN);
    const u = unit(sub(c2.world, c1.world));
    const a = Math.abs(dot(u, sub(q, c1.world)));
    const b = Math.abs(len(sub(c2.world, c1.world)) - a);
    shares = a + b === 0 ? [0.5, 0.5] : [a / (a + b), b / (a + b)];
    if (s.cogOn) shares.reverse();
  } else if (k >= 3) {
    const q = originOnPlane(pos, c1.world, planeN);
    const e12 = sub(c2.world, c1.world);
    const u12 = unit(e12), l12 = len(e12);
    if (k === 3) {
      const f = foot(c1.world, u12, q).point;
      const { qx, x, fromQ } = edgeCrossing(c3.world, q, f, u12);
      const s3 = qx / (qx + fromQ);
      const r = Math.min(1, len(sub(x, c2.world)) / l12);
      shares = [(1 - s3) * r, (1 - s3) - (1 - s3) * r, s3];
    } else {
      const e34 = sub(c4.world, c3.world);
      const u34 = unit(e34), l34 = len(e34);
      const f = foot(c1.world, u12, q);
      const g = foot(c3.world, u34, q).point;
      const { qx, x, fromQ } = edgeCrossing(f.point, q, g, u34);
      const sA = qx / (fromQ + qx), sB = 1 - sA;
      const s2 = sA * (f.along / l12);
      const s3 = sB * (len(sub(x, c4.world)) / l34);
      shares = [sA - s2, s2, s3, sB - s3];
    }
  }
  const N0 = Math.max(0, -dot(G, planeN));
  const N = shares.map((sh) => N0 * sh);

  // Recovery (§14.12).
  const pRoll = s.rates[0], qPitch = s.rates[1], rYaw = s.rates[2];
  const omega: V = [qPitch, rYaw, pRoll];
  // The surface under a contact (CP4 20.5): world, and in body axes; zero for one that does not move.
  const sv = s.contactVel;
  const svWorld = (c: Contact): V => (sv ? [sv[c.j * 3], sv[c.j * 3 + 1], sv[c.j * 3 + 2]] : [0, 0, 0]);
  const I1 = inertia[0], I2 = inertia[1], I3 = inertia[2];
  const sumN = () => N.reduce((a, n) => a + Math.abs(n), 0);
  const recovery = (c: Contact, share: number, total: number) => {
    // The body's velocity less the surface's sets the factor and the point velocity it scales (CP4 0x14054d6c0).
    const vrel = sub([s.bvel[0], s.bvel[1], s.bvel[2]], toBody(svWorld(c)));
    const vScale = Math.min(len(vrel) / 3, 1) * 0.75;
    const vp = scale(add(vrel, cross(omega, c.body)), vScale);
    const lever = len(c.body);
    const ax = unit(cross(c.body, c.normal));
    const inertia = I2 * ax[0] * ax[0] + I3 * ax[1] * ax[1] + I1 * ax[2] * ax[2];
    let r = lever === 0 ? 0 : -(inertia * dot(c.normal, toWorld(vp))) / (dt * lever * lever);
    if (total !== 0) r *= Math.abs(share) / total;
    return r < 0 ? 0 : r;
  };
  const before = sumN();
  const R = used.map((c, i) => recovery(c, N[i], before));
  // Community Patch 4 caps each recovery at the force that just stops the closing speed (impulseCap, CP4_EXE_ANALYSIS.md 11.7).
  if (ground.rules?.impulseCap) {
    // Against a moving surface the closing speed is the mean surface's of the contacts in use (CP4 0x140581ed0).
    let iv = toWorld([s.bvel[0], s.bvel[1], s.bvel[2]]);
    if (sv) {
      const mean: V = [0, 0, 0];
      for (const c of used) { const w = svWorld(c); for (let a = 0; a < 3; a++) mean[a] += w[a] / k; }
      iv = sub(iv, mean);
    }
    for (let i = 0; i < k; i++) R[i] = Math.min(R[i], (mass * Math.max(0, -dot(used[i].normal, iv))) / dt);
  }
  if (k === 1) {
    if (N[0] < R[0]) N[0] = R[0];
  } else if (before < R.reduce((a, r) => a + r, 0)) {
    for (let i = 0; i < k; i++) N[i] = R[i];
  }

  const apply = (c: Contact, fw: V) => {
    const fb = toBody(fw);
    for (let j = 0; j < 3; j++) out.force[j] += fb[j];
    const mo = cross(c.body, fb);
    for (let j = 0; j < 3; j++) out.moment[j] += mo[j];
  };
  for (let i = 0; i < k; i++) apply(used[i], scale(used[i].normal, N[i]));

  // Friction (§14.12).
  const total = sumN();
  const weather = groundWeatherGrip(ground);
  for (let i = 0; i < k; i++) {
    const c = used[i];
    const share = total !== 0 ? Math.abs(N[i]) / total : 1;
    let vb: V = [s.bvel[0], s.bvel[1], s.bvel[2]];
    if (all.length < 3) vb = add(vb, cross(omega, c.body));
    // Sliding against the surface under it (CP4 0x1405837b0, 20.5).
    const v = sub(toWorld(vb), svWorld(c));
    const vt = sub(v, scale(c.normal, dot(v, c.normal)));
    const u = add(vt, v);
    // The game samples the surface at the truck position plus the unrotated body point.
    const type = surfaceType(ground.surface(pos[0] + c.body[0], pos[1] + c.body[1], pos[2] + c.body[2]));
    out.mu = friction ? friction.mu(type) : surfaceMu(type);
    let limit = N[i] * (friction ? friction.factor : 0.5) * out.mu * weather;
    if (limit < 0) limit = 0;
    const sp = len(u);
    let f: V;
    if (sp === 0) {
      const g: V = [0, weight, 0];
      let gt = sub(g, scale(c.normal, dot(g, c.normal)));
      gt = scale(gt, share);
      const gl = len(gt);
      f = gl <= limit ? gt : scale(gt, limit / gl);
    } else {
      const dir = scale(u, 1 / sp);
      const gpart = dot(dir, [0, weight, 0]) * share;
      const stop = mass * (sp / dt) * share;
      limit = Math.min(limit, stop - gpart);
      f = scale(dir, -limit);
    }
    apply(c, f);
  }
  s.impactForce = len(out.force);
  return out;
}
