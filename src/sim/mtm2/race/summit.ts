/*
  Summit Rumble scoring (MONSTER_EXE_ANALYSIS.md 6.3, 0x41b330).

  The first checkpoint's gate is the scoring zone, the second's the summit. Each tick every
  truck is in state 2 (inside the zone box), 1 (inside the summit box only) or 0, by an
  axis-aligned test on its position. Leaving the summit for state 0 costs 50 points, with a
  2 s cooldown; every whole second in the zone earns 10 and every second in state 0 costs 1.

  Community Patch 4 2.0.52.4 (CP4_ENGINE_UPDATES.md 9.3) counts the same rules in physics ticks instead
  of frame time (`ticks`): 25 ticks a scoring second, the knock-off debounced 50 ticks, the round over
  at minutes x 60 x 25 ticks. Each summitTick is then one tick, whatever its dt.
*/
import type { SimBox } from "../collide/box.ts";

/** Points per rule, and the knock-off cooldown in seconds. */
export const SUMMIT_ZONE_POINTS = 10, SUMMIT_KNOCK_OFF = 50, SUMMIT_OFF_POINTS = 1, SUMMIT_COOLDOWN_S = 2;
/** Community Patch 4 2.0.52.4's tick clock: ticks a scoring second, and the knock-off's debounce in ticks. */
export const SUMMIT_TICKS_PER_SECOND = 25, SUMMIT_COOLDOWN_TICKS = 50;

export interface SummitTruck {
  score: number;
  /** 0 outside, 1 on the summit, 2 in the zone; and last tick's. */
  state: number;
  previous: number;
  /** Seconds until a knock-off can cost points again. */
  cooldown: number;
  /** Time since the last whole second. */
  second: number;
}

export interface Summit {
  zone: SimBox;
  summit: SimBox;
  trucks: SummitTruck[];
  /** Counting in physics ticks (CP4 2.0.52.4): `cooldown` and `second` are then whole ticks. */
  ticks: boolean;
  /** Ticks scored so far (the tick clock's round length is compared with it). */
  elapsedTicks: number;
  /** Calls a physics tick when a tick is stepped in substeps (CP4 online: 4 of 10 ms); 1 otherwise. */
  callsPerTick: number;
  calls: number;
}

export function createSummit(count: number, zone: SimBox, summit: SimBox, { ticks = false, callsPerTick = 1 }: { ticks?: boolean; callsPerTick?: number } = {}): Summit {
  return {
    zone, summit, ticks, elapsedTicks: 0, callsPerTick: Math.max(1, Math.round(callsPerTick)), calls: 0,
    trucks: Array.from({ length: count }, () => ({ score: 0, state: 0, previous: 0, cooldown: 0, second: 0 })),
  };
}

/** Whether a position is inside a box, ignoring the box's angles. */
function inside(box: SimBox, pos: ArrayLike<number>): boolean {
  return Math.abs(pos[0] - box.pos[0]) < box.half[0]
    && Math.abs(pos[2] - box.pos[2]) < box.half[2]
    && Math.abs(pos[1] - box.pos[1]) < box.half[1];
}

/** One tick for every truck, given each truck's position in the same order. */
export function summitTick(summit: Summit, positions: readonly ArrayLike<number>[], dt: number): void {
  if (summit.ticks) {
    if (++summit.calls >= summit.callsPerTick) { summit.calls = 0; summitTickCounted(summit, positions); }
    return;
  }
  summit.trucks.forEach((t, i) => {
    t.previous = t.state;
    t.cooldown = Math.max(0, t.cooldown - dt);
    t.state = inside(summit.zone, positions[i]) ? 2 : inside(summit.summit, positions[i]) ? 1 : 0;
    if (t.state === 0 && t.previous !== 0 && t.cooldown === 0) {
      t.score -= SUMMIT_KNOCK_OFF;
      t.cooldown = SUMMIT_COOLDOWN_S;
    }
    t.second += dt;
    if (t.second > 1) {
      t.second -= 1;
      if (t.state === 2) t.score += SUMMIT_ZONE_POINTS;
      if (t.state === 0) t.score -= SUMMIT_OFF_POINTS;
    }
  });
}

/** One physics tick of the tick clock (CP4 2.0.52.4). */
function summitTickCounted(summit: Summit, positions: readonly ArrayLike<number>[]): void {
  summit.elapsedTicks++;
  summit.trucks.forEach((t, i) => {
    t.previous = t.state;
    if (t.cooldown > 0) t.cooldown--;
    t.state = inside(summit.zone, positions[i]) ? 2 : inside(summit.summit, positions[i]) ? 1 : 0;
    if (t.state === 0 && t.previous !== 0 && t.cooldown === 0) {
      t.score -= SUMMIT_KNOCK_OFF;
      t.cooldown = SUMMIT_COOLDOWN_TICKS;
    }
    if (++t.second >= SUMMIT_TICKS_PER_SECOND) {
      t.second = 0;
      if (t.state === 2) t.score += SUMMIT_ZONE_POINTS;
      if (t.state === 0) t.score -= SUMMIT_OFF_POINTS;
    }
  });
}
