/*
  A host's own driveline. NOT the game's: an opt-in host choice (StepContext `driveline`, OpenMTM2's extensions). Where
  one is given it takes the place of the game's gearbox, engine, brakes and tire forces for that truck; the springs, the
  ground, the hull, the drag and the integration stay the game's. Without one `stepTruck` is the game's, to the bit. No
  handling rule lives here: the host brings its own. `stepEvoTruck` (sim/evo/step.ts) takes one in the same way.

  A driveline that works from forces and momentum needs the step to agree with itself, so with one:
  - a tire's grip comes from the same load that holds the truck up, the damper's share included;
  - the speeds a wheel is given are those it would have at the end of the step without tire forces;
  - the forces along a sloping ground are turned into the body by the transpose of the way the speeds were turned out;
  - turning is damped by the truck's real speed, without the game's least of 150 ft/s.
  Under 4x4 Evolution's model, besides, a tire has its own CF alone: what the game takes off it for the wheel, the brakes
  and the handbrake stands in for forces a driveline works out, and the handbrake does not press the rear pedal.
*/

/** One wheel, 0 to 3: front right, front left, rear right, rear left. The last three are the driveline's to set. */
export interface DrivelineWheel {
  onGround: boolean;
  /** The most force the tire can hold, lb; 0 in the air. */
  grip: number;
  /** The contact's speed along the wheel's heading and across it, ft/s; 0 in the air. */
  roadSpeed: number;
  sideSpeed: number;
  /** The wheel's heading against the truck's. */
  steerCos: number;
  steerSin: number;
  /** The hub in the truck's own axes, ft: to its side and forward. */
  hubX: number;
  hubZ: number;
  /** rad/s: after the last step as given, after this one as set. */
  spin: number;
  /** The forces on the truck along the wheel's heading and across it, lb. 0 as given. */
  force: number;
  sideForce: number;
}

/** The truck for one step. The last five are the driveline's to set. */
export interface TruckDriveline {
  dt: number;
  /** Total and forward speed, ft/s. */
  speed: number;
  forwardSpeed: number;
  throttle: number;
  brakeFront: number;
  brakeRear: number;
  autoShift: boolean;
  /** The driver's shift, +1, -1 or 0, and whether one counts with the automatic gearbox too. */
  shiftRequest: number;
  autoOverride: boolean;
  massSlug: number;
  weightLb: number;
  /** Slug ft2, about the upright axis. */
  yawInertia: number;
  tireRadiusFt: number;
  wheels: DrivelineWheel[];
  /** The gear in the game's numbers (`GEAR`); forward gears past the third count on. */
  gear: number;
  rpm: number;
  /** 4x4 Evolution's transfer case: 0 two-wheel drive, 1 4WD High, 2 4WD Low. 0 under MTM's model, which has none. */
  transfer: number;
  /** The driveline's own moment on the body about its side axis, lb ft; negative lifts the nose. 0 as given. */
  pitchMoment: number;
  /** Whether the truck is being driven, so that it is not put to rest while it hardly moves. False as given. */
  driving: boolean;
}

export interface DrivelineHook {
  drive(truck: TruckDriveline): void;
}
