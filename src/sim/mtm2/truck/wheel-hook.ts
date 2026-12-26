/*
  A host's say in a wheel's drive. NOT the game's: an opt-in host choice (StepContext `wheelHook`, OpenMTM2's
  extensions). Without one `stepTruck` is the game's, to the bit; with one, the values as given are the game's own, so
  a hook that changes nothing changes nothing. No handling rule lives here: the host brings its own.
*/

/** One wheel before its engine and brake forces are worked out. The hook may change the last three. */
export interface WheelDrive {
  /** 0 to 3: front left, front right, rear left, rear right. */
  wheel: number;
  onGround: boolean;
  dt: number;
  /** The truck's total and forward speed, ft/s. */
  speed: number;
  forwardSpeed: number;
  /** The contact's speed along the wheel's heading, ft/s; 0 in the air. */
  roadSpeed: number;
  gearRatio: number;
  throttle: number;
  rpm: number;
  /** The wheel's spin after the last step, rad/s. */
  previousSpin: number;
  /** The brake on this wheel, 0 to 1. */
  brake: number;
  /** The rpm the engine's torque is read at, and a factor on that torque. Neither has a use in the air. */
  torqueRpm: number;
  torqueScale: number;
}

/** The same wheel once its forces are known, on the ground only. The hook may change the last three. */
export interface WheelForce {
  /** The engine's and the brake's force before the tire's limit, and that limit, lb. */
  drive: number;
  drag: number;
  limit: number;
  /** The force along the wheel's heading, lb; not held to `limit` again. */
  force: number;
  /** The wheel's spin, rad/s. */
  spin: number;
  /** A factor on the grip left for cornering. */
  gripScale: number;
}

export interface WheelHook {
  /** Every wheel, in the air too (its brake slows the engine there). */
  beforeDrive(wheel: WheelDrive): void;
  /** A wheel on the ground, always after `beforeDrive` of the same wheel. */
  afterDrive(wheel: WheelDrive, force: WheelForce): void;
}
