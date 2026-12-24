/*
  The MTM-family scene script (.SIT) and its level file (.LVL): Monster Truck Madness 1 and 2,
  and CART Precision Racing, which forked the format.

  A .SIT is label/value text. Its line 0 names the .LVL; after that come the header labels,
  then sections: *** Ramps ***, *** Boxes ***, *** Top Crush ***, *** Course *** (with the MTM2
  extended courses), *** Stadium ***, *** Backdrop ***, and the vehicles. A .LVL is positional:
  terrain, colour grid, palette, texture list, sky, music, lighting. Neither carries a version
  field or names its game; see detectSitOrigin.

  Ported from JSTrackViewer's src/worker/sit-parser.js, which read these files and resolved the
  assets they name in one pass. This is the reading half: it returns what the files say, and
  resolving names against an archive is the caller's.

  Positions are converted as the engine stores them (see sitWorldTriplet): editor space, 2 units
  per foot horizontally and the 2 ft legacy height step vertically.
*/
import { normalizePodPath } from "../pod/paths.ts";
import { LEGACY_ALTITUDE_DIVISOR } from "../terrain/height.ts";

export type SitOrigin = "MTM1" | "MTM2" | "CPR";

/** A placement. `type` is the box type (99 for a ramp, 98 for a top-crush part). */
export interface SitBox {
  position: [number, number, number];
  theta: number;
  phi: number;
  psi: number;
  length: number;
  width: number;
  height: number;
  modelName: string;
  mass: number;
  type: number;
  flags: number;
  /** Pass order among the checkpoints (type 6) of the Boxes section; -1 otherwise. */
  checkpointSequence: number;
  /** Velocity in ft/s as written, when the record carries one. */
  bvel?: [number, number, number];
  /** The record's `p,q,r` line as written, when it has one. */
  rates?: [number, number, number];
  /** The game loader's view (MONSTER.EXE 0x5495e0): feet, negative x and z wrapped by +8192 (+W in a track format version 6 world). */
  positionFt?: [number, number, number];
  /** Full length, width and height in feet as written, unrounded (a model's extents replace them in game). */
  sizeFt?: [number, number, number];
  /**
   * The box's `priority` line: the game draws it only when this is at most the MONSTER.INI
   * detailLevel (MONSTER.EXE 0x54ec00). Absent means 0.
   */
  priority?: number;
  /**
   * The two names under "@sound effect entries": the sound the object makes when something hits
   * it (MONSTER.EXE 0x428bc0 plays it) and the one it makes by itself, looping (a train's rumble,
   * a crossing's bell, a stand's crowd). Null when the entry is NULL.WAV.
   */
  hitSound?: string | null;
  loopSound?: string | null;
  /**
   * Community Patch 3 `BOX_LIGHT` (type 12): the optional `L` block (ENGINE_LIMITS.md, "two new box types"), or its
   * defaults when a type 12 box has none. Absent on every other box.
   */
  light?: SitLight;
  /**
   * The `L` block's data line as written, field by field, on any box that carries one (an editor
   * keeps what the author typed; `light` is the engine's reading of it, for type 12 only).
   */
  lightFields?: number[];
  /** Community Patch 4 `BOX_FOG` (type 14): the `F` block read as the engine reads it, or its defaults. Fog boxes only. */
  fog?: SitFog;
  /** The `F` block's data line as written, field by field, on any box that carries one. */
  fogFields?: number[];
  /**
   * A modern ramp's `M` block (Community Patch 4, "Mramp front,centre,rear" right after `p,q,r`): the launch values
   * at its front, centre and rear in percent, as the engine reads them (a missing or unreadable field is 100, each held
   * to 0..300). Absent on a ramp without the block, which climbs and launches as the original game does.
   */
  modernRamp?: [number, number, number];
  /** Top-crush parts: which record they came from, and which part they are. */
  crushGroup?: number;
  crushRole?: "body" | "cab";
}

/**
 * A Community Patch 3 track light (box type 12). Feet unless noted. `rad` is the lit pool's radius on the ground, `hgt` the lamp
 * head's height above the box's origin, `glow` 0 (no visible source), 1 (a glow sprite) or 2 (glow and cone), `bright` how
 * strongly it lights the ground (0.25 to 3.75; 1 is a truck headlight), `aimOff` how far along the box's facing the pool lands.
 * `allWx` (Community Patch 4 beta 0.53 hotfix 4, Traxx 1.8, the 13th field, an integer, 0 when absent): non-zero draws the
 * glow and cone in every weather (stadium lights); the ground pool is unaffected. Older engines ignore it.
 */
export interface SitLight {
  rad: number; hgt: number; color: [number, number, number]; glow: number; glowRad: number;
  coneLen: number; coneRim: number; coneBase: number; bright: number; aimOff: number; allWx: number;
}

/** The box types Community Patch 3 added: a static light, and a mover with no train sound, horn or light. */
export const BOX_LIGHT = 12;
export const BOX_MOVING = 13;

const LIGHT_DEFAULTS: readonly number[] = [64, 8, 1, 1, 1, 0, 6, 125, 10, 3.5, 1, 0, 0];

/** The `L` block's header line as hotfix 4 and Traxx 1.8 write it (13 fields), and the 12-field one before. */
export const SIT_LIGHT_HEADER = "Llight rad,hgt,r,g,b,glow,glowRad,coneLen,coneRim,coneBase,bright,aimOff,allWx";
export const SIT_LIGHT_HEADER_12 = "Llight rad,hgt,r,g,b,glow,glowRad,coneLen,coneRim,coneBase,bright,aimOff";

/**
 * The `L` block's data line, read as the engine reads it: tolerantly, missing trailing fields keeping their defaults and
 * surplus ones ignored; `bright` snapped to 0.25 steps within 0.25..3.75 and `rad` clamped to 4095.
 */
export function parseSitLight(line: string | null | undefined): SitLight {
  const values = [...LIGHT_DEFAULTS];
  if (line) line.split(",").slice(0, values.length).forEach((part, i) => {
    const v = Number.parseFloat(part);
    if (Number.isFinite(v)) values[i] = v;
  });
  const [rad, hgt, r, g, b, glow, glowRad, coneLen, coneRim, coneBase, bright, aimOff, allWx] = values;
  return {
    rad: Math.min(4095, Math.max(0, rad)), hgt, color: [r, g, b], glow: Math.trunc(glow), glowRad, coneLen, coneRim, coneBase,
    bright: Math.min(3.75, Math.max(0.25, Math.round(bright * 4) / 4)), aimOff, allWx: Math.trunc(allWx),
  };
}

/**
 * A Community Patch 4 fog volume (box type 14, never drawn as an object). Feet unless noted. The volume is w (the box's
 * X) by l (its Z) by h, its floor `base` above the box origin; `vis` is the distance to about 95% opaque; density
 * halves every `half` ft upward (0 uniform); `edge`, `top` and `bot` soften the sides, top and bottom; `maxOp` caps
 * opacity (0..1); `wmask` is one bit per weather (511 all nine); `round` 0 rectangle .. 1 ellipse; `wisp` (0..1) and
 * `wsize` (ft) the drifting wisps, moving at `wspd` ft/s along the box's heading. The colour (0..1) is darkened per
 * weather by the engine. Traxx 1.7 places at most 50 per track; the engine tracks 64.
 */
export interface SitFog {
  w: number; l: number; h: number; base: number; vis: number; color: [number, number, number];
  half: number; edge: number; top: number; maxOp: number; wmask: number;
  round: number; wisp: number; wsize: number; wspd: number; bot: number;
}

export const BOX_FOG = 14;

/** The F block's header line, exactly as Traxx writes it (the engine reads it with an 80-character fgets). */
export const SIT_FOG_HEADER = "Ffog w,l,h,base,vis,r,g,b,half,edge,top,maxOp,wmask,round,wisp,wsize,wspd,bot";

/** The engine's defaults for a missing field (Traxx FOGDEF_*); a new Traxx object differs only in round 1, wisp 0.5. */
const FOG_DEFAULTS: readonly number[] = [0, 0, 0, 0, 300, 0.75, 0.78, 0.82, 8, 20, 5, 1, 511, 0, 0, 40, 3, 0];
const FOG_RANGES: ReadonlyArray<readonly [number, number] | null> = [
  [0, 100000], [0, 100000], [0, 100000], [-10000, 10000], [1, 100000], [0, 1], [0, 1], [0, 1],
  [0, 100000], [0, 100000], [0, 100000], [0, 1], null, [0, 1], [0, 1], [1, 100000], [0, 100000], null,
];

/** The `F` block's data line, read tolerantly (missing trailing fields keep their defaults) and clamped as Traxx's ClampFog. */
export function parseSitFog(line: string | null | undefined): SitFog {
  const values = [...FOG_DEFAULTS];
  if (line) line.split(",").slice(0, values.length).forEach((part, i) => {
    const v = i === 12 ? Number.parseInt(part, 10) : Number.parseFloat(part);
    if (Number.isFinite(v)) values[i] = v;
  });
  values.forEach((v, i) => {
    const r = FOG_RANGES[i];
    if (r) values[i] = !(v >= r[0]) ? r[0] : v > r[1] ? r[1] : v;
  });
  const [w, l, h, base, vis, r, g, b, half, edge, top, maxOp, wmask, round, wisp, wsize, wspd, bot] = values as [
    number, number, number, number, number, number, number, number, number, number, number, number, number, number, number, number, number, number];
  return { w, l, h, base, vis, color: [r, g, b], half, edge, top, maxOp, wmask, round, wisp, wsize, wspd, bot };
}

/** The F block's data line as Traxx writes it: C's %f for every field but wmask (%d). */
export function formatSitFogLine(fog: SitFog): string {
  const f = (v: number) => Math.fround(v).toFixed(6);
  return [fog.w, fog.l, fog.h, fog.base, fog.vis, ...fog.color, fog.half, fog.edge, fog.top, fog.maxOp].map(f).join(",")
    + `,${Math.trunc(fog.wmask)},` + [fog.round, fog.wisp, fog.wsize, fog.wspd, fog.bot].map(f).join(",");
}

export interface SitCourseSegment {
  /** Editor space, as sitWorldTriplet gives (2 units per foot horizontally, 2 ft height steps). */
  start: [number, number, number];
  end: [number, number, number];
  speedLimit: number;
  /** As stored; the parser's historical default when the `&` line is absent is 64. */
  trackWidth: number;
  /** The game loader's view (MONSTER.EXE 0x4e0970): feet, negative x and z wrapped by +8192 (+W in a track format version 6 world). */
  startFt: [number, number, number];
  endFt: [number, number, number];
  /** 1 in every stock SIT: the file holds straights only; the game builds the arcs between them. */
  ctype: number;
  cspeedType: number;
  cdecPoint: number;
  cspeed: number;
  lastEntry: number;
  /** cTrackWidth in feet; the game defaults it to 32 when the `&` line is absent. */
  trackWidthFt: number;
}

export interface SitCourse {
  segments: SitCourseSegment[];
  /** course_direction from the `c1Count,course_direction` line. */
  direction: number;
  /** Extended courses: which of the four `[Course N]` slots (0..3) this one is. */
  slot?: number;
}

export interface SitTruck {
  position: [number, number, number];
  theta: number;
  phi: number;
  psi: number;
  name: string;
  /** The "Your Truck (Not used anymore)" slot: a saved player slot, not a grid vehicle. */
  playerSlot?: boolean;
  /** The game loader's view of ipos: feet, negative x and z wrapped by +8192 (+W in a track format version 6 world). */
  positionFt?: [number, number, number];
  /** `!ap.courseToFollow`: the course this vehicle drives, 0 the primary and 1..4 the extended ones. */
  courseToFollow?: number;
  /**
   * The record's motion and race state (MONSTER.EXE's writer, 0x4c0360): zero in a level's own SIT, a race in
   * progress in a saved game's. Null where the record has no `bvel` line (MTM1, CPR).
   */
  state?: SitTruckState | null;
}

/** A SIT truck record's live lines (0x4c0360); see `Mtm2SitTruckState` in write.ts for each field. */
export interface SitTruckState {
  bvel: [number, number, number];
  rates: [number, number, number];
  frontAxle: [number, number];
  rearAxle: [number, number];
  frontOnGround: [number, number];
  rearOnGround: [number, number];
  gear: number;
  autopilot: number;
  cnumber: number;
  apControl: [number, number, number];
  /** Null when the record has no `@damageCode` line (a level's own SIT). */
  damageCode: number | null;
  heli: [number, number, number, number];
  heliPos: [number, number, number];
  segments: number;
  laps: number;
  staged: number;
  bonusLaps: number;
  finished: number;
  nextCheckpoint: number;
  totalRaceTime: number;
  fastestLap: number;
  dragTimer: number;
  /** 20 laps' times and each lap's 20 checkpoint times, as many as the record has. */
  lapTimes: number[];
  checkpointTimes: number[][];
}

export interface SitArena {
  modelName: string;
  x: number;
  y: number;
  sx: number;
  sy: number;
  /** The MTM2 `!stadiumFlag,x,z,sx,sz` form; false for the older `stadiumFlag,stadiumModelName`, which places nothing. */
  placed: boolean;
}

/**
 * A top-crush car as MONSTER.EXE reads it (`0x551660`): two parts sharing one rotation, the body
 * at `positionFt` and the cab at `position2Ft`, either named models or full sizes for both.
 */
export interface SitTopCrush {
  positionFt: [number, number, number];
  position2Ft: [number, number, number];
  theta: number;
  phi: number;
  psi: number;
  /** The model form: body and cab model names (normalized), else empty. */
  modelName: string;
  cabModelName: string;
  /** The size form: full `length, width, height` of the body and the cab (feet), else null. */
  sizeFt: [number, number, number] | null;
  size2Ft: [number, number, number] | null;
  mass: number;
  bvel: [number, number, number];
  /** p, q, r. */
  rates: [number, number, number];
}

export interface MtmSit {
  origin: SitOrigin;
  /** Line 0: the level file, normalized. */
  lvlName: string;
  lineCount: number;
  trackName: string | null;
  /**
   * The `Track Fly-By .AVI file` line as written. A leftover: MTM1's fly-by track preview was never
   * implemented, and no code plays it; MTM2 reuses the line for `sonicTrack`.
   */
  flyBy: string | null;
  /** The engine's hidden hard-track switch: the Fly-By line reads `Sonic` (MONSTER.EXE 0x551f90). */
  sonicTrack: boolean;
  /**
   * `$racetime, raceStartTime, dragDebugTimer`: the race clock from the countdown's start, the moment of GO and the
   * drag timer, seconds (0 in a level's own SIT, a race in progress in a saved game's); null where the SIT has no
   * such line.
   */
  raceTimes: [number, number, number] | null;
  localeName: string | null;
  /**
   * The header's file names, as written, or null where the SIT has no such line: the track's picture on the game's
   * setup screens ("Track Logo .BMP file"), its overhead map ("Track Map .BMP file", MTM1's zoom map), its description
   * ("Track Description .TXT file") and "Track Announcer .WAV file". The bitmaps and the text are `UI\` and `WORLD\`
   * entries of the game's UI archive.
   */
  logoBmp: string | null;
  mapBmp: string | null;
  descriptionTxt: string | null;
  announcerWav: string | null;
  /**
   * A drag strip's par time in seconds: MTM1 reads the fly-by line of a type 1 track as a number and draws the
   * computer's qualifying and simulated times within half a second of it (MONSTER.EXE 1.00, 0x4bbd60). Null when the
   * track is not a drag strip or the line is no number.
   */
  dragParTime: number | null;
  /** "Track Race Type" as stored; see sitTrackTypeName. */
  trackTypeCode: number | null;
  /** MTM1 and CPR: the CD audio track. */
  redbookTrack: number | null;
  /** MTM2 only. */
  ambientSound: number | null;
  /**
   * MTM2 only: the track length, ft. A Circuit's default lap count is `trunc(15000 / length + 1)`,
   * with 6000 when the line is missing (MONSTER.EXE CRace::init).
   */
  trackLength: number | null;
  weatherMask: number | null;
  /** Ramps, then boxes, then top-crush parts (body, cab) in file order. */
  boxes: SitBox[];
  primaryCourse: SitCourse | null;
  extendedCourses: SitCourse[];
  /** `*** Top Crush ***`: the cars as the engine reads them (the parts are also in `boxes`). */
  topCrush: SitTopCrush[];
  arena: SitArena | null;
  /** Null when the file has no *** Backdrop *** section. */
  backdropModelNames: string[] | null;
  trucks: SitTruck[];
  /**
   * `*** Cylinders ***`: the declared count and the section's lines as written. No engine draws
   * or collides with cylinders, so they are kept as text for a writer to carry over.
   */
  cylinders: { count: number; lines: string[] } | null;
  /** The "Track Longtitude, Latitude" value as written. */
  longitudeLatitude: string | null;
  /**
   * The saved race-state lines a level's SIT carries and no reader interprets, as written, so a writer can carry them
   * over: `viewmode,spotd,spotp,spoth,zoom`, `controlflag, autoShift, autoStage, bothStaged, bothStagedPrev` and
   * `stageComFlag, bonusLapFlag`. Null where the line is absent.
   */
  viewState: string | null;
  controlFlags: string | null;
  stageFlags: string | null;
  /** `backdropType` from the `backdropType,backdropCount` line; null when the file has no *** Backdrop *** section. */
  backdropType: number | null;
  /** What does not add up, such as a section declaring more records than it holds. */
  warnings: string[];
}

/*
  Which game a SIT came from.

  A SIT carries no version field and never names its game. The families are told apart by their
  record schema, which is stable because MTM2 added records to the MTM1 format and CPR forked
  that format for open wheel racing:

    CPR   adds a pit stop and driver aid block
    MTM2  adds weather and stadium records
    MTM1  has neither

  Every marker below appears in all of its own family's stock SITs and in none of the other two
  families' (47 stock SITs: MTM1 14, MTM2 15, CPR 18). MTM1 is the residual, because its schema
  is a strict subset of MTM2's. Community Patch 3 writes .SI2 only for MTM2, so that extension
  settles it on its own, and so does .SI3, the situation file of an MTM2 track in track format
  version 6 (https://openmtm2.github.io/proposals/track-format-v6, 5.1), the same text as a .SI2.
*/
const CPR_SIT_MARKERS = ["^currentPitStop", "@ap.guy2follow,ap.lineOffset,ap.place,ap.pit", "*** VARLOW ***"];
const MTM2_SIT_MARKERS = ["!ambient sound,track length,weather mask", "!stadiumFlag,x,z,sx,sz,stadiumModelName"];

export function detectSitOrigin(lines: readonly string[], sitTitle = ""): SitOrigin {
  if (/\.SI[23]$/i.test(sitTitle)) return "MTM2";
  const set = new Set(lines.map((line) => line.trim()));
  if (CPR_SIT_MARKERS.some((marker) => set.has(marker))) return "CPR";
  if (MTM2_SIT_MARKERS.some((marker) => set.has(marker))) return "MTM2";
  return "MTM1";
}

/*
  "Track Race Type" means different things in the two games that write it.

    MTM1 / MTM2   0 = unset, 1 = drag, 2 = circuit, 3 = rally, 4 = rumble
    CPR           4 = road, 5 = speedway, 6 = short oval, 7 = street

  The CPR names are CPREDIT's own ("4 = road, 5 = speedway, 6 = short oval, 7 = street :"), and
  the 17 stock tracks bear them out: Laguna Seca, Mid-Ohio, Road America, Portland and Detroit
  are 4; California and Michigan 5; Gateway, Homestead, Milwaukee, Nazareth and Rio 6; Surfers
  Paradise, Long Beach, Cleveland, Toronto and Vancouver 7.
*/
// Type 0 is the engine's free roam: no course is followed and no checkpoint tested (MTM1's HILLCLIM.SIT).
const MTM_TRACK_TYPES: Record<number, string> = { 0: "FREE ROAM", 1: "DRAG", 2: "CIRCUIT", 3: "RALLY", 4: "RUMBLE" };
const CPR_TRACK_TYPES: Record<number, string> = { 4: "ROAD", 5: "SPEEDWAY", 6: "SHORT OVAL", 7: "STREET" };

export function sitTrackTypeName(code: number, origin: SitOrigin): string {
  return (origin === "CPR" ? CPR_TRACK_TYPES : MTM_TRACK_TYPES)[code] ?? "UNKNOWN";
}

/*
  .SIT positions are feet; Traxx stores them as ipos = 2*feet horizontally and feet/2 vertically,
  wrapping negatives into the 16384-unit world (TrackPODFile.cpp Pod1SitToIpos). That holds for
  CPR too: its own altitude / 4 gives 4 ft CPR steps, carried as 2 ft legacy steps like the
  terrain, so the divisor is 2 for all three games.

  Traxx has to quantise, because ipos is an int: the original truncated with `2*(int)atof(..)`,
  which lost half-steps and walked positions downward on every load/save round trip, and the
  Community Patch 3 fork added a 1/256-step fraction per axis. Keeping the value as a float is
  strictly more precise than either.
*/
/*
  The same triplet as the game's course loader keeps it (MONSTER.EXE 0x4e0970): feet, with a
  negative x or z wrapped by +8192 ft (the 256 x 32 ft world) and y untouched. A track format
  version 6 world of N cells wraps by +W = 32 N ft instead (section 8.4).
*/
export function sitFeetTriplet(value: string, worldFt = 8192): [number, number, number] {
  const parts = value.split(",");
  if (parts.length < 3) return [0, 0, 0];
  const num = (v: string) => { const n = parseFloat(v.trim()); return Number.isFinite(n) ? n : 0; };
  let x = num(parts[0]);
  const y = num(parts[1]);
  let z = num(parts[2]);
  if (x < 0) x += worldFt;
  if (z < 0) z += worldFt;
  return [x, y, z];
}

export function sitWorldTriplet(value: string): [number, number, number] {
  const parts = value.split(",");
  if (parts.length < 3) return [0, 0, 0];
  let x = 2 * parseFloat(parts[0].trim());
  let y = 2 * parseFloat(parts[2].trim());
  const z = parseFloat(parts[1].trim()) / LEGACY_ALTITUDE_DIVISOR;
  if (!Number.isFinite(x)) x = 0;
  if (!Number.isFinite(y)) y = 0;
  if (x < 0) x += 16384;
  if (y < 0) y += 16384;
  return [x, y, Number.isFinite(z) ? z : 0];
}

const decoder = new TextDecoder("latin1");

/*
  The world the loader's feet are wrapped into while parseMtmSit runs (it is synchronous): 8192 ft,
  or W of a track format version 6 world, which the .SI3's .TXV gives (worldCells).
*/
let loadWorldFt = 8192;

/**
 * Parse a .SIT (MTM1, MTM2 or CPR). `sitTitle` lets the .SI2 or .SI3 extension settle the origin.
 * `worldFt` is the world the loader's feet (`positionFt`, `startFt`, `endFt`) wrap a negative x or
 * z into: 8192, or 32 * worldCells for a .SI3 track (track format version 6, 8.4).
 */
export function parseMtmSit(input: Uint8Array | string, sitTitle = "", { worldFt = 8192 }: { worldFt?: number } = {}): MtmSit {
  const saved = loadWorldFt;
  loadWorldFt = worldFt;
  try {
    return parseMtmSitIn(input, sitTitle);
  } finally {
    loadWorldFt = saved;
  }
}

function parseMtmSitIn(input: Uint8Array | string, sitTitle: string): MtmSit {
  const lines = toLines(typeof input === "string" ? input : decoder.decode(input));
  const origin = detectSitOrigin(lines, sitTitle);
  const valueAfter = (label: string) => {
    const at = indexOfLine(lines, label);
    return at >= 0 && at + 1 < lines.length ? lines[at + 1] : null;
  };

  const sit: MtmSit = {
    origin,
    lvlName: normalizePodPath(lines[0]),
    lineCount: lines.length,
    trackName: valueAfter("!Race Track Name")?.trim() ?? null,
    flyBy: valueAfter("Track Fly-By .AVI file")?.trim() ?? null,
    sonicTrack: valueAfter("Track Fly-By .AVI file")?.trim() === "Sonic",
    raceTimes: (() => {
      const at = lines.findIndex((line) => line.trim().startsWith("$racetime"));
      return at >= 0 && at + 1 < lines.length ? parseFloatTriplet(lines[at + 1]) : null;
    })(),
    localeName: valueAfter("Race Track Locale")?.trim() ?? null,
    logoBmp: valueAfter("Track Logo .BMP file")?.trim() || null,
    mapBmp: valueAfter("Track Map .BMP file")?.trim() || null,
    descriptionTxt: valueAfter("Track Description .TXT file")?.trim() || null,
    announcerWav: valueAfter("Track Announcer .WAV file")?.trim() || null,
    dragParTime: null,
    trackTypeCode: null,
    redbookTrack: null,
    ambientSound: null,
    trackLength: null,
    weatherMask: null,
    boxes: [],
    primaryCourse: null,
    topCrush: [],
    extendedCourses: [],
    arena: parseArena(lines),
    backdropModelNames: parseBackdrop(lines),
    trucks: parseTrucks(lines),
    cylinders: parseCylinders(lines),
    longitudeLatitude: valueAfter("Track Longtitude, Latitude")?.trim() ?? null,
    viewState: valueAfter("viewmode,spotd,spotp,spoth,zoom")?.trim() ?? null,
    controlFlags: valueAfter("controlflag, autoShift, autoStage, bothStaged, bothStagedPrev")?.trim() ?? null,
    stageFlags: valueAfter("stageComFlag, bonusLapFlag")?.trim() ?? null,
    backdropType: (() => {
      const at = indexOfLine(lines, "*** Backdrop ***");
      return at >= 0 && at + 2 < lines.length ? parseLeadingInt(lines[at + 2]) : null;
    })(),
    warnings: [],
  };
  const trackType = valueAfter("Track Race Type");
  if (trackType !== null) sit.trackTypeCode = parseLeadingInt(trackType);
  if (sit.trackTypeCode === 1 && sit.flyBy !== null && /^\d+(\.\d+)?$/.test(sit.flyBy)) sit.dragParTime = Number(sit.flyBy);
  /*
    @Redbook Audio Track: the CD audio track the game plays on this course. MTM1 and CPR have no
    ambient-sound field at all (that line is one of the two MTM2 markers), and carry this instead.
  */
  const redbook = valueAfter("@Redbook Audio Track");
  if (redbook !== null) sit.redbookTrack = parseLeadingInt(redbook);
  const ambient = valueAfter("!ambient sound,track length,weather mask");
  if (ambient !== null) {
    const parts = ambient.split(",");
    if (parts.length >= 3) {
      sit.ambientSound = parseLeadingInt(parts[0]);
      const length = parseFloat(parts[1]);
      sit.trackLength = Number.isFinite(length) ? length : null;
      sit.weatherMask = parseLeadingInt(parts[2]);
    }
  }

  parseBoxSection(lines, "*** Ramps ***", sit.boxes, true, sit.warnings);
  parseBoxSection(lines, "*** Boxes ***", sit.boxes, false, sit.warnings);
  parseTopCrushSection(lines, sit.boxes, sit.topCrush);
  parseCourses(lines, sit);
  return sit;
}

/*
  The records are read up to the next "*** Name ***" header only. The engine and Traxx read as
  many records as the count line declares, so a file declaring more than it holds sends them
  into the next section: a hand-edited Roanoke River declared 4096 boxes, held 4095, and the
  first course segment's "*****" line was read as the missing box. Such a file is reported, and
  only the records that are there are read.
*/
function parseBoxSection(lines: string[], sectionHeader: string, boxes: SitBox[], isRamp: boolean, warnings: string[]): void {
  const section = indexOfLine(lines, sectionHeader);
  if (section < 0 || section + 1 >= lines.length) return;
  const count = parseLeadingInt(lines[section + 1]);
  let sectionEnd = section + 2;
  while (sectionEnd < lines.length && !/^\*\*\* \S/.test(lines[sectionEnd])) sectionEnd++;
  let present = 0;
  for (let i = section + 2; i < sectionEnd; i++) if (lines[i].startsWith("********")) present++;
  if (present !== count) {
    const kind = isRamp ? "Ramp" : "Box";
    warnings.push(`${kind} count ${count} and real ${isRamp ? "ramp" : "object"} count ${present} doesn't match`);
  }
  let cursor = section + 2;
  let checkpointSequence = 0;
  for (let i = 0; i < Math.min(count, present); i++) {
    cursor = nextBlockStart(lines, cursor);
    if (cursor < 0) return;
    const box = parseBoxBlock(lines, cursor, isRamp);
    if (!isRamp && box.type === 6) box.checkpointSequence = checkpointSequence++;
    boxes.push(box);
    cursor++;
  }
}

function parseBoxBlock(lines: string[], blockStart: number, isRamp: boolean): SitBox {
  // BOXTYPE_RAMP is 99 (Include/TrackPODBox.h:37). 8 is TYPE_NO_COLLIDE_FACING, the billboard.
  const box: SitBox = { position: [0, 0, 0], theta: 0, phi: 0, psi: 0, length: 64, width: 64, height: 64, modelName: "", mass: 0, type: isRamp ? 99 : 0, flags: 0, checkpointSequence: -1 };
  const blockEnd = nextBlockStart(lines, blockStart + 1);
  const endIndex = blockEnd >= 0 ? blockEnd : lines.length;

  const iposIdx = indexOfLinePrefix(lines, "ipos", blockStart, endIndex);
  if (iposIdx >= 0 && iposIdx + 1 < lines.length) {
    box.position = sitWorldTriplet(lines[iposIdx + 1]);
    box.positionFt = sitFeetTriplet(lines[iposIdx + 1], loadWorldFt);
  }

  const anglesIdx = indexOfLinePrefix(lines, "theta,phi,psi", blockStart, endIndex);
  if (anglesIdx >= 0 && anglesIdx + 1 < lines.length) {
    const a = parseFloatTriplet(lines[anglesIdx + 1]);
    box.theta = a[0]; box.phi = a[1]; box.psi = a[2];
  }

  const modelIdx = indexOfLinePrefix(lines, "model", blockStart, endIndex);
  if (modelIdx >= 0 && modelIdx + 1 < lines.length) box.modelName = normalizePodPath(lines[modelIdx + 1]);
  const dimIdx = indexOfLinePrefix(lines, "length,width,height", blockStart, endIndex);
  if (dimIdx >= 0 && dimIdx + 1 < lines.length) {
    const sz = parseFloatTriplet(lines[dimIdx + 1]);
    box.length = Math.round(sz[0]); box.width = Math.round(sz[1]); box.height = Math.round(sz[2]);
    box.sizeFt = [sz[0], sz[1], sz[2]];
  }

  if (!isRamp) {
    const typeFlagsIdx = indexOfLinePrefix(lines, "!type,flags", blockStart, endIndex);
    if (typeFlagsIdx >= 0 && typeFlagsIdx + 1 < lines.length) {
      const parts = lines[typeFlagsIdx + 1].split(",");
      box.type = parseLeadingInt(parts[0] ?? "0");
      box.flags = parseLeadingInt(parts[1] ?? "0");
    }
  }

  const priorityIdx = indexOfLinePrefix(lines, "priority", blockStart, endIndex);
  if (priorityIdx >= 0 && priorityIdx + 1 < lines.length) box.priority = parseLeadingInt(lines[priorityIdx + 1]);

  const massIdx = indexOfLinePrefix(lines, "mass", blockStart, endIndex);
  if (massIdx >= 0 && massIdx + 1 < lines.length) box.mass = parseFloat(lines[massIdx + 1]) || 0;

  const soundIdx = indexOfLinePrefix(lines, "@sound effect entries", blockStart, endIndex);
  if (soundIdx >= 0) {
    const name = (row: string | undefined): string | null => {
      const v = (row ?? "").trim();
      return v === "" || /^null\.wav$/i.test(v) ? null : v;
    };
    box.hitSound = name(lines[soundIdx + 1]);
    box.loopSound = name(lines[soundIdx + 2]);
  }

  // The header line starts with the block's letter, "Llight rad,hgt,..."; the values are the line after it.
  const lightIdx = indexOfLinePrefix(lines, "Llight", blockStart, endIndex);
  if (lightIdx >= 0 && lightIdx + 1 < endIndex) box.lightFields = lines[lightIdx + 1].split(",").map((v) => parseLeadingFloat(v));
  if (box.type === BOX_LIGHT) box.light = parseSitLight(lightIdx >= 0 ? lines[lightIdx + 1] : null);

  // Community Patch 4's fog block sits where a light block would: "Ffog w,l,h,..." then its values.
  const fogIdx = indexOfLinePrefix(lines, "Ffog", blockStart, endIndex);
  if (fogIdx >= 0 && fogIdx + 1 < endIndex) box.fogFields = lines[fogIdx + 1].split(",").map((v) => parseLeadingFloat(v));
  if (box.type === BOX_FOG) box.fog = parseSitFog(fogIdx >= 0 ? lines[fogIdx + 1] : null);

  const ratesIdx = indexOfLinePrefix(lines, "p,q,r", blockStart, endIndex);
  if (ratesIdx >= 0 && ratesIdx + 1 < endIndex) box.rates = parseFloatTriplet(lines[ratesIdx + 1]);
  // The engine peeks one character after p,q,r: 'M' is a modern ramp's block, '*' the next record.
  if (isRamp && ratesIdx >= 0 && ratesIdx + 2 < endIndex && lines[ratesIdx + 2].startsWith("M")) {
    box.modernRamp = parseSitModernRamp(ratesIdx + 3 < endIndex ? lines[ratesIdx + 3] : "");
  }

  // Type 10 objects ("moving - use bvel" in Traxx's notes) travel along it: TPARK's train. Type 13 (Community Patch 3) too.
  const bvelIdx = indexOfLinePrefix(lines, "bvel", blockStart, endIndex);
  if (bvelIdx >= 0 && bvelIdx + 1 < lines.length) box.bvel = parseFloatTriplet(lines[bvelIdx + 1]);
  return box;
}

/** The modern ramp block's header line (Community Patch 4). */
export const SIT_MODERN_RAMP_HEADER = "Mramp front,centre,rear";
/** A modern ramp's value: its range and what a missing or unreadable one means. */
export const SIT_MODERN_RAMP_MIN = 0;
export const SIT_MODERN_RAMP_MAX = 300;
export const SIT_MODERN_RAMP_DEFAULT = 100;

/** The line after "Mramp front,centre,rear": "150" is [150, 100, 100], "999,-5,50" is [300, 0, 50]. */
export function parseSitModernRamp(line: string): [number, number, number] {
  const fields = line.split(",");
  const value = (i: number) => {
    const m = /^[ \t]*([-+]?\d+)/.exec(fields[i] ?? "");
    return m ? Math.min(SIT_MODERN_RAMP_MAX, Math.max(SIT_MODERN_RAMP_MIN, Number(m[1]))) : SIT_MODERN_RAMP_DEFAULT;
  };
  return [value(0), value(1), value(2)];
}

/*
  *** Top Crush *** - the cars a truck flattens by driving over them. Traxx writes these as their
  own section (TrackPODFile.cpp:2594-2680), and each record is two objects: ipos / modelName, the
  part that never changes, and ipos2 / cabModelName, an animated BIN with two frames (before and
  after crushing) that the game morphs between. ipos2 is ipos plus the editor's crush offset.
  Each part becomes a box of type BOXTYPE_CRUSH (98, Include/TrackPODBox.h).
*/
const BOXTYPE_CRUSH = 98;

function parseTopCrushSection(lines: string[], boxes: SitBox[], cars: SitTopCrush[]): void {
  const section = indexOfLine(lines, "*** Top Crush ***");
  if (section < 0 || section + 1 >= lines.length) return;
  const count = parseLeadingInt(lines[section + 1]);
  const sectionEnd = indexOfLine(lines, "*** Course ***");
  const limit = sectionEnd > section ? sectionEnd : lines.length;
  let cursor = section + 2;
  for (let i = 0; i < count; i++) {
    cursor = nextBlockStart(lines, cursor);
    if (cursor < 0 || cursor >= limit) return;
    const next = nextBlockStart(lines, cursor + 1);
    const blockEnd = Math.min(limit, next >= 0 ? next : limit);
    const start = cursor;
    const valueAfter = (label: string) => {
      for (let k = start + 1; k < blockEnd - 1; k++) if (lines[k].trim() === label) return lines[k + 1].trim();
      return null;
    };
    const ipos = valueAfter("ipos");
    const ipos2 = valueAfter("ipos2") ?? ipos;
    const angles = parseFloatTriplet(valueAfter("theta,phi,psi") ?? "0,0,0");
    const modelOf = (value: string | null) => {
      const name = value ? normalizePodPath(value) : "";
      return name && !name.startsWith("NULL") ? name : "";
    };
    const common = {
      theta: angles[0], phi: angles[1], psi: angles[2],
      length: 64, width: 64, height: 64, mass: 0, type: BOXTYPE_CRUSH, flags: 0,
      checkpointSequence: -1, crushGroup: i,
    };
    /*
      The engine reads the record by position (0x551660): label and value lines after the
      delimiter, ipos, ipos2, the angles, then either modelName and cabModelName (when the label
      reads exactly "modelName") or the two size lines, then mass, bvel and p,q,r.
    */
    const value = (k: number) => (start + 2 + 2 * k < blockEnd ? lines[start + 2 + 2 * k].trim() : null);
    const label = (k: number) => (start + 1 + 2 * k < blockEnd ? lines[start + 1 + 2 * k].trim() : null);
    const modelForm = label(3) === "modelName";
    const sizes = (k: number) => (modelForm ? null : parseFloatTriplet(value(k) ?? "0,0,0"));
    if (ipos) {
      const car: SitTopCrush = {
        positionFt: sitFeetTriplet(ipos, loadWorldFt), position2Ft: sitFeetTriplet(ipos2!, loadWorldFt),
        theta: angles[0], phi: angles[1], psi: angles[2],
        modelName: modelForm ? modelOf(value(3)) : "", cabModelName: modelForm ? modelOf(value(4)) : "",
        sizeFt: sizes(3), size2Ft: sizes(4),
        mass: parseLeadingFloat(value(5) ?? "0"),
        bvel: parseFloatTriplet(value(6) ?? "0,0,0"),
        rates: parseFloatTriplet(value(7) ?? "0,0,0"),
      };
      cars.push(car);
      const sized = (sz: [number, number, number] | null) => (sz ? { length: sz[0], width: sz[1], height: sz[2], sizeFt: sz } : {});
      boxes.push({ ...common, ...sized(car.sizeFt), mass: car.mass, position: sitWorldTriplet(ipos), positionFt: car.positionFt, modelName: modelOf(valueAfter("modelName")), crushRole: "body" });
      boxes.push({ ...common, ...sized(car.size2Ft), mass: car.mass, position: sitWorldTriplet(ipos2!), positionFt: car.position2Ft, modelName: modelOf(valueAfter("cabModelName")), crushRole: "cab" });
    }
    cursor = blockEnd;
  }
}

function parseCourses(lines: string[], sit: MtmSit): void {
  const courseSection = indexOfLine(lines, "*** Course ***");
  if (courseSection < 0 || courseSection + 2 >= lines.length) return;
  sit.primaryCourse = { segments: [], direction: parseLeadingInt(lines[courseSection + 2]?.split(",")[1]) };
  const count = parseLeadingInt(lines[courseSection + 2]);
  parseCourseBlocks(lines, courseSection + 3, count, sit.primaryCourse);
  const extSection = indexOfLine(lines, "@*********** Extended Course Definitions *************");
  if (extSection >= 0 && extSection + 1 < lines.length) {
    const extCount = Math.min(4, parseLeadingInt(lines[extSection + 1]));
    let c = extSection + 2;
    for (let i = 0; i < extCount && c < lines.length; i++) {
      const course: SitCourse = {
        segments: [],
        direction: c + 1 < lines.length ? parseLeadingInt(lines[c + 1].split(",")[1]) : 0,
      };
      const segCount = c + 1 < lines.length ? parseLeadingInt(lines[c + 1]) : 0;
      course.slot = i;
      c = parseCourseBlocks(lines, c + 2, segCount, course);
      if (course.segments.length) sit.extendedCourses.push(course);
    }
  }
}

/*
  Each segment's lines are looked up within its own block (up to the next "****" line). The
  `&cSpeedLimit,cTrackWidth` line is optional: the game reads it only when the next character is
  `&` and otherwise uses 0 and 32 ft (MONSTER.EXE 0x4e0970), so a search that ran on into the next
  segment would borrow its values.
*/
function parseCourseBlocks(lines: string[], startCursor: number, count: number, course: SitCourse): number {
  let cursor = startCursor;
  for (let i = 0; i < count; i++) {
    cursor = nextBlockStart(lines, cursor);
    if (cursor < 0) return lines.length;
    const next = nextBlockStart(lines, cursor + 1);
    const blockEnd = next < 0 ? lines.length : next;
    const segment: SitCourseSegment = {
      start: [0, 0, 0], end: [0, 0, 0], speedLimit: 0, trackWidth: 64,
      startFt: [0, 0, 0], endFt: [0, 0, 0], ctype: 0, cspeedType: 0, cdecPoint: 0, cspeed: 0, lastEntry: 0,
      trackWidthFt: 32,
    };
    const valueLine = (label: string) => {
      const at = indexOfLinePrefix(lines, label, cursor, blockEnd);
      return at >= 0 && at + 1 < blockEnd ? lines[at + 1] : null;
    };
    const types = valueLine("ctype,cspeed_type");
    if (types !== null) {
      const parts = types.split(",");
      segment.ctype = parseLeadingInt(parts[0]);
      segment.cspeedType = parseLeadingInt(parts[1]);
    }
    const cstart = valueLine("cstart");
    if (cstart !== null) {
      segment.start = sitWorldTriplet(cstart);
      segment.startFt = sitFeetTriplet(cstart, loadWorldFt);
    }
    const cend = valueLine("cend");
    if (cend !== null) {
      segment.end = sitWorldTriplet(cend);
      segment.endFt = sitFeetTriplet(cend, loadWorldFt);
    }
    const speeds = valueLine("cdec_point,cspeed,lastentry");
    if (speeds !== null) {
      const parts = speeds.split(",");
      segment.cdecPoint = parseLeadingFloat(parts[0]);
      segment.cspeed = parseLeadingFloat(parts[1]);
      segment.lastEntry = parseLeadingInt(parts[2]);
    }
    const limits = valueLine("&cSpeedLimit,cTrackWidth");
    if (limits !== null) {
      const parts = limits.split(",");
      segment.speedLimit = parseLeadingFloat(parts[0] ?? "0");
      segment.trackWidth = parseLeadingFloat(parts[1] ?? "64");
      segment.trackWidthFt = parseLeadingFloat(parts[1] ?? "32");
    }
    course.segments.push(segment);
    cursor++;
  }
  // Extended-course callers need the next [Course N] header, not a position inside the final
  // segment body; returning at its delimiter made every later course read `1,0` as its count.
  while (cursor < lines.length && !lines[cursor].startsWith("[Course ")) cursor++;
  return cursor;
}

function parseCylinders(lines: string[]): { count: number; lines: string[] } | null {
  const section = indexOfLine(lines, "*** Cylinders ***");
  if (section < 0 || section + 1 >= lines.length) return null;
  let end = section + 2;
  while (end < lines.length && !lines[end].startsWith("*** ")) end++;
  return { count: parseLeadingInt(lines[section + 1]), lines: lines.slice(section + 2, end) };
}

/*
  *** Stadium *** - the arena. An arena track carries its model here rather than in the Backdrop
  block, and the writer then emits backdropCount 0 (TrackPODFile.cpp:5288-5318). Two line
  formats, discriminated by the leading '!' (TrackPODFile.cpp:2686-2737):

    !stadiumFlag,x,z,sx,sz,stadiumModelName      MTM2: placed, with a grid footprint
    stadiumFlag,stadiumModelName                 older form: model only, placed at 0,0

  A leading flag of 0 means the block is present but the track is not an arena. sx/sz are the
  footprint in grid cells, used by the editor and the game's terrain flattening.
*/
function parseArena(lines: string[]): SitArena | null {
  const section = indexOfLine(lines, "*** Stadium ***");
  if (section < 0 || section + 2 >= lines.length) return null;
  const header = (lines[section + 1] ?? "").trim();
  const fields = (lines[section + 2] ?? "").split(",");
  if (!parseLeadingInt(fields[0])) return null;
  if (header.startsWith("!stadiumFlag")) {
    if (fields.length < 6) return null;
    const modelName = normalizePodPath(fields[5]);
    if (!modelName) return null;
    return { modelName, x: parseLeadingInt(fields[1]), y: parseLeadingInt(fields[2]), sx: parseLeadingInt(fields[3]), sy: parseLeadingInt(fields[4]), placed: true };
  }
  if (header.startsWith("stadiumFlag")) {
    if (fields.length < 2) return null;
    const modelName = normalizePodPath(fields[1]);
    if (!modelName) return null;
    return { modelName, x: 0, y: 0, sx: 0, sy: 0, placed: false };
  }
  return null;
}

function parseBackdrop(lines: string[]): string[] | null {
  const section = indexOfLine(lines, "*** Backdrop ***");
  if (section < 0 || section + 4 >= lines.length) return null;
  const countLine = lines[section + 2];
  const comma = countLine.indexOf(",");
  const backdropCount = comma >= 0 ? parseLeadingInt(countLine.slice(comma + 1)) : 0;
  const names: string[] = [];
  for (let i = 0; i < Math.min(backdropCount, 64); i++) {
    const line = lines[section + 4 + i];
    if (!line || line.startsWith("***")) break;
    const modelName = normalizePodPath(line);
    if (modelName) names.push(modelName);
  }
  return names;
}

function parseTrucks(lines: string[]): SitTruck[] {
  const trucks: SitTruck[] = [];
  // Slot 0, under "*** Your Truck (Not used anymore) ***" with no block delimiter, is a saved
  // player slot rather than a vehicle standing on the grid.
  const playerSection = indexOfLine(lines, "*** Your Truck (Not used anymore) ***");
  if (playerSection >= 0) trucks.push({ ...parseTruckBlock(lines, playerSection + 1), playerSlot: true });
  const vehicleSection = indexOfLine(lines, "*** Vehicles ***");
  if (vehicleSection < 0 || vehicleSection + 1 >= lines.length) return trucks;
  const count = parseLeadingInt(lines[vehicleSection + 1]);
  let cursor = vehicleSection + 2;
  for (let i = 0; i < count; i++) {
    cursor = nextBlockStart(lines, cursor);
    if (cursor < 0) return trucks;
    trucks.push(parseTruckBlock(lines, cursor + 1));
    cursor++;
  }
  return trucks;
}

function parseTruckBlock(lines: string[], startIdx: number): SitTruck {
  const truck: SitTruck = { position: [0, 0, 0], theta: 0, phi: 0, psi: 0, name: "" };
  const nameIdx = indexOfLinePrefix(lines, "truckFile", startIdx);
  if (nameIdx >= 0 && nameIdx + 1 < lines.length) truck.name = lines[nameIdx + 1].trim();
  const iposIdx = indexOfLinePrefix(lines, "ipos", startIdx);
  if (iposIdx >= 0 && iposIdx + 1 < lines.length) {
    truck.position = sitWorldTriplet(lines[iposIdx + 1]);
    truck.positionFt = sitFeetTriplet(lines[iposIdx + 1], loadWorldFt);
  }
  const anglesIdx = indexOfLinePrefix(lines, "theta,phi,psi", startIdx);
  if (anglesIdx >= 0 && anglesIdx + 1 < lines.length) {
    const a = parseFloatTriplet(lines[anglesIdx + 1]);
    truck.theta = a[0]; truck.phi = a[1]; truck.psi = a[2];
  }
  // Within this record: the next one starts at a delimiter or a section header. The player slot's record opens on
  // its own delimiter (it follows the section header directly), which is not the end of it.
  let end = lines[startIdx]?.startsWith("****") ? startIdx + 1 : startIdx;
  while (end < lines.length && !lines[end].startsWith("****")) end++;
  const followIdx = indexOfLinePrefix(lines, "!ap.courseToFollow", startIdx, end);
  if (followIdx >= 0 && followIdx + 1 < lines.length) truck.courseToFollow = parseLeadingInt(lines[followIdx + 1]);
  truck.state = parseTruckState(lines, startIdx);
  return truck;
}

/** The numbers on the line after `label` in [start, end), or null. */
function numbersAfter(lines: readonly string[], label: string, start: number, end: number): number[] | null {
  const at = indexOfLinePrefix(lines, label, start, end);
  if (at < 0 || at + 1 >= lines.length) return null;
  return lines[at + 1].split(",").map((part) => parseLeadingFloat(part));
}

/**
 * A truck record's live lines, from its first line to the next record's delimiter or section header (the lap and
 * checkpoint times' own star lines have no space after the stars).
 */
function parseTruckState(lines: readonly string[], startIdx: number): SitTruckState | null {
  let end = lines[startIdx]?.startsWith("****") ? startIdx + 1 : startIdx;
  while (end < lines.length && !(lines[end].trim() === "*********************************************" || /^\*\*\* \S/.test(lines[end].trim()))) end++;
  const bvel = numbersAfter(lines, "bvel", startIdx, end);
  if (!bvel) return null;
  const n = (label: string, count: number) => {
    const values = numbersAfter(lines, label, startIdx, end) ?? [];
    return Array.from({ length: count }, (_, i) => values[i] ?? 0);
  };
  const damage = numbersAfter(lines, "@damageCode", startIdx, end);
  const race = n("^segments", 6), times = n("totalracetime", 3), ap = n("ap.autopilot", 2);
  const lapTimes: number[] = [], checkpointTimes: number[][] = [];
  for (let i = startIdx; i < end; i++) {
    if (lines[i].trim() !== "***Lap time***") continue;
    lapTimes.push(parseLeadingFloat(lines[i + 1]));
    const splits: number[] = [];
    if (lines[i + 2]?.trim() === "*****Checkpoint times*****") for (let k = 0; k < 20 && i + 3 + k < end; k++) splits.push(parseLeadingFloat(lines[i + 3 + k]));
    checkpointTimes.push(splits);
  }
  const pair = (v: number[]) => [v[0], v[1]] as [number, number];
  return {
    bvel: [bvel[0] ?? 0, bvel[1] ?? 0, bvel[2] ?? 0], rates: n("p,q,r", 3) as [number, number, number],
    frontAxle: pair(n("faxle.angle", 2)), rearAxle: pair(n("raxle.angle", 2)),
    frontOnGround: pair(n("faxle.rtire", 2)), rearOnGround: pair(n("raxle.rtire", 2)),
    gear: n("xm.gear", 1)[0], autopilot: ap[0], cnumber: ap[1], apControl: n("ap.speed_control", 3) as [number, number, number],
    damageCode: damage ? damage[0] >>> 0 : null,
    heli: n("$heliTimer", 4) as [number, number, number, number], heliPos: n("heliPos", 3) as [number, number, number],
    segments: race[0], laps: race[1], staged: race[2], bonusLaps: race[3], finished: race[4], nextCheckpoint: race[5],
    totalRaceTime: times[0], fastestLap: times[1], dragTimer: times[2], lapTimes, checkpointTimes,
  };
}

/** An MTM-family .LVL: the level's asset references and environment, by line. */
export interface MtmLvl {
  lineCount: number;
  /**
   * Line 1. MONSTER.EXE (0x4d4d70) treats 4 as an old MTM level: the old MTM palette, and
   * checkpoint models drawn. Every stock MTM2 level has 0.
   */
  levelType: number;
  /** Line 1: the track text file (DATA\\<stem>.TXT), as written; null when absent. */
  textName: string | null;
  /** Line 2: the heightfield .RAW. */
  rawName: string;
  /** Line 3: the colour (texture index) grid .CLR. */
  clrName: string;
  /** Line 4: the level palette .ACT; its fog map is the same stem with .MAP. */
  actName: string;
  /** Line 5: the terrain texture list .TEX; its type table is the same stem with .TTY. */
  texName: string;
  /** Lines 6 to 9: the blank-height .RAW, .PUP, .ANI and .TDF names, as written; null when absent. */
  zeroRawName: string | null;
  pupName: string | null;
  aniName: string | null;
  tdfName: string | null;
  /** Line 10: the sky .RAW, when the line is a .RAW that is not NULL. */
  skyRawName: string | null;
  /** Line 11: the sky's .ACT. */
  skyActName: string | null;
  /** Lines 12 and 13: the .DEF and .NAV names, as written; null when absent. */
  defName: string | null;
  navName: string | null;
  /** Line 14: the music file as written (null when absent). */
  musicName: string | null;
  /** Line 15: the fog table (FOG\\<stem>.FOG, 4096 bytes), as written; null when absent. */
  fogName: string | null;
  /** Line 16: the lighting map .LTE. */
  lteName: string | null;
  /** Lines 17-21. */
  sunVector: [number, number, number] | null;
  shadowIntensity: number | null;
  sunPosition: [number, number, number] | null;
  sunIntensity: number | null;
  levelValue: number | null;
  /** MTM2 only: the raw value after the !waterHeight label. */
  waterHeight: number | null;
}

/** Parse an MTM-family .LVL. Returns null when it has fewer than six lines. */
export function parseMtmLvl(input: Uint8Array | string): MtmLvl | null {
  const lines = toLines(typeof input === "string" ? input : decoder.decode(input));
  if (lines.length < 6) return null;
  const at = (i: number) => (lines.length > i ? lines[i] : null);
  const skyRaw = at(10) === null ? null : normalizePodPath(at(10));
  const lvl: MtmLvl = {
    lineCount: lines.length,
    levelType: parseLeadingInt(lines[0]),
    textName: at(1),
    rawName: normalizePodPath(lines[2]),
    clrName: normalizePodPath(lines[3]),
    actName: normalizePodPath(lines[4]),
    texName: normalizePodPath(lines[5]),
    zeroRawName: at(6),
    pupName: at(7),
    aniName: at(8),
    tdfName: at(9),
    skyRawName: skyRaw && !skyRaw.startsWith("NULL") && skyRaw.endsWith(".RAW") ? skyRaw : null,
    skyActName: lines.length > 11 ? normalizePodPath(lines[11]) : null,
    defName: at(12),
    navName: at(13),
    musicName: at(14),
    fogName: at(15),
    lteName: lines.length > 16 ? normalizePodPath(lines[16]) : null,
    sunVector: lines.length > 17 ? parseIntTriplet(lines[17]) : null,
    shadowIntensity: lines.length > 18 ? parseLeadingInt(lines[18]) : null,
    sunPosition: lines.length > 19 ? parseIntTriplet(lines[19]) : null,
    sunIntensity: lines.length > 20 ? parseLeadingInt(lines[20]) : null,
    levelValue: lines.length > 21 ? parseLeadingInt(lines[21]) : null,
    waterHeight: null,
  };
  const waterIdx = indexOfLine(lines, "!waterHeight");
  if (waterIdx >= 0 && waterIdx + 1 < lines.length) lvl.waterHeight = parseLeadingInt(lines[waterIdx + 1]);
  return lvl;
}

/**
 * The names a .TEX terrain texture list declares, normalized, in slot order. The same format in
 * every SIT- and LVL-family game: a count, then one name per line.
 */
export function parseTexList(input: Uint8Array | string): string[] {
  const lines = toNonEmptyLines(typeof input === "string" ? input : decoder.decode(input));
  const count = parseInt(lines[0] ?? "0", 10);
  const names: string[] = [];
  for (let i = 0; i < count && i + 1 < lines.length; i++) names.push(normalizePodPath(lines[i + 1]));
  return names;
}

/** A .TTY entry: a texture's surface type (value / 100) and depth (value % 100). */
export interface TtyEntry {
  name: string;
  value: number;
  type: number;
  depth: number;
}

export function parseTty(input: Uint8Array | string): TtyEntry[] {
  const lines = toNonEmptyLines(typeof input === "string" ? input : decoder.decode(input));
  const count = parseInt(lines[0] ?? "0", 10);
  const out: TtyEntry[] = [];
  for (let i = 0; i < count && i + 1 < lines.length; i++) {
    const line = lines[i + 1].toUpperCase();
    const comma = line.indexOf(",");
    if (comma < 0) continue;
    const value = parseInt(line.slice(comma + 1), 10) || 0;
    out.push({ name: line.slice(0, comma), value, type: Math.floor(value / 100), depth: value % 100 });
  }
  return out;
}

function indexOfLine(lines: readonly string[], value: string): number {
  for (let i = 0; i < lines.length; i++) if (lines[i] === value) return i;
  return -1;
}

function indexOfLinePrefix(lines: readonly string[], prefix: string, startIndex = 0, endIndex = lines.length): number {
  for (let i = startIndex; i < endIndex && i < lines.length; i++) if (lines[i].startsWith(prefix)) return i;
  return -1;
}

function nextBlockStart(lines: readonly string[], startIndex: number): number {
  for (let i = Math.max(0, startIndex); i < lines.length; i++) if (lines[i].startsWith("********")) return i;
  return -1;
}

function parseIntTriplet(value: string): [number, number, number] | null {
  const parts = value.split(",");
  if (parts.length < 3) return null;
  return [parseInt(parts[0].trim(), 10), parseInt(parts[1].trim(), 10), parseInt(parts[2].trim(), 10)];
}

function parseFloatTriplet(value: string): [number, number, number] {
  const parts = value.split(",");
  return [parseLeadingFloat(parts[0] ?? "0"), parseLeadingFloat(parts[1] ?? "0"), parseLeadingFloat(parts[2] ?? "0")];
}

function parseLeadingInt(value: string | undefined): number {
  return parseInt((value ?? "").trim(), 10) || 0;
}

function parseLeadingFloat(value: string | undefined): number {
  return parseFloat((value ?? "").trim()) || 0;
}

function toLines(text: string): string[] {
  return text.replace(/\r\n/g, "\n").replace(/\r/g, "\n").split("\n");
}

function toNonEmptyLines(text: string): string[] {
  return toLines(text).map((l) => l.trim()).filter(Boolean);
}


/*
  MTM2 situation file extensions, the ones a reader lists as tracks: .SIT (retail), .SI2
  (Community Patch 3 and 4) and .SI3 (track format version 6). Each is its own track: a .SIT or
  .SI2 beside a .SI3 of the same stem is a different track, read by today's rules, never a
  fallback for the .SI3 one (track format version 6, 5.1).
*/
export const MTM2_SITUATION_EXTENSIONS = ["SIT", "SI2", "SI3"] as const;
export type Mtm2SituationExtension = typeof MTM2_SITUATION_EXTENSIONS[number];

/** The situation extension of an entry name (SIT, SI2 or SI3), or null for anything else. */
export function mtm2SituationExtension(name: string): Mtm2SituationExtension | null {
  const m = /\.(SIT|SI2|SI3)$/i.exec(name);
  return m ? m[1]!.toUpperCase() as Mtm2SituationExtension : null;
}

/** True for a track format version 6 situation file (WORLD\<stem>.SI3). */
export function isMtm2V6Situation(name: string): boolean {
  return mtm2SituationExtension(name) === "SI3";
}
