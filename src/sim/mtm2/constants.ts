/*
  Every number the Monster Truck Madness 2 simulation uses, with where it comes from.

  Source: OpenMTM2's docs/MTM2_PHYSICS.md ("§n") and docs/MONSTER_EXE_ANALYSIS.md ("A§n"),
  both derived from MONSTER.EXE 2.00.42. Nothing here is fitted or tuned.

  Units: feet, seconds, radians, pounds (weights), slugs (masses), pounds-force.
*/

/** Gravity, ft/s² (§8.7). */
export const G = 32.174;
/** 1 / G: pounds to slugs (§8.7). */
export const INV_G = 0.031081;

/** Air and water densities used for drag, slug/ft³ (§2.3). */
export const AIR_DENSITY = 0.002377;
export const WATER_DRAG_DENSITY = 0.15;

/**
 * The rules that differ between the two games' builds of this simulation. Monster Truck Madness
 * (1996, version 1.00) runs the same vehicle model with these differences, each read from its
 * executable (OpenMTM2 docs/MTM1_MONSTER_EXE_ANALYSIS.md 4.3); nothing else is known to differ.
 */
export interface Mtm2Rules {
  id: "mtm2" | "mtm1" | "evo1" | "evo2" | "cpr" | "cp4";
  /** Drag density of water, slug/ft³: a submerged part drags 6.7 times harder in MTM1. */
  waterDragDensity: number;
  /** Ground below the water level reads deep water (type 13), or ice in Snow. MTM1 has neither. */
  deepWater: boolean;
  /** Rain and Snow lower the grip. MTM1 has no weather. */
  weatherGrip: boolean;
  /** Hull impacts are reported for crash damage (the host's to honour). */
  crashDamage: boolean;
  /**
   * A tire against a tire, the velocity the force is made from: half the relative velocity
   * (MTM2), or axis by axis the relative velocity unless the faster point's own is smaller (MTM1).
   */
  wheelImpact: "half" | "smaller";
  /** A tire against a tire, the factor on the spinning tires' climb. */
  wheelSpinClimb: number;
  /** Whether a tire's spin counts in that climb only while it is on the ground. */
  wheelSpinNeedsGround: boolean;
  /*
    Handling changes a host may ask for; neither game has them, and leaving them out is the game's handling
    (SIM_MTM2.md, "Optional handling"). The aero damping of §14.7 is scaled, not replaced.
  */
  /** Pitch from the pedals with all four wheels off: rad/s² for a full throttle (nose up) or full brakes (nose down). Default 0. */
  airPitchControl?: number;
  /** The aero damping of the roll, pitch and yaw rates with all four wheels off, as a share of the game's. Default 1. */
  airRotationDamping?: number;
  /** The aero damping of the yaw rate with a wheel down, as a share of the game's. Default 1. */
  groundYawDamping?: number;
  /*
    Community Patch 4's rules (OpenMTM2 docs/CP4_EXE_ANALYSIS.md 10 and 11; its author published no source
    code). Absent means the retail game's behaviour; `src/sim/cp4/rules.ts` sets them all.
  */
  /** The fixed tick, s, and the substep used online or when asked (10.2). The host steps with them. */
  tickS?: number;
  substepS?: number;
  /** The suspension extension rate is clamped to +-this, ft/s (10.3). */
  suspVelMaxFtPerSec?: number;
  /** The terrain wheel probe's penetration is capped at this, ft (10.3). */
  terrainComprMaxFt?: number;
  /** Velocities are zeroed at rest only with at least this many ground contacts, wheels plus hull (10.3). */
  restNeedsContacts?: number;
  /** The tire's surface is read at its bottom, so a lake is deep water only when the tire is in it (10.3). */
  surfaceAtPoint?: boolean;
  /** A computer truck's grip factor times this, offline and outside drag races (10.4). */
  aiGrip?: number;
  /**
   * A computer truck's grip limit and its autopilot steering slew times these in drag races, under CP4's classic drag
   * AI only: online or on a version 6 world (StepContext `v6World`); 10.4.
   */
  dragCpuGrip?: number;
  dragCpuSteerSlew?: number;
  /** With a computer truck on Professional on a Sonic track: tire_cf, straight_brake and curve_speed (10.4). */
  sonicTireCf?: number;
  sonicStraightBrake?: number;
  sonicCurveSpeed?: number;
  /** The hull solver's recovery is capped at the force that stops the closing speed (11.7). */
  impulseCap?: boolean;
  /** Bottoming cancels this share of what it would on a small prop (11.7). */
  bottomPropShare?: number;
  /** A small prop is shorter than this times the tire radius (11.1). */
  smallPropRatio?: number;
  /** Box models off their vertical centre shift the collision box (10.6); the host builds the boxes. */
  offCentreCollision?: boolean;
  /** 1: boxes with a triangle shape collide by their triangles (11); 0 or absent: box faces. */
  collisionMode?: 0 | 1;
  /**
   * What the automatic gearbox leaves of a human driver's torque. Default 0.9, the retail game's; Community Patch 4
   * beta 0.56 hotfix 1 dropped it (1).
   */
  autoShiftTorque?: number;
  /**
   * In Reverse, while a wheel still rolls forward, the engine gives at least its torque at this rpm (Community Patch 4
   * beta 0.56 hotfix 1: 800), so the truck stops and backs up. Absent: the retail game's.
   */
  reverseTorqueRpm?: number;
  /** A pushed prop that stands sunk in the ground comes out of it as it travels, not at once (Community Patch 4 beta 0.56). */
  sunkProps?: boolean;
  /**
   * Accurate Hit Spin (Community Patch 4 beta 0.56's `[Game] hitSpin`, off unless asked): a pushed prop turns as where it
   * was hit says, about its model's own centre of gravity when it gives one (`SimBox.massPoint`). sim/cp4/hit-spin.ts.
   */
  hitSpin?: boolean;
  /**
   * Loops built of flat boxes with no model hold a truck (Community Patch 4 beta 0.56's `[Collision] boxLoops`). The host
   * marks them when it builds the level's boxes (`markBoxLoops`, sim/cp4/box-loops.ts); the wheels read the marks.
   */
  boxLoops?: boolean;
  /**
   * The most an obstacle's edge moves a wheel out of its way in one step, either way, in tire radii (Community Patch 4
   * beta 0.56: 2); the host gives it to the edge tests (`EdgeContext.maxDepthRadii`).
   */
  edgeDepthRadii?: number;
  triangles?: TriangleCollisionRules;
}

/** Community Patch 4's [Collision] keys as the triangle solver reads them (CP4_EXE_ANALYSIS.md 11.1). */
export interface TriangleCollisionRules {
  /** Support spokes 1..9, the circle profile, and the pick when the profile is off (0 deepest, 1 nearest, 2 least). */
  supportSpokes: number;
  supportProfile: boolean;
  supportPick: 0 | 1 | 2;
  /** The support cylinder, its hold in ticks, and its extra reach, ft. */
  supportCylinder: boolean;
  supportCylHoldTicks: number;
  supportSlackFt: number;
  /** The support cap, ft, and whether it applies only on small props. */
  supportComprMaxFt: number;
  supportClampSmall: boolean;
  /** The tire cylinder is cut at the sidewalls (a capsule when false). */
  cylinderTreadClip: boolean;
  /** Walls: drivable hits become springs; short props below this share of the radius too (0 off). */
  wallSkipDrivable: boolean;
  wallShortPropPct: number;
  /** The climb blend and its smoothstep ramp; the lift guard; the reference point is the hit (else P). */
  climbBlend: boolean;
  climbBlendLo: number;
  climbBlendHi: number;
  climbLiftGuard: boolean;
  dropFromHit: boolean;
  /** Wall depth: cap, ft; damping reference, ft/s (0 off); the share kept each tick. */
  wallComprMaxFt: number;
  wallDampRefFtPerSec: number;
  wallCorrect: number;
  /** The cylinder supplies walls the rays missed, pushable props only. */
  wallCylinder: boolean;
  /** Box corners further than this from every triangle are not tested against the tires, ft. */
  phantomCornerFt: number;
  /** A box's corners are raycast against another box's triangles. */
  boxOnTri: boolean;
  /** Small props: recovery scaled by height (off in CP4) and capped at this share of the truck weight. */
  smallPropImpulse: boolean;
  smallPropMaxG: number;
  /**
   * Beta 0.54 hotfix 2's keyframed shapes (CP4_EXE_ANALYSIS.md 20): a contact on one carries the moving surface's
   * velocity (kfSurfaceVel), and a probe that went into a closed part is pushed back out of the face it came in by
   * (kfEntrySide). Only boxes whose shape is keyframed (sim/cp4/kf-shape.ts) are concerned.
   */
  kfSurfaceVel?: boolean;
  kfEntrySide?: boolean;
  /**
   * Beta 0.54 hotfix 4's loops (CP4_EXE_ANALYSIS.md 21, `meshFullSupport`): a tire held up by a surface model (a static
   * model with a .SRF, `SimBox.surfaceBox`) presses with its whole load along the face's normal, whatever way the face
   * looks, instead of the load times the normal's world up component; so a truck can drive round a loop.
   */
  meshFullSupport?: boolean;
}
export const MTM2_RULES: Mtm2Rules = Object.freeze({
  id: "mtm2", waterDragDensity: 0.15, deepWater: true, weatherGrip: true, crashDamage: true,
  wheelImpact: "half", wheelSpinClimb: 0.05, wheelSpinNeedsGround: true,
});
export const MTM1_RULES: Mtm2Rules = Object.freeze({
  id: "mtm1", waterDragDensity: 1.0, deepWater: false, weatherGrip: false, crashDamage: false,
  wheelImpact: "smaller", wheelSpinClimb: 0.1, wheelSpinNeedsGround: false,
});
/** The rules by name; an unknown name is MTM2's. */
export function simRules(id: string | null | undefined): Mtm2Rules {
  return id === "mtm1" ? MTM1_RULES : MTM2_RULES;
}

/** Terrain grid (§2.1): 256 × 256 cells of 32 ft, heights in 2 ft steps. */
export const TERRAIN_CELLS = 256;
export const CELL_FT = 32;
export const WORLD_FT = TERRAIN_CELLS * CELL_FT; // 8192
export const HEIGHT_STEP_FT = 2;
/** Track format version 6 worlds (worldCells): 256 cells as retail, or 512, 16,384 ft a side. */
export const WORLD_CELLS_V6 = [256, 512] as const;
/** The side in feet of a world of `cells` cells: W = 32 N. */
export function worldFtOf(cells: number = TERRAIN_CELLS): number {
  return cells * CELL_FT;
}

/** Weather states (A§13) and their grip factors (§2.3). */
export const WEATHER = Object.freeze({
  CLEAR: 0, CLOUDY: 1, FOGGY: 2, DENSE_FOG: 3, RAIN: 4, SNOW: 5, DUSK: 6, NIGHT: 7, PITCH_BLACK: 8,
});
export function weatherGrip(weather: number): number {
  if (weather === WEATHER.RAIN) return 0.8;
  if (weather === WEATHER.SNOW) return 0.6;
  return 1;
}

/** Difficulty (A§6.5). */
export const DIFFICULTY = Object.freeze({ ROOKIE: 0, INTERMEDIATE: 1, PROFESSIONAL: 2 });

/** Race modes, the SIT's track type code (A§6). */
export const RACE_MODE = Object.freeze({ DRAG: 1, CIRCUIT: 2, RALLY: 3, SUMMIT: 4 });

/** Gear numbers (A§8.3): 1 Park, 2 Reverse, 3 Neutral, 4..6 first to third. */
export const GEAR = Object.freeze({ PARK: 1, REVERSE: 2, NEUTRAL: 3, FIRST: 4, SECOND: 5, THIRD: 6 });

/*
  Truck defaults (§3.1, A§8.4): every truck gets these; the TRK supplies only geometry.
*/
export const TRUCK = Object.freeze({
  bodyWeightLb: 6000,
  axleWeightLb: 2000,
  /** Roll (p, about body z), pitch (q, about x), yaw (r, about y) inertias, slug ft². */
  inertia: Object.freeze([5000, 5000, 7500] as const),
  /** Centre of gravity relative to the body origin, ft. */
  cgOffset: Object.freeze([0, -3, 0] as const),
  tireRadiusFt: 3,
  tireWidthFt: 4,
  /** Default hub anchors (x, y, z) when a TRK gives none: right x = +4, left x = -4. */
  frontAxleZ: 5.67,
  rearAxleZ: -4,
  hubY: -4,
  hubHalfTrackX: 4,
  maxWheelbaseFt: 11.6,
  articulationLimit: 0.5,
  bumpTravelFt: 2,
  torqueSplit: Object.freeze({ front: 0.2, rear: 0.8 }),
  /** Aero areas facing x, y, z (ft²) and their coefficients (§5.4). */
  aeroArea: Object.freeze([125, 150, 75] as const),
  aeroCd: Object.freeze([5, 1.5, 1.5] as const),
});

/** Engine (A§8.4): T(rpm) = scale · (a·rpm² + b·rpm + c), lb ft. */
export const ENGINE = Object.freeze({
  torqueScale: 1700,
  a: -2.367e-8,
  b: 9.467e-5,
  c: 0.905,
  idleRpm: 800,
  maxRpm: 8500,
  upshiftRpm: 7000,
  downshiftRpm: 3500,
});

/** Overall gear ratios by gear number (A§8.4); 0 for Park and Neutral. */
export const GEAR_RATIOS: readonly number[] = Object.freeze([0, 0, -60, 0, 40.467, 24.017, 16.45]);

/** Transfer gear by Garage setting / 100 (A§8.5): settings 600..2000. */
export const TRANSFER_TABLE: readonly number[] = Object.freeze([
  0, 0, 0, 0, 0, 0, 1.682, 1.609, 1.565, 1.5, 1.4, 1.36, 1.306, 1.269, 1.222, 1.185, 1.143, 1.107,
  1.069, 1.034, 1.0,
]);
export const DEFAULT_TRANSFER_SETTING = 1500;
/** Transfer ratio multiplier by difficulty (A§8.5). */
export const TRANSFER_DIFFICULTY: readonly number[] = Object.freeze([1.25, 1, 0.75]);

/** Static sag by suspension setting (§3.2): soft, medium, hard. */
export const SUSPENSION_SAG_FT: readonly number[] = Object.freeze([1, 0.75, 0.5]);
export const SPRING_SHARE = 0.5;
export const DAMPER_FACTOR = 3.5;

/** Base friction coefficient by ground type, index = TTY value / 100 (§2.3). */
export const SURFACE_MU: readonly number[] = Object.freeze([
  1.0, 1.0, 0.9, 0.4, 0.4, 0.7, 0.7, 0.6, 0.2, 0.3, 0.8, 0.8, 0.6, 0.4,
]);
/** Ground types whose drag density is water's (§2.3). */
export const WATER_TYPES: ReadonlySet<number> = new Set([3, 13]);
/** The type reported below the water level, and in Snow (§2.3). */
export const DEEP_WATER_TYPE = 13;
export const FROZEN_WATER_TYPE = 8;

/** Grip by tire cut (shallow, medium, deep) per ground type (A§8.6). */
export const CUT_FACTORS: readonly (readonly [number, number, number])[] = Object.freeze([
  [1.0, 1.0, 1.0], // 0 default
  [1.0, 0.9, 0.8], // 1 cement
  [0.9, 1.0, 0.9], // 2 dirt
  [0.8, 0.9, 1.0], // 3 water
  [0.8, 0.9, 1.0], // 4 mud
  [0.8, 0.9, 1.0], // 5 sand
  [0.9, 1.0, 0.9], // 6 grass
  [0.8, 0.9, 1.0], // 7 gravel
  [0.6, 0.8, 1.0], // 8 ice
  [0.6, 0.8, 1.0], // 9 snow
  [0.9, 1.0, 0.9], // 10 metal
  [0.9, 1.0, 0.9], // 11 wood
  [0.8, 0.9, 1.0], // 12 rocks
]);

/** Tire grip factor K (§5.1); 2.0 for CPU trucks on Professional on a Sonic track. */
export const TIRE_GRIP_K = 1.75;
export const TIRE_GRIP_K_SONIC_PRO = 2.0;
/** Hull contact friction factor (§6). */
export const HULL_FRICTION_K = 0.5;

/**
 * Lateral force coefficient against slip angle in radians (§5.3), as stored (0x647568): linear
 * between points, signed to oppose the slip. Note the stored ±π/2 points differ (−1.5707,
 * +1.5708).
 */
export const LATERAL_TABLE: readonly (readonly [number, number])[] = Object.freeze([
  [-3.1416, 0], [-3.0543, 0.5], [-2.9671, 0.8], [-2.9248, 0.9], [-2.7925, 1], [-2.7053, 1],
  [-1.5707, 0.95], [-0.4363, 1], [-0.3491, 1], [-0.2618, 0.9], [-0.1745, 0.8], [-0.0873, 0.5],
  [0, 0], [0.0873, -0.5], [0.1745, -0.8], [0.2618, -0.9], [0.3491, -1], [0.4363, -1],
  [1.5708, -0.95], [2.7053, -1], [2.7925, -1], [2.9248, -0.9], [2.9671, -0.8], [3.0543, -0.5],
  [3.1416, 0],
]);

/** Speeds where behaviour changes, ft/s (§8.7): 10, 20, 40, 70 mph. */
export const MPH_10 = 14.67;
export const MPH_20 = 29.34;
export const MPH_40 = 58.68;
export const MPH_70 = 102.69;

/** Controls (A§7). */
export const CONTROLS = Object.freeze({
  rampUpPerSec: 3.5,
  rampDownPerSec: 8,
  steerLock: 0.45,
  steerReturnFactor: 4,
  rearSteerFactor: -0.33,
  rearSteerDragFactor: 1.25,
});

/**
 * The step the original's per-step laws were tuned at (hypothesis: about 1/30 s, see
 * OpenMTM2's docs/PLAN.md "Step-length policy"). Fractions applied "per step" in the original
 * are converted with it.
 */
export const REFERENCE_DT = 1 / 30;
/** Longest physics substep (§4, A§8.1). */
export const MAX_SUBSTEP = 0.1;
