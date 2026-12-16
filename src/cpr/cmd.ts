/*
  CART Precision Racing .CMD: the text-based high-detail car model.

    name / <display name>
    lowDetailName / <BIN file name>
    lowDetailCenterZ / <integer>
    material / <RAW texture file name>
    repeat to end of file:
        partName / <name>
        vertexCount / <n>
        faceCount / <n>
        center / x,y,z
        angle / x,y,z
        vertexList / n lines x,y,z
        normalList / n lines x,y,z
        faceList / per face: "type,cornerCount", a four-value plane line, cornerCount lines
                   "vertexIndex,u,v"

  Numbers are fixed point (see CMD_POSITION_SCALE and friends): positions and centres in 1/256
  ft, normals in 1/65536, texture coordinates over 2^24 (a 256-texel square, as
  in a .BIN) with V top-down. Native axes are
  X lateral, Y up, Z forward, and lowDetailCenterZ is added to Z to seat the high-detail model on
  its low-detail counterpart. Stock faces are type 0x29 with three or four corners; stock part
  angles are all zero, and the convention for a non-zero angle is unknown.

  Consolidated from JSTruckViewer's src/worker/cpr/cmd-parser.js and JSPod's
  src/worker/cmd-decoder.js, which shared this parsing and differed only in two display fields.
  This returns the file's own numbers; scaling, axes and triangulation are the consumer's (see
  cmdFaceTriangles for the split both viewers use).
*/
import type { Vec3 } from "../truck/common.ts";

/** Positions and part centres are in 1/256 ft. */
export const CMD_POSITION_SCALE = 1 / 256;
/** Normals are in 1/65536; normalize after scaling. */
export const CMD_NORMAL_SCALE = 1 / 65536;
/**
 * Texture coordinates are 16.16 texels in a 256-texel square, as a .BIN's (BIN_UV_SCALE): divided by this; V runs
 * top-down. The 28 stock cars' corners reach 255.9997 texels and 402 values pass 255 (docs/TRUCKS.md); 0xFF0000,
 * used before, carried those past the texture's edge.
 */
export const CMD_UV_SCALE = 0x1000000;
/** The face type every stock car uses. */
export const CMD_FACE_TYPE = 0x29;

export interface CmdCorner {
  vertexIndex: number;
  u: number;
  v: number;
}

export interface CmdFace {
  type: number;
  /** The four-value plane line, as written. */
  plane: number[];
  corners: CmdCorner[];
}

export interface CmdPart {
  name: string;
  vertexCount: number;
  faceCount: number;
  center: Vec3;
  angle: Vec3;
  /** x, y, z per vertex, relative to `center`, fixed point as written. */
  vertices: Float64Array;
  /** nx, ny, nz per vertex, fixed point as written. */
  normals: Float64Array;
  faces: CmdFace[];
}

export interface CmdModel {
  displayName: string;
  lowDetailName: string;
  lowDetailCenterZ: number;
  /** The material: a .RAW texture file name. */
  textureName: string;
  parts: CmdPart[];
  /** Face types other than 0x29 (once each), and parts with a non-zero angle. */
  warnings: string[];
}

/**
 * Parse a .CMD.
 *
 * @throws Error naming the line when a label, count, number, corner count or vertex index is
 *   missing or invalid.
 */
export function parseCprCmd(input: Uint8Array | string, sourceName: string): CmdModel {
  const text = typeof input === "string" ? input : new TextDecoder("latin1").decode(input);
  const lines = text
    .replace(/[\u0000\u001a]/g, "")
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
  const cursor = new LineCursor(lines, sourceName);

  cursor.expect("name");
  const displayName = cursor.read("model name");
  cursor.expect("lowDetailName");
  const lowDetailName = cursor.read("low-detail model name");
  cursor.expect("lowDetailCenterZ");
  const lowDetailCenterZ = cursor.readNumber("low-detail center Z");
  cursor.expect("material");
  const textureName = cursor.read("material name");

  const model: CmdModel = { displayName, lowDetailName, lowDetailCenterZ, textureName, parts: [], warnings: [] };

  while (!cursor.done()) {
    cursor.expect("partName");
    const name = cursor.read("part name");
    cursor.expect("vertexCount");
    const vertexCount = cursor.readCount("vertex count");
    cursor.expect("faceCount");
    const faceCount = cursor.readCount("face count");
    cursor.expect("center");
    const center = cursor.readVec3("part center");
    cursor.expect("angle");
    const angle = cursor.readVec3("part angle");
    cursor.expect("vertexList");
    const vertices = cursor.readVec3Array(vertexCount, "vertex");
    cursor.expect("normalList");
    const normals = cursor.readVec3Array(vertexCount, "normal");
    cursor.expect("faceList");

    const faces: CmdFace[] = [];
    for (let face = 0; face < faceCount; face++) {
      const [type, cornerCount] = cursor.readTuple(2, `face ${face + 1} header`);
      const plane = cursor.readTuple(4, `face ${face + 1} plane`);
      if (!Number.isInteger(cornerCount) || cornerCount < 3 || cornerCount > 256) {
        throw cursor.error(`Invalid corner count ${cornerCount} in part ${name}`);
      }
      const corners: CmdCorner[] = [];
      for (let corner = 0; corner < cornerCount; corner++) {
        const [vertexIndex, u, v] = cursor.readTuple(3, `face ${face + 1} corner`);
        if (!Number.isInteger(vertexIndex) || vertexIndex < 0 || vertexIndex >= vertexCount) {
          throw cursor.error(`Invalid vertex index ${vertexIndex} in part ${name}`);
        }
        corners.push({ vertexIndex, u, v });
      }
      faces.push({ type, plane, corners });
      const warning = `Unsupported CMD face type ${type}.`;
      if (type !== CMD_FACE_TYPE && !model.warnings.includes(warning)) model.warnings.push(warning);
    }

    if (angle.x || angle.y || angle.z) {
      model.warnings.push(`Part ${name} has a non-zero angle; its rotation convention is not yet known.`);
    }
    model.parts.push({ name, vertexCount, faceCount, center, angle, vertices, normals, faces });
  }
  return model;
}

/*
  CPR stores its road/street-course wings and its lower speedway/oval wings in the same CMD, and
  the game picks one package from the race setup; drawing both gives coincident spoilers. The
  unsuffixed LFWING, RFWING and RWING form the road package, and LFWING1, RFWING1, RWING1 and
  SPDFIN the speedway one. An alternate counts only when its unsuffixed partner exists, so a
  custom CMD holding only a numbered name is left alone.
*/
/** The parts of each wing package, or null when the model carries no alternate package. */
export function cmdWingPackages(partNames: Iterable<string>): { roadCourse: string[]; speedway: string[] } | null {
  const names = new Set(partNames);
  const pairs = [["LFWING", "LFWING1"], ["RFWING", "RFWING1"], ["RWING", "RWING1"]]
    .filter(([primary, alternate]) => names.has(primary) && names.has(alternate));
  if (!pairs.length) return null;
  const speedway = pairs.map(([, alternate]) => alternate);
  if (names.has("SPDFIN")) speedway.push("SPDFIN");
  return { roadCourse: pairs.map(([primary]) => primary), speedway };
}

/*
  How a face's corners become triangles, as both viewers draw them. A triangle is used as is and
  a polygon with more than four corners is fanned from corner 0. A quad is split along whichever
  diagonal gives two triangles that face the same way, and on a tie the larger total area: CPR's
  quads are not always planar, and the wrong diagonal folds them. Pass the corner positions in
  the coordinates you draw with; the choice depends on them.
*/
/** Corner-index triples for a face whose corner positions are `points`. */
export function cmdFaceTriangles(points: readonly Vec3[]): number[][] {
  if (points.length === 3) return [[0, 1, 2]];
  if (points.length !== 4) return Array.from({ length: points.length - 2 }, (_, i) => [0, i + 1, i + 2]);
  const optionA = [[0, 1, 2], [0, 2, 3]];
  const optionB = [[0, 1, 3], [1, 2, 3]];
  return scoreSplit(points, optionA) >= scoreSplit(points, optionB) ? optionA : optionB;
}

function scoreSplit(points: readonly Vec3[], triangles: number[][]): number {
  const faceNormals: Vec3[] = [];
  let area = 0;
  for (const [i0, i1, i2] of triangles) {
    const a = points[i0], b = points[i1], c = points[i2];
    const abx = b.x - a.x, aby = b.y - a.y, abz = b.z - a.z;
    const acx = c.x - a.x, acy = c.y - a.y, acz = c.z - a.z;
    const cross = { x: aby * acz - abz * acy, y: abz * acx - abx * acz, z: abx * acy - aby * acx };
    const length = Math.hypot(cross.x, cross.y, cross.z);
    if (!Number.isFinite(length) || length < 1e-8) return -Infinity;
    faceNormals.push({ x: cross.x / length, y: cross.y / length, z: cross.z / length });
    area += length;
  }
  const dot = faceNormals[0].x * faceNormals[1].x + faceNormals[0].y * faceNormals[1].y + faceNormals[0].z * faceNormals[1].z;
  return dot * 100000 + area;
}

class LineCursor {
  private index = 0;
  private readonly lines: string[];
  private readonly sourceName: string;

  constructor(lines: string[], sourceName: string) {
    this.lines = lines;
    this.sourceName = sourceName;
  }

  done(): boolean {
    return this.index >= this.lines.length;
  }

  read(label: string): string {
    if (this.done()) throw this.error(`Missing ${label}`);
    return this.lines[this.index++];
  }

  expect(label: string): void {
    const actual = this.read(label);
    if (actual !== label) throw this.error(`Expected ${label}, found ${actual}`);
  }

  readNumber(label: string): number {
    const value = Number(this.read(label));
    if (!Number.isFinite(value)) throw this.error(`Invalid ${label}`);
    return value;
  }

  readCount(label: string): number {
    const value = this.readNumber(label);
    if (!Number.isInteger(value) || value < 0 || value > 200000) throw this.error(`Invalid ${label}: ${value}`);
    return value;
  }

  readTuple(length: number, label: string): number[] {
    const values = this.read(label).split(",").map(Number);
    if (values.length !== length || values.some((value) => !Number.isFinite(value))) throw this.error(`Invalid ${label}`);
    return values;
  }

  readVec3(label: string): Vec3 {
    const [x, y, z] = this.readTuple(3, label);
    return { x, y, z };
  }

  readVec3Array(count: number, label: string): Float64Array {
    const out = new Float64Array(count * 3);
    for (let i = 0; i < count; i++) {
      const [x, y, z] = this.readTuple(3, `${label} ${i + 1}`);
      out[i * 3] = x;
      out[i * 3 + 1] = y;
      out[i * 3 + 2] = z;
    }
    return out;
  }

  error(message: string): Error {
    return new Error(`${this.sourceName}: ${message} near line ${this.index + 1}`);
  }
}
