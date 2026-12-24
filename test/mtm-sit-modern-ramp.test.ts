import test from "node:test";
import assert from "node:assert/strict";
import { mtm2SitFromParsed, parseMtmSit, parseSitModernRamp, writeMtm2Sit } from "../src/index.ts";
import type { Mtm2SitRamp, Mtm2SitTruck } from "../src/index.ts";

const truck = (x: number): Mtm2SitTruck => ({ position: [x, 10, 200], orient: [0, 0, 0] });
const ramp = (x: number, modernRamp?: [number, number, number]): Mtm2SitRamp => ({ position: [x, 20, 30], orient: [0, 0, 0], extents: [64, 32, 16], ...(modernRamp ? { modernRamp } : {}) });
const sit = (ramps: Mtm2SitRamp[]) => writeMtm2Sit({
  lvlName: "TEST.LVL", trackName: "Test", localeName: "Here", pictureBmp: "", iconBmp: "", descriptionTxt: "TEST.TXT", trackLength: 100,
  yourTruck: truck(1), vehicles: [truck(2)], ramps, boxes: [{ position: [12, 22, 32], orient: [0, 0, 0], modelName: "TREE.BIN", type: 7 }],
  course: [{ start: [0, 0, 0], end: [100, 0, 0], speedLimit: 40, trackWidth: 60 }], extendedCourses: [null, null],
});

test("a modern ramp's M block follows p,q,r at once; a plain ramp's record has none", () => {
  const bytes = sit([ramp(1), ramp(2, [120, 0, 300]), ramp(3)]);
  const text = new TextDecoder().decode(bytes);
  assert.equal(text.split("Mramp front,centre,rear\r\n120,0,300\r\n*****").length, 2);
  assert.match(text, /p,q,r\r\n0,0,0\r\nMramp front,centre,rear\r\n/);
  const back = parseMtmSit(bytes, "T");
  assert.deepEqual(back.boxes.map((b) => b.modernRamp), [undefined, [120, 0, 300], undefined, undefined]);
  assert.deepEqual(parseMtmSit(writeMtm2Sit(mtm2SitFromParsed(back)), "T").boxes.map((b) => b.modernRamp), back.boxes.map((b) => b.modernRamp));
});

test("the values are read tolerantly: missing is 100, the rest held to 0..300", () => {
  assert.deepEqual(parseSitModernRamp("150"), [150, 100, 100]);
  assert.deepEqual(parseSitModernRamp("999,-5,50"), [300, 0, 50]);
  assert.deepEqual(parseSitModernRamp(" 7x, ,\t+8"), [7, 100, 8]);
  assert.deepEqual(parseSitModernRamp(""), [100, 100, 100]);
});
