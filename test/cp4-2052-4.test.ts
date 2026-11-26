/*
  Community Patch 4 2.0.52.4 (OpenMTM2 docs/CP4_ENGINE_UPDATES.md): the .WTR's per-lake skips (F4), the falls'
  height window on a 256-cell .SI3, the tide stepped per physics tick, Summit Rumble on the tick clock and
  Original Physics' classic rules.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { parseWtr, writeWtr, fallHeightRange, fallHeightFits, mtm2Sim as S, cp4Sim as C, type WtrWriteLake } from "../src/index.ts";

const lake = (height: number, x: number): WtrWriteLake => ({ flags: 0, height, seeds: [{ x, z: 4 }], box: { minX: x, minZ: 4, maxX: x, maxZ: 4 }, tileCount: 1 });

test(".WTR: a bad lake record is left out, its tiles dry, the others kept", () => {
  const map = new Uint8Array(65536);
  map[3 + 4 * 256] = 1; map[5 + 4 * 256] = 2; map[7 + 4 * 256] = 3;
  const bytes = writeWtr([lake(100, 3), lake(120, 5), lake(140, 7)], map);
  // The BODY chunk's records start 8 bytes in; find the chunk through the directory.
  const v = new DataView(bytes.buffer);
  const body = v.getUint32(32 + 8, true);
  const rec = (i: number) => body + 8 + i * 64;
  bytes[rec(1) + 1] = 9; // lake 2: nine seeds
  v.setUint32(rec(2) + 44, 5, true); // lake 3: says 5 tiles, the map gives it 1
  const w = parseWtr(bytes);
  assert.deepEqual(w.lakes.map((k) => k.id), [1]);
  assert.deepEqual(w.skipped.map((s) => [s.id, s.reason]), [[2, "seeds"], [3, "tileCount"]]);
  assert.equal(w.tileMap![5 + 4 * 256], 0);
  assert.equal(w.tileMap![7 + 4 * 256], 0);
  assert.equal(w.tileMap![3 + 4 * 256], 1);
  // A repeated id is left out too.
  bytes[rec(1)] = 1; bytes[rec(1) + 1] = 1;
  assert.ok(parseWtr(bytes).skipped.some((s) => s.reason === "id"));
});

test("falls: a 256-cell .SI3's version 1 falls take 1..4096 or the track's window", () => {
  const sit = fallHeightRange(1);
  assert.equal(fallHeightFits(5000, sit), false);
  const si3 = fallHeightRange(1, { si3: true, step: 8, base: 0 });
  assert.equal(fallHeightFits(100, si3), true);
  assert.equal(fallHeightFits(10000, si3), true);
  assert.equal(fallHeightFits(16385, si3), false);
  const v2 = fallHeightRange(2, { step: 16, base: 3000 });
  assert.equal(fallHeightFits(100, v2), false, "a 512-cell .SI3: the track's window only");
  assert.equal(fallHeightFits(6001, v2), true);
});

test("the tide steps once a physics tick with the remainder carried, and restarts", () => {
  const tide = S.createTide(100, 0xa3d / 65536);
  const levels = [];
  for (let i = 0; i < 200; i++) { S.tideTick(tide); levels.push(S.tideLevelFt(tide)!); }
  // 200 ticks of ~40 ms is ~8 s: one turn; the carried fraction keeps the phase from drifting by the ticks' truncation.
  const exact = (200 * 0xa3d) / 65536 * 0x10000 / 8;
  assert.ok(Math.abs(((tide.phase - exact) % 0x10000 + 0x10000) % 0x10000) < 1 || Math.abs(tide.phase - (exact & 0xffff)) <= 1);
  assert.ok(Math.max(...levels) <= 50.25 && Math.min(...levels) >= 49.75);
  S.resetTide(tide);
  assert.equal(tide.phase, 0);
  assert.equal(S.tideLevelFt(tide), 50);
  assert.equal(S.tideLevelFt(S.createTide(100, 0.04, true)), 50, "frozen in Snow");
  assert.equal(S.tideLevelFt(S.createTide(0, 0.04)), null);
});

test("Summit Rumble on the tick clock: 25 ticks a second, 50 ticks debounce, minutes x 60 x 25", () => {
  const zone = S.createBox([0, 0, 0], [10, 10, 10]);
  const summit = S.createSummit(1, zone, S.createBox([100, 0, 0], [10, 10, 10]), { ticks: true });
  const inZone = [[0, 0, 0]], out = [[500, 0, 0]], up = [[100, 0, 0]];
  for (let i = 0; i < 25; i++) S.summitTick(summit, inZone, 0.04);
  assert.equal(summit.trucks[0]!.score, 10, "a whole scoring second is 25 ticks");
  S.summitTick(summit, out, 0.04);
  assert.equal(summit.trucks[0]!.score, -40, "knocked off");
  S.summitTick(summit, up, 0.04);
  for (let i = 0; i < 49; i++) S.summitTick(summit, i % 2 ? up : out, 0.04);
  const before = summit.trucks[0]!.score;
  assert.ok(before > -100, "no second knock-off inside 50 ticks");
});

test("Original Physics: classic CP4 rules drop the triangles, the impulse cap and the bottoming share", () => {
  assert.equal(C.CP4_CLASSIC_RULES.collisionMode, 0);
  assert.equal(C.CP4_CLASSIC_RULES.impulseCap, false);
  assert.equal(C.CP4_CLASSIC_RULES.bottomPropShare, undefined);
  assert.equal(C.CP4_RULES.impulseCap, true);
});

test("split checkpoints: any copy credits the slot, per-lane copies test the truck's lane only", () => {
  const box = (x: number) => ({ position: [x, 5, 100] as [number, number, number], size: [20, 10, 2] as [number, number, number], angles: [0, 0, 0] as [number, number, number] });
  const cp = (x: number) => ({ index: 0, gate: box(x), detector: box(x) });
  const slots = S.raceSlotCheckpoints(([cp(0), cp(100), cp(0), cp(100), cp(50)] as unknown as Parameters<typeof S.raceSlotCheckpoints>[0]), [
    { slot: 0, split: 1, lane: 0 }, { slot: 0, split: 1, lane: 0 }, { slot: 1, split: 2, lane: 1 }, { slot: 1, split: 2, lane: 2 }, { slot: 2, split: 0, lane: 0 },
  ]);
  assert.equal(slots.length, 3);
  assert.equal(slots[0]!.copies!.length, 2);
  assert.equal(slots[1]!.split, 2);
  assert.deepEqual(slots[1]!.copies!.map((c) => c.lane), [1, 2]);
  assert.equal(slots[2]!.copies, undefined, "a slot without a split is one box");
});

import { parseMtmReplay, writeMtmReplay, replayPenaltiesAt, parseMtm2SavedGame, writeMtm2SavedGame, parseGhost, writeGhost, parseSeries, writeSeries, GHOST_COLUMNS } from "../src/index.ts";

test("replay: the penalties block after the records, read back and set by time", () => {
  const replay = { level: "A.SI2", weather: 0, detailLevel: 2, vehicles: [{ truck: "A.TRK", driver: "P" }], objects: [], records: [{ type: 0 as const, time: 100, ipos: [0, 0, 0] as [number, number, number], bvel: [0, 0, 0] as [number, number, number], angles: [0, 0, 0] as [number, number, number], rates: [0, 0, 0] as [number, number, number], number: 0 }], penalties: [{ time: 65536, slot: 1, totalMs: 5000 }, { time: 131072, slot: 1, totalMs: 10000 }] };
  const text = writeMtmReplay(replay);
  assert.match(text, /\r\npenalties\r\n2\r\n65536,1,5000\r\n/);
  const back = parseMtmReplay(text)!;
  assert.equal(back.records.length, 1);
  assert.deepEqual(back.penalties, replay.penalties);
  assert.equal(replayPenaltiesAt(back.penalties, 100000).get(1), 5000);
  assert.equal(replayPenaltiesAt(back.penalties, 200000).get(1), 10000);
});

test("saved game: the @si3 line after the weather and the CPX race state after the situation", () => {
  const game = { playerTruck: "A.TRK", raceIndex: 0, laps: 1, trucks: [{ file: "A.TRK", tireCut: 1, suspension: 1, transfer: 1000 }], weather: 3, sit: "LEVEL.LVL\nrest\n", si3: "CRAZY4X.SI3", cpxState: [{ penaltyMs: 5000, course: 1 }] };
  const text = new TextDecoder().decode(writeMtm2SavedGame(game));
  assert.match(text, /\r\n3\r\n@si3 CRAZY4X\.SI3\r\nLEVEL\.LVL/);
  assert.match(text, /rest\r\n\*\*\* CPX Race State \*\*\*\r\n1\r\n5000,1\r\n$/);
  const back = parseMtm2SavedGame(text);
  assert.equal(back.si3, "CRAZY4X.SI3");
  assert.deepEqual(back.cpxState, [{ penaltyMs: 5000, course: 1 }]);
  assert.equal(back.sit, "LEVEL.LVL\nrest\n");
});

test("ghost: MTM2GHOST 1 round trip and its checks", () => {
  const samples = new Float64Array(3 * GHOST_COLUMNS).map((_, i) => (i % GHOST_COLUMNS === 0 ? Math.floor(i / GHOST_COLUMNS) * 0.04 : 1.5));
  const g = { track: "TPARK.SIT", trackName: "Tpark", truck: "RAM.TRK", truckName: "Ram", driver: "P", lapTime: 61.25, splits: [20.5, 40.25], samples };
  const text = writeGhost(g);
  assert.ok(text.startsWith("MTM2GHOST 1\n"));
  const back = parseGhost(text);
  assert.equal(back.lapTime, 61.25);
  assert.deepEqual(back.splits, [20.5, 40.25]);
  assert.equal(back.samples.length, 3 * GHOST_COLUMNS);
  assert.throws(() => parseGhost(text.slice(0, -1)), /not terminated/);
  assert.throws(() => parseGhost(text.replace("laptime 61.25", "laptime 0")), /above 0/);
  const back2 = text.replace(/\n0\.08 /, "\n0.01 ");
  assert.throws(() => parseGhost(back2), /goes back/);
});

test("series: MTM2 Series 1.0 presets and seasons", () => {
  const trn = "MTM2 Series 1.0\r\nNAME=Cup\r\nFORMAT=1\r\nSCORING=1\r\nFIELD=15\r\nROUNDS=2\r\nR=DRAG1.SIT,DRAG.POD,1,-2\r\nR=DRAG2.SI2,DRAG.POD,3,4\r\nFUTURE=1\r\n";
  const s = parseSeries(trn);
  assert.deepEqual([s.name, s.format, s.scoring, s.field, s.aiSpeed], ["Cup", 1, 1, 15, null]);
  assert.deepEqual(s.rounds[0], { track: "DRAG1.SIT", pod: "DRAG.POD", laps: 1, weather: 0 }, "weather -2 reads as 0");
  assert.throws(() => parseSeries("NAME=x\r\n"), /first line/);
  const season = { ...s, progress: { currentRound: 1, playerTruck: "RAM.TRK", banked: 0, entrants: [{ truck: "RAM.TRK", pod: "T.POD", player: true, points: 25, name: "Me", ai: null }, { truck: "BIG.TRK", pod: "T.POD", player: false, points: 20, name: "Big, Foot", ai: "0a0b" }], results: [[{ points: 25, place: 1, contested: true }, { points: 20, place: 2, contested: true }]] } };
  const back = parseSeries(writeSeries(season));
  assert.equal(back.progress!.entrants[1]!.name, "Big, Foot");
  assert.equal(back.progress!.results[0]![1]!.place, 2);
});
