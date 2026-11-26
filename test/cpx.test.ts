/*
  The MTM2 race-rules sidecar WORLD\<stem>.CPX ("MCPX" v1.0, Traxx 1.8.2 TrackPODRaceRules.cpp
  CpxBuildEx / CpxParse). The synthetic files are laid out by hand here, independently of
  writeCpx; the five drag templates' .CPX files (test/fixtures/cpx, written by Traxx 1.8.2) must
  read and write back byte for byte.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { isCpx, readCpx, writeCpx, type Cpx, type CpxWriteInput } from "../src/index.ts";

const FIXTURES = join(import.meta.dirname, "fixtures", "cpx");

/** A .CPX laid out byte by byte from the Traxx 1.8.2 layout: chunks given as (id, version, body). */
function handCpx(chunks: Array<[string, number, Uint8Array]>, opts: { major?: number; headerSize?: number } = {}): Uint8Array {
  const headerSize = opts.headerSize ?? 32;
  const dirEnd = headerSize + 16 * chunks.length;
  const total = dirEnd + chunks.reduce((s, c) => s + c[2].length, 0);
  const b = new Uint8Array(total);
  const w16 = (o: number, v: number) => { b[o] = v & 255; b[o + 1] = (v >> 8) & 255; };
  const w32 = (o: number, v: number) => { w16(o, v & 0xffff); w16(o + 2, (v >>> 16) & 0xffff); };
  b.set([77, 67, 80, 88]);
  w16(4, opts.major ?? 1); w16(6, 0); w32(8, headerSize); w32(12, chunks.length);
  let at = dirEnd;
  chunks.forEach(([id, version, body], i) => {
    const e = headerSize + 16 * i;
    for (let k = 0; k < 4; k++) b[e + k] = id.charCodeAt(k);
    w32(e + 4, version); w32(e + 8, at); w32(e + 12, body.length);
    b.set(body, at);
    at += body.length;
  });
  return b;
}

function body(size: number, fill: (w: { u8: (o: number, v: number) => void; u16: (o: number, v: number) => void; u32: (o: number, v: number) => void }) => void): Uint8Array {
  const b = new Uint8Array(size);
  const v = new DataView(b.buffer);
  fill({ u8: (o, x) => { b[o] = x; }, u16: (o, x) => v.setUint16(o, x, true), u32: (o, x) => v.setUint32(o, x >>> 0, true) });
  return b;
}

const rule = (mode: number, laps: number, penalty = 5000, rearm = 1000) => body(32, (w) => { w.u16(0, mode); w.u16(2, laps); w.u32(8, penalty); w.u32(12, rearm); });
const cpbx = (recs: number[][], stride = 24) => body(8 + recs.length * stride, (w) => {
  w.u32(0, recs.length); w.u16(4, stride);
  recs.forEach(([slot, role, split, lane, gl, psi, x, y, z], i) => {
    const o = 8 + i * stride;
    w.u16(o, slot!); w.u8(o + 2, role!); w.u8(o + 3, split!); w.u8(o + 4, lane!); w.u8(o + 5, gl!); w.u16(o + 6, psi!);
    w.u32(o + 8, x!); w.u32(o + 12, y!); w.u32(o + 16, z!);
  });
});
const DRAG4 = [[0, 1, 0, 0, 1, 16384, 2560, 0, -5248], [1, 2, 0, 0, 1, 0, 0, 0, 0], [2, 3, 0, 0, 1, 0, 0, 0, 0], [3, 4, 0, 0, 1, 0, 0, 0, 0]];

test("readCpx reads a hand-made drag: RULE, CPBX, signed positions", () => {
  const f = readCpx(handCpx([["RULE", 1, rule(1, 1)], ["CPBX", 1, cpbx(DRAG4)]]));
  assert.deepEqual(f.errors, []);
  assert.deepEqual(f.rule, { mode: 1, laps: 1, timeoutMs: 0, penaltyMs: 5000, rearmMs: 1000 });
  assert.equal(f.boxes!.length, 4);
  assert.deepEqual(f.boxes![0], { slot: 0, role: 1, split: 0, lane: 0, groundLine: 1, psi: 16384, x: 2560, y: 0, z: -5248 });
  assert.equal(f.walls, null);
  assert.equal(f.courses, null);
  assert.ok(isCpx(handCpx([])));
});

test("writeCpx lays out a 2-chunk drag as Traxx does (200 bytes, the hand-made bytes)", () => {
  const hand = handCpx([["RULE", 1, rule(1, 1)], ["CPBX", 1, cpbx(DRAG4)]]);
  const f = readCpx(hand);
  const out = writeCpx({ rule: f.rule!, boxes: f.boxes! });
  assert.equal(out.length, 200);
  assert.deepEqual(out, hand);
});

test("writeCpx: WALL and WPNT after CPBX, COUR last, flags and gaps as given", () => {
  const input: CpxWriteInput = {
    rule: { mode: 1, laps: 1, timeoutMs: 0, penaltyMs: 5000, rearmMs: 1000 },
    boxes: DRAG4.map(([slot, role, split, lane, groundLine, psi, x, y, z]) => ({ slot: slot!, role: role!, split: split!, lane: lane!, groundLine: groundLine!, psi: psi!, x: x!, y: y!, z: z! })),
    walls: [{ name: "pit wall", first: 0, count: 4, side: 1, flags: 1, thickness: 256, height: 2048 }],
    points: [
      { x: 0, z: 0, baseY: 100, bend: 0, above: 5, gap: 0 }, { x: 2560, z: 0, baseY: 200, bend: 300, above: 6, gap: 1 },
      { x: 2560, z: 2560, baseY: 300, bend: -400, above: 7, gap: 0 }, { x: 0, z: 2560, baseY: 400, bend: 0, above: 8, gap: 0 },
    ],
    courses: [{ course: 2, flags: 1, thenCourse: 0 }],
  };
  const out = writeCpx(input);
  const wall = body(8 + 48, (w) => {
    w.u32(0, 1); w.u16(4, 48);
    "pit wall".split("").forEach((c, i) => w.u8(8 + i, c.charCodeAt(0)));
    w.u32(8 + 32, 0); w.u16(8 + 36, 4); w.u8(8 + 38, 1); w.u8(8 + 39, 1); w.u32(8 + 40, 256); w.u32(8 + 44, 2048);
  });
  const wpnt = body(8 + 4 * 24, (w) => {
    w.u32(0, 4); w.u16(4, 24);
    input.points!.forEach((p, i) => {
      const o = 8 + i * 24;
      w.u32(o, p.x); w.u32(o + 4, p.z); w.u32(o + 8, p.baseY); w.u32(o + 12, p.bend); w.u32(o + 16, p.above); w.u8(o + 20, p.gap);
    });
  });
  const cour = body(16, (w) => { w.u32(0, 1); w.u16(4, 8); w.u8(8, 2); w.u8(9, 1); w.u8(10, 0); });
  const hand = handCpx([["RULE", 1, rule(1, 1)], ["CPBX", 1, cpbx(DRAG4)], ["WALL", 1, wall], ["WPNT", 1, wpnt], ["COUR", 1, cour]]);
  assert.deepEqual(out, hand);

  const f = readCpx(out);
  assert.deepEqual(f.errors, []);
  assert.deepEqual(f.walls, [{ ...input.walls![0]!, closed: true, noline: false }]);
  assert.deepEqual(f.points, input.points);
  assert.deepEqual(f.courses, [{ course: 2, flags: 1, thenCourse: 0, firstPassOnly: true }]);
  // No walls: no WALL / WPNT even with points given.
  assert.equal(readCpx(writeCpx({ ...input, walls: [], courses: [] })).directory.length, 2);
  assert.throws(() => writeCpx({ ...input, walls: [{ ...input.walls![0]!, name: "x".repeat(32) }] }), RangeError);
  assert.throws(() => writeCpx({ ...input, boxes: [{ ...input.boxes[0]!, role: 256 }] }), RangeError);
});

test("readCpx is tolerant: unknown chunks skipped, the first of a duplicate wins, longer records read", () => {
  const dup = rule(1, 0);
  const f = readCpx(handCpx([["RULE", 1, rule(1, 1)], ["ZZZZ", 7, new Uint8Array(4)], ["CPBX", 1, cpbx(DRAG4, 28)], ["RULE", 1, dup]]));
  assert.deepEqual(f.errors, []);
  assert.equal(f.rule!.laps, 1);
  assert.equal(f.boxStride, 28);
  assert.equal(f.boxes![3]!.role, 4);
  assert.deepEqual(f.directory.map((e) => e.id), ["RULE", "ZZZZ", "CPBX", "RULE"]);
  // The directory is read at the header size.
  const wide = readCpx(handCpx([["RULE", 1, rule(2, 0)], ["CPBX", 1, cpbx([])]], { headerSize: 48 }));
  assert.deepEqual(wide.errors, []);
  assert.equal(wide.rule!.mode, 2);
});

test("readCpx reports defects with stable codes and keeps reading the other chunks", () => {
  const codes = (f: Cpx) => f.errors.map((e) => e.code);
  assert.deepEqual(codes(readCpx(new Uint8Array(20))), ["NOT_CPX"]);
  const good = handCpx([["RULE", 1, rule(1, 1)], ["CPBX", 1, cpbx(DRAG4)]]);
  const bad = (edit: (b: Uint8Array) => void) => { const b = good.slice(); edit(b); return readCpx(b); };
  assert.deepEqual(codes(bad((b) => { b[0] = 88; })), ["NOT_CPX"]);
  const newer = bad((b) => { b[4] = 2; });
  assert.deepEqual(codes(newer), ["NEWER_MAJOR"]);
  assert.equal(newer.errors[0]!.value, 2);
  assert.deepEqual(codes(readCpx(good.subarray(0, 40))), ["DIRECTORY_CUT"]);
  assert.deepEqual(codes(bad((b) => { b[48] = 90; })), ["NO_CPBX"]);
  assert.deepEqual(codes(bad((b) => { b[32] = 90; })), ["NO_RULE"]);
  const rv = bad((b) => { b[36] = 2; });
  assert.deepEqual(codes(rv), ["RULE_VERSION"]);
  assert.equal(rv.rule, null);
  assert.equal(rv.boxes!.length, 4, "the other chunks are still read");
  assert.deepEqual(codes(readCpx(good.subarray(0, good.length - 10))), ["CPBX_CUT"]);
  assert.deepEqual(codes(bad((b) => { b[96] = 0x84; b[97] = 3; })), ["BOXES_OVER_CAP"]);   // 900
  assert.deepEqual(codes(bad((b) => { b[100] = 20; })), ["BOX_LIST_CUT"]);
  const noWpnt = readCpx(handCpx([["RULE", 1, rule(1, 1)], ["CPBX", 1, cpbx(DRAG4)], ["WALL", 1, body(8, (w) => { w.u16(4, 48); })]]));
  assert.deepEqual(codes(noWpnt), ["WALL_WITHOUT_WPNT"]);
  assert.deepEqual(noWpnt.walls, []);
  const cour = readCpx(handCpx([["RULE", 1, rule(1, 1)], ["CPBX", 1, cpbx(DRAG4)], ["COUR", 1, body(8, (w) => { w.u32(0, 6); w.u16(4, 8); })]]));
  assert.deepEqual(codes(cour), ["COURSES_OVER_CAP"]);
  assert.equal(cour.errors[0]!.value, 6);
});

test("the five Traxx 1.8.2 drag templates read cleanly and write back byte for byte", () => {
  const files = readdirSync(FIXTURES).filter((n) => n.endsWith(".CPX")).sort();
  assert.deepEqual(files, ["CROSSOVERDRAG.CPX", "JDRAG.CPX", "ODRAG.CPX", "PAPERCLIPDRAG.CPX", "STRAIGHTDRAG.CPX"]);
  for (const name of files) {
    const bytes = new Uint8Array(readFileSync(join(FIXTURES, name)));
    const f = readCpx(bytes);
    assert.deepEqual(f.errors, [], name);
    assert.equal(f.rule!.mode, 1, name);
    const out = writeCpx({ rule: f.rule!, boxes: f.boxes!, walls: f.walls!, points: f.points!, courses: f.courses ?? [] });
    assert.deepEqual(out, bytes, name);
  }
  const s = readCpx(new Uint8Array(readFileSync(join(FIXTURES, "STRAIGHTDRAG.CPX"))));
  assert.equal(s.points!.length, 196);
  assert.deepEqual(s.boxes![0], { slot: 0, role: 1, split: 0, lane: 0, groundLine: 1, psi: 0, x: 1040000, y: 53750, z: 0x102680 });
  assert.deepEqual(s.walls![0], { name: "Wall 1", first: 0, count: 49, side: 2, flags: 0, thickness: 256, height: 5120, closed: false, noline: false });
  const p = readCpx(new Uint8Array(readFileSync(join(FIXTURES, "PAPERCLIPDRAG.CPX"))));
  assert.equal(p.boxes![0]!.psi, 0xa000);
  assert.deepEqual(p.courses!.map((c) => [c.course, c.flags, c.thenCourse]), [[2, 1, 0], [3, 1, 1]]);
});
