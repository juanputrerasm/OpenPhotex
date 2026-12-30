/*
  Box objects for collisions (MTM2_PHYSICS.md §7.3, §14.14).

  A box is centred on its position, with half extents along its own x, y and z, a rotation
  (body to world, row-major, like the truck's) and a world velocity. A mass of 0 is immovable.
  Ground boxes are rebuilt around each truck every frame from the level's .RA0 / .RA1 layers.
*/
import { eulerToMatrix } from "../math.ts";
import { wrapCoord } from "../world/wrap.ts";
import type { CollShape } from "../../cp4/coll-shape.ts";
import type { LoopSides } from "../../cp4/box-loops.ts";

export interface SimBox {
  pos: [number, number, number];
  /** Body-to-world rotation, row-major. */
  matrix: Float64Array;
  /** World velocity (the game's ivel). */
  vel: [number, number, number];
  /** Half extents along the box's x, y, z. */
  half: [number, number, number];
  /** Slugs; 0 = immovable. */
  mass: number;
  /** Bounding sphere radius. */
  radius: number;
  /** The SIT box type, for a level box (-1 for a ground box). */
  type: number;
  /** Stepped as a rigid body once something moves it: any mass above 0 (§14.15, §14.16). */
  dynamic: boolean;
  /** Body velocity, rates (p, q, r) and angles (theta, phi, psi). */
  bvel: Float64Array;
  rates: Float64Array;
  euler: Float64Array;
  /** The pair tests' force and moment on the box, box axes; used and cleared by its step. */
  force: Float64Array;
  moment: Float64Array;
  /** The 8 corners (body feet, the game's order) and their stored contacts (§14.16). */
  points: Float64Array;
  depths: Float64Array;
  normals: Float64Array;
  /** Corners the last post-step pushed out (the contact solver runs only when it is not 0). */
  contactCount: number;
  impactForce: number;
  /**
   * Community Patch 4 (CP4_EXE_ANALYSIS.md 11.2): the model's triangles in the box frame, and whether the box
   * is a ground box (RA0/RA1), which always stays classic. Read only under rules with `collisionMode` 1.
   */
  shape?: CollShape | null;
  ground?: boolean;
  /**
   * Community Patch 4: the box is one of the level's surface boxes (a static model with a .SRF, CP4_EXE_ANALYSIS.md 5),
   * as `withSurfaceMeshes` registers them. A tire on one gets beta 0.54 hotfix 4's full support (21).
   */
  surfaceBox?: boolean;
  /** Under `Mtm2Rules.boxLoops`: the sides of a flat box that face into a loop it is part of (`markBoxLoops`). */
  loop?: LoopSides;
  /**
   * Under `Mtm2Rules.sunkProps`: how deep each corner may still stay in the ground (`allow`, ft) and where it was after
   * the last post-step (`at`, world). Absent until the box's first post-step, null once no corner is sunk.
   */
  sunk?: { allow: number[]; at: number[] } | null;
  /**
   * Under `Mtm2Rules.hitSpin`: where the model puts the prop's weight (box axes, ft from the centre) and the factor on
   * its inertias; whether a push has it turn about that point in its next step; and how fast it still turns about the
   * vertical, rad/s.
   */
  massPoint?: MassPoint | null;
  cogOn?: boolean;
  spin?: number;
}

export interface MassPoint {
  at: [number, number, number];
  spin: number;
}

/** The corner order of the game's box setup (§14.15). */
const CORNERS: readonly (readonly [number, number, number])[] = [
  [-1, -1, 1], [1, -1, 1], [-1, 1, 1], [1, 1, 1], [-1, 1, -1], [1, 1, -1], [-1, -1, -1], [1, -1, -1],
];

/** A box from its centre, full sizes (x, y, z) and angles (theta, phi, psi). */
export function createBox(
  pos: ArrayLike<number>, size: ArrayLike<number>, mass = 0, angles: ArrayLike<number> = [0, 0, 0],
): SimBox {
  const half: [number, number, number] = [size[0] * 0.5, size[1] * 0.5, size[2] * 0.5];
  const matrix = new Float64Array(9);
  eulerToMatrix(angles[0], angles[1], angles[2], matrix);
  const points = new Float64Array(24);
  CORNERS.forEach((c, i) => points.set([c[0] * half[0], c[1] * half[1], c[2] * half[2]], i * 3));
  return {
    pos: [pos[0], pos[1], pos[2]], matrix, vel: [0, 0, 0], half, mass,
    radius: Math.hypot(half[0], half[1], half[2]), type: -1, dynamic: mass > 0,
    bvel: new Float64Array(3), rates: new Float64Array(3), euler: Float64Array.from([angles[0], angles[1], angles[2]]),
    force: new Float64Array(3), moment: new Float64Array(3),
    points, depths: new Float64Array(8).fill(-9999), normals: new Float64Array(24).map((_, i) => (i % 3 === 1 ? 1 : 0)),
    contactCount: 0, impactForce: 0,
  };
}

/** The level box fields this module reads (a parsed SIT box has them all). */
export interface LevelBoxSource {
  positionFt?: [number, number, number];
  theta: number;
  phi: number;
  psi: number;
  /** Length (z), width (x), height (y), feet. */
  sizeFt?: [number, number, number];
  mass: number;
  type: number;
  priority?: number;
  /** The model's MPHY record (`BinModel.physics`), if it has one: feet from the model's origin, and the inertias' factor. */
  physics?: { centerFt: ArrayLike<number> | null; spin: number | null } | null;
}

/** A model's vertex bounds in feet, game frame. */
export interface ModelBounds {
  min: ArrayLike<number>;
  max: ArrayLike<number>;
}

/** Checkpoints (6), type 7 and camera-facing billboards (8) never collide (§14.15). */
const NON_COLLIDING_TYPES = new Set([6, 7, 8]);

/** Whether a level box is a collision object at a MONSTER.INI detail level (§14.15). */
export function levelBoxCollides(box: Pick<LevelBoxSource, "type" | "priority">, detailLevel = 2): boolean {
  return !NON_COLLIDING_TYPES.has(box.type) && (box.priority ?? 0) <= detailLevel;
}

/**
 * Whether a truck that is not the player's own brings a box into the frame's object list by being
 * near it (§14.15; retail 0x554802..0x554844, CP4 0x1403b39c0..0x1403b3a10, the same rule): not a
 * box in a checkpoint's footprint (type 11) nor a box with no model, unless the count at
 * `[0x646c40] + 0xc` (CP4 `[0x140945560] + 0x18`; believed to be a network game's other drivers)
 * is at least 1. The player's truck, ramps and listed boxes bring in every box; once listed, a box
 * meets every truck.
 */
export function listedByComputerTruck(type: number, hasModel: boolean, networkDrivers = 0): boolean {
  return networkDrivers >= 1 || (type !== 11 && hasModel);
}

/** How much of the box's half size its centre of gravity may be off the centre. */
const MASS_POINT_REACH = 0.95;

/**
 * Where a pushable box's model puts its weight (Community Patch 4 beta 0.56, 0x14031ad20): from the middle of the model's
 * bounds, inside the box. Null without a record or a model, for a box with no mass, and for types 10, 13 and 14.
 */
function massPointOf(box: LevelBoxSource, bounds: ModelBounds | null, half: ArrayLike<number>): MassPoint | null {
  if (!box.physics || !bounds || !(box.mass > 0) || box.type === 10 || box.type === 13 || box.type === 14) return null;
  const c = box.physics.centerFt;
  const at = [0, 1, 2].map((k) => {
    if (!c) return 0;
    const reach = half[k]! * MASS_POINT_REACH;
    return Math.max(-reach, Math.min(c[k]! - (bounds.min[k]! + bounds.max[k]!) * 0.5, reach));
  }) as [number, number, number];
  return { at, spin: box.physics.spin ?? 1 };
}

/**
 * A level box as a collision object (§14.15): centred on its position, rotated by its angles,
 * sized by its model's vertex bounds when it has a model (else the SIT's sizes). Camera-facing
 * types 8 and 9 take the larger of length and width for both, halved. Null without a position.
 */
export function createLevelBox(box: LevelBoxSource, bounds: ModelBounds | null = null): SimBox | null {
  if (!box.positionFt) return null;
  let width: number, height: number, length: number;
  if (bounds) {
    width = bounds.max[0] - bounds.min[0];
    height = bounds.max[1] - bounds.min[1];
    length = bounds.max[2] - bounds.min[2];
  } else {
    [length, width, height] = box.sizeFt ?? [0, 0, 0];
  }
  if (box.type === 8 || box.type === 9) {
    const side = Math.max(length, width) * 0.5;
    length = width = side;
  }
  const out = createBox(box.positionFt, [width, height, length], box.mass, [box.theta, box.phi, box.psi]);
  out.type = box.type;
  const massPoint = massPointOf(box, bounds, out.half);
  if (massPoint) out.massPoint = massPoint;
  return out;
}

/** For a truck of `truckMass` slugs, a box is pushable only when 0 < mass < truckMass (§7.3). */
export function boxIsImmovableFor(box: Pick<SimBox, "mass">, truckMass: number): boolean {
  return !(box.mass > 0 && box.mass < truckMass);
}

export const GROUND_BOX_CELL_FT = 32;
export const MAX_GROUND_BOXES = 600;

/**
 * The ground boxes around a point (§14.14): every cell of the 3 x 3 around it whose lower
 * (`ra0`) and upper (`ra1`) heights differ. Heights are 2 ft steps; neighbours wrap at the map
 * edge. Each box is placed beside the point, whichever side of the edge its cell is on (the port's:
 * the game places it by its own cell, a world away from a truck at the other edge). Every face is
 * solid, as in the game: a wheel climbs onto a box only when its hub was above the top the step
 * before (§14.14 step 3), so a step taller than the hub is a wall. `stepFt` is the feet to a height
 * step, for a level whose steps are not MTM2's 2 ft (Hellbender's are 1.5). A track format version 6 world passes
 * its cells (N, 256 or 512) and its terrain base in feet; a 16-bit layer passes its u16 grids with `stepFt` 1 / step
 * (section 8.3: base + 2 * byte, or base + value / step).
 */
export function groundBoxesAround(
  ra0: ArrayLike<number>, ra1: ArrayLike<number>, x: number, z: number, out: SimBox[] = [], stepFt = 2, cells = 256, baseFt = 0,
): SimBox[] {
  const m = cells - 1;
  const col = (Math.trunc(x * 256) >> 13) & m;
  const row = (Math.trunc(z * 256) >> 13) & m;
  // Where the point's own copy of the world begins. A neighbouring cell across the map's edge is read wrapped, as in
  // the game, but its box is placed beside the point (the game places it a world away, where the truck never meets it).
  const worldFt = cells * GROUND_BOX_CELL_FT;
  const baseX = x - wrapCoord(x, worldFt), baseZ = z - wrapCoord(z, worldFt);
  for (let dc = -1; dc <= 1; dc++) {
    for (let dr = -1; dr <= 1; dr++) {
      const c = (col + dc) & m, r = (row + dr) & m;
      const i = r * cells + c;
      const lo = baseFt + ra0[i]! * stepFt, hi = baseFt + ra1[i]! * stepFt;
      if (lo === hi) continue;
      const h = hi - lo;
      // The game's centre is in whole feet (its steps are 2 ft); a level of another step keeps the true middle.
      const box = createBox(
        [baseX + (col + dc) * GROUND_BOX_CELL_FT + 16, lo + (stepFt === 2 ? Math.trunc(h / 2) : h / 2), baseZ + (row + dr) * GROUND_BOX_CELL_FT + 16],
        [GROUND_BOX_CELL_FT, h, GROUND_BOX_CELL_FT],
      );
      out.push(box);
      if (out.length > MAX_GROUND_BOXES) throw new Error("Too many ground boxes.");
    }
  }
  return out;
}
