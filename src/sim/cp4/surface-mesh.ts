/*
  Community Patch 4's surface meshes (OpenMTM2 docs/CP4_EXE_ANALYSIS.md 5 and 11.9; its author published no
  source code): a model with a .SRF gives its faces a surface type, and a tire on them grips by that type.

  The lookup casts a ray from 4 ft above the queried point 10 ft down into the surface boxes, keeps up to
  four hits on faces whose up component is at least 0.25 (untyped faces are skipped), and takes the hit
  nearest the queried height. The terrain wins when that hit is more than 1/4 ft below the terrain and
  the terrain is nearer. The host chooses the boxes (CP4: static boxes, at most 64 until beta 0.54 hotfix 4 and
  8,192 since; sections 5 and 21). The boxes registered are marked `surfaceBox`: a tire on one gets hotfix 4's full
  support (21).
*/
import type { Mtm2Ground } from "../mtm2/world/ground.ts";
import type { SimBox } from "../mtm2/collide/box.ts";
import { rayQuery, shapeUsable, type V3 } from "./coll-shape.ts";

/** Untyped faces (no .SRF entry matched): skipped by the lookup. */
export const UNTYPED_SURFACE = -2;
/** CP4 keeps at most this many surface boxes (64 until beta 0.54 hotfix 4, 8,192 since; sections 5 and 21). */
export const MAX_SURFACE_BOXES = 8192;

const toBody = (m: ArrayLike<number>, x: number, y: number, z: number): V3 =>
  [m[0]! * x + m[3]! * y + m[6]! * z, m[1]! * x + m[4]! * y + m[7]! * z, m[2]! * x + m[5]! * y + m[8]! * z];

/** The typed face under (x, y, z): its type value and height, or null. */
export function surfaceMeshHit(boxes: readonly SimBox[], x: number, y: number, z: number): { value: number; y: number } | null {
  let best: { value: number; y: number } | null = null;
  for (const box of boxes) {
    const sh = box.shape;
    if (!shapeUsable(sh) || !sh.surfaceTypes) continue;
    const dx = x - box.pos[0], dz = z - box.pos[2];
    if (dx * dx + dz * dz > box.radius * box.radius) continue;
    const bm = box.matrix;
    let o = toBody(bm, dx, y + 4 - box.pos[1], dz);
    const dir = toBody(bm, 0, -1, 0);
    let left = 10;
    for (let k = 0; k < 4 && left > 0; k++) {
      const hit = rayQuery(sh, o, dir, left);
      if (!hit) break;
      const type = sh.surfaceTypes[hit.tri]!;
      // The up component of the face, in the world.
      const ny = bm[3]! * hit.normal[0] + bm[4]! * hit.normal[1] + bm[5]! * hit.normal[2];
      const hy = y + 4 - (10 - left) - hit.t;
      if (type !== UNTYPED_SURFACE && Math.abs(ny) >= 0.25 && (!best || Math.abs(hy - y) < Math.abs(best.y - y))) {
        best = { value: type, y: hy };
      }
      // Step past this face and look again.
      const stepT = hit.t + 0.05;
      o = [o[0] + dir[0] * stepT, o[1] + dir[1] * stepT, o[2] + dir[2] * stepT];
      left -= stepT;
    }
  }
  return best;
}

/**
 * Give the ground CP4's surface meshes for the tires' grip (in place; returns it), and mark the boxes registered
 * `surfaceBox`. `limit`: how many of the boxes count, in their order; CP4 takes the first 8,192 (64 before beta 0.54
 * hotfix 4) and ignores the rest. A host may pass more.
 */
export function withSurfaceMeshes(ground: Mtm2Ground, boxes: readonly SimBox[], { limit = MAX_SURFACE_BOXES }: { limit?: number } = {}): Mtm2Ground {
  const list = boxes.filter((b) => shapeUsable(b.shape) && !!b.shape.surfaceTypes).slice(0, limit);
  for (const b of list) b.surfaceBox = true;
  delete ground.tireSurface;
  if (!list.length) return ground;
  ground.tireSurface = (x: number, y: number, z: number): number => {
    const hit = surfaceMeshHit(list, x, y, z);
    if (!hit) return ground.surface(x, y, z);
    const h = ground.height(x, z);
    if (hit.y < h - 0.25 && Math.abs(h - y) < Math.abs(hit.y - y)) return ground.surface(x, y, z);
    return hit.value;
  };
  return ground;
}
