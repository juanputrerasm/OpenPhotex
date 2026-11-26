/*
  The height range of a 256-cell track format version 6 world: a version 1 .WTR lake or .WFL fall may take a height
  in 1..4096 (0..4096 for a fall) or in the track's own window 2 * base + 1 .. 2 * (base + 65536 / step), as the
  engine accepts it (Traxx origin/main TrackPODLakes.h LakeHeightWindow). Without the window the classic range stays.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { parseWfl, parseWtr, wflFallFitsV1, writeWfl, writeWtr, wtrV1HeightOk, type WflWriteFall, type WtrWriteLake } from "../src/index.ts";

const lake = (height: number): WtrWriteLake => ({ flags: 0, height, seeds: [{ x: 3, z: 4 }], box: { minX: 3, minZ: 4, maxX: 3, maxZ: 4 }, tileCount: 1 });
const map256 = () => { const m = new Uint8Array(65536); m[3 + 4 * 256] = 1; return m; };
const fall = (height: number): WflWriteFall => ({
  source: 0, flags: 6, speed: 96, height, points: [{ x: 1600, z: 1600 }, { x: 2080, z: 1600 }], opacity: 100, mist: 100, volume: 100,
  soundName: "", textureName: "",
});

test("wtrV1HeightOk: 1..4096 always, the track window only when given", () => {
  assert.equal(wtrV1HeightOk(1), true);
  assert.equal(wtrV1HeightOk(4096), true);
  assert.equal(wtrV1HeightOk(0), false);
  assert.equal(wtrV1HeightOk(4097), false);
  // A tall 256 track: step 8, base 0, window 1 .. 2 * 8192 = 16384.
  assert.equal(wtrV1HeightOk(10000, { step: 8, base: 0 }), true);
  assert.equal(wtrV1HeightOk(16384, { step: 8, base: 0 }), true);
  assert.equal(wtrV1HeightOk(16385, { step: 8, base: 0 }), false);
  // base 3000, step 16: 6001 .. 2 * (3000 + 4096) = 14192; 1..4096 still holds.
  assert.equal(wtrV1HeightOk(5000, { step: 16, base: 3000 }), false);
  assert.equal(wtrV1HeightOk(6001, { step: 16, base: 3000 }), true);
  assert.equal(wtrV1HeightOk(14192, { step: 16, base: 3000 }), true);
  assert.equal(wtrV1HeightOk(100, { step: 16, base: 3000 }), true);
  assert.equal(wtrV1HeightOk(1.5, { step: 8, base: 0 }), false);
});

test("writeWtr: a version 1 lake past 4096 needs the height window, and is written as an unsigned height", () => {
  assert.throws(() => writeWtr([lake(10000)], map256()), /1\.\.4096/);
  const bytes = writeWtr([lake(10000)], map256(), { heightWindow: { step: 8, base: 0 }, edgeRule: true });
  assert.equal(bytes[4], 1, "version 1");
  const w = parseWtr(bytes, { cells: 256 });
  assert.equal(w.lakes[0]!.height, 10000);
  assert.throws(() => writeWtr([lake(16385)], map256(), { heightWindow: { step: 8, base: 0 } }), /height range/);
  // In 1..4096 the window changes nothing: the same bytes.
  assert.deepEqual(writeWtr([lake(300)], map256(), { heightWindow: { step: 8, base: 0 } }), writeWtr([lake(300)], map256()));
});

test("writeWfl: a version 1 fall past 4096 needs the height window", () => {
  assert.equal(wflFallFitsV1(fall(9000)), false);
  assert.equal(wflFallFitsV1(fall(9000), { step: 8, base: 0 }), true);
  assert.equal(wflFallFitsV1(fall(0), { step: 8, base: 0 }), true);
  assert.throws(() => writeWfl([fall(9000)]), /0\.\.4096/);
  const bytes = writeWfl([fall(9000)], { cells: 256, heightWindow: { step: 8, base: 0 } });
  assert.equal(bytes[4], 1, "version 1");
  assert.equal(parseWfl(bytes, { cells: 256 }).falls[0]!.height, 9000);
  assert.throws(() => writeWfl([fall(20000)], { heightWindow: { step: 8, base: 0 } }), /height range/);
});
