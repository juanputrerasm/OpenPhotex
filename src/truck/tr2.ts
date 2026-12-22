/*
  The destructible parts of an MTM2.2 truck (TRUCK\<name>.TR2): the part blocks' keys, the
  defaults that come from a part's model, and which manifests an archive offers.

  The format is the open specification "Destructible trucks: the .TR2 truck manifest (MTM2.2)"
  (openmtm2.github.io, proposals/destructible-trucks-tr2.md); section numbers below are its own.
  When a part hangs or comes off is each engine's rule (6.5) and is not here. See docs/TRUCKS.md.
*/
import type { Vec3 } from "./common.ts";

/** A truck may name up to 16 parts; a reader ignores the rest (6.2). */
export const MTM_MAX_PARTS = 16;

/** The dent radius of zones 1 to 12, ft: what "reaches" a part without `partZones` (6.4). */
export const MTM_ZONE_RADII: readonly number[] = [2, 2, 2, 2, 1.5, 1.5, 1.5, 1.5, 1.5, 1.5, 1.5, 1.5];

export interface MtmTrkPart {
  /** `MODELS\<base>.bin`, or the file name when it already ends in `.bin`, as for the body. */
  modelBaseName: string;
  /** Where the model's origin sits, body axes, ft; 0,0,0 is "modelled in place". */
  offset: Vec3;
  /** The point it turns about, body axes, after the offset; null is the middle of its box (`mtmPartPivot`). */
  pivot: Vec3 | null;
  /** The axis it hangs about and the angle, radians (`mtmHingePoint`); null when it has none. */
  hinge: { axis: Vec3; angle: number } | null;
  /** The scrape points, from 1, that damage it; null when not listed (`mtmPartZones`). */
  zones: number[] | null;
  /** The lights, numbered from 0, that go with it. */
  lights: number[];
}

/** A box in feet, as `mtmPartPivot` and `mtmPartZones` take a part's model: its own axes, before the offset. */
export interface MtmPartBox {
  min: Vec3;
  max: Vec3;
}

/** Whether a file name is a `.TR2`: the extension, not the header, is what makes a truck MTM2.2 (5.2). */
export function isTr2Name(name: string): boolean {
  return /\.tr2$/i.test(name.trim());
}

/** Whether a manifest label belongs to the part block it is in (6.2). */
export function isPartKey(label: string): boolean {
  return /^part[A-Z]\w*$/.test(label);
}

export function newPart(modelBaseName: string): MtmTrkPart {
  return { modelBaseName, offset: { x: 0, y: 0, z: 0 }, pivot: null, hinge: null, zones: null, lights: [] };
}

/** Apply one key of a block. False for a key this version does not know, which is kept and ignored. */
export function readPartKey(part: MtmTrkPart, label: string, value: string): boolean {
  const n = value.split(",").map((v) => Number.parseFloat(v) || 0);
  const vec = (): Vec3 => ({ x: n[0] ?? 0, y: n[1] ?? 0, z: n[2] ?? 0 });
  const whole = (low: number, high: number) =>
    [...new Set(value.split(",").map((v) => Number.parseInt(v, 10)).filter((v) => v >= low && v <= high))];
  switch (label) {
    case "partOffset": part.offset = vec(); return true;
    case "partPivot": part.pivot = vec(); return true;
    case "partHinge": {
      // An axis of no length turns nothing: no hinge.
      const axis = vec();
      part.hinge = axis.x || axis.y || axis.z ? { axis, angle: n[3] ?? 0 } : null;
      return true;
    }
    case "partZones": {
      const zones = whole(1, MTM_ZONE_RADII.length);
      part.zones = zones.length ? zones : null;
      return true;
    }
    case "partLights": part.lights = whole(0, Number.MAX_SAFE_INTEGER); return true;
    default: return false;
  }
}

/** A part's pivot in body axes: the one it names, or the middle of its box at its offset. */
export function mtmPartPivot(part: MtmTrkPart, box: MtmPartBox): Vec3 {
  if (part.pivot) return { ...part.pivot };
  const mid = (axis: "x" | "y" | "z") => (box.min[axis] + box.max[axis]) / 2 + part.offset[axis];
  return { x: mid("x"), y: mid("y"), z: mid("z") };
}

/**
 * The zones that damage a part, from 1: the ones it lists, or every scrape point within its dent
 * radius of the part's box at its offset (6.4). Empty means nothing can ever take the part off.
 */
export function mtmPartZones(part: MtmTrkPart, box: MtmPartBox, scrapePoints: readonly Vec3[]): number[] {
  if (part.zones) return [...part.zones];
  const outside = (value: number, low: number, high: number) => Math.max(low - value, 0, value - high);
  return MTM_ZONE_RADII.flatMap((radius, i) => {
    const point = scrapePoints[i];
    if (!point) return [];
    const away = (["x", "y", "z"] as const).map((axis) =>
      outside(point[axis], box.min[axis] + part.offset[axis], box.max[axis] + part.offset[axis]));
    return Math.hypot(...away) <= radius ? [i + 1] : [];
  });
}

/**
 * A point of a part, body axes, once the part hangs from its hinge by `angle` (default: all the way).
 *
 * The turn is the usual rotation matrix on the body axes' own numbers: about +x by a positive angle,
 * +y goes to +z. The body axes are left-handed (x right, y up, z forward), so on the truck this looks
 * clockwise from the axis's tip. It is what makes the specification's example open outwards.
 */
export function mtmHingePoint(point: Vec3, pivot: Vec3, hinge: { axis: Vec3; angle: number }, angle = hinge.angle): Vec3 {
  const length = Math.hypot(hinge.axis.x, hinge.axis.y, hinge.axis.z) || 1;
  const kx = hinge.axis.x / length, ky = hinge.axis.y / length, kz = hinge.axis.z / length;
  const x = point.x - pivot.x, y = point.y - pivot.y, z = point.z - pivot.z;
  const c = Math.cos(angle), s = Math.sin(angle), along = (kx * x + ky * y + kz * z) * (1 - c);
  return {
    x: pivot.x + x * c + (ky * z - kz * y) * s + kx * along,
    y: pivot.y + y * c + (kz * x - kx * z) * s + ky * along,
    z: pivot.z + z * c + (kx * y - ky * x) * s + kz * along,
  };
}

/**
 * The truck and car manifests of an archive, in its own order: `TRUCK/*.TRK`, `TRUCK/*.TR2` and
 * `VEHICLE/*.CAR`. Of a `.TRK` and a `.TR2` with one stem only the `.TR2` is listed: the `.TRK`
 * is there for older readers (5.1).
 */
export function findTruckManifests<T extends { normalizedName: string }>(archive: { entries: readonly T[] }): T[] {
  const tr2 = new Set(archive.entries.map((e) => e.normalizedName).filter((n) => /^TRUCK\/.*\.TR2$/.test(n)));
  return archive.entries.filter(({ normalizedName: name }) =>
    tr2.has(name) || /^VEHICLE\/.*\.CAR$/.test(name)
    || (/^TRUCK\/.*\.TRK$/.test(name) && !tr2.has(name.replace(/TRK$/, "TR2"))));
}
