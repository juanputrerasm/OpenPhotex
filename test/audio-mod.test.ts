import test from "node:test";
import assert from "node:assert/strict";
import { MOD_MIX_GAIN, parseMod, renderMod } from "../src/index.ts";

/** A 4-channel module: one pattern of `rows` used rows, one square-wave sample, `notes` playing on channel 1. */
function makeMod(cells: { row: number; channel: number; period: number; sample: number; effect?: number; param?: number }[], songLength = 1): Uint8Array {
  const channels = 4;
  const bytes = new Uint8Array(1084 + 64 * channels * 4 + 64);
  bytes.set(new TextEncoder().encode("TEST"), 0);
  // Sample 1: 64 bytes, square, volume 64, no loop.
  const o = 20;
  bytes[o + 22] = 0; bytes[o + 23] = 32; bytes[o + 25] = 64; bytes[o + 29] = 1;
  bytes[950] = songLength;
  bytes.set(new TextEncoder().encode("M.K."), 1080);
  for (const c of cells) {
    const at = 1084 + (c.row * channels + c.channel) * 4;
    bytes[at] = (c.sample & 0xf0) | (c.period >> 8); bytes[at + 1] = c.period & 255;
    bytes[at + 2] = ((c.sample & 15) << 4) | (c.effect ?? 0); bytes[at + 3] = c.param ?? 0;
  }
  const data = 1084 + 64 * channels * 4;
  for (let i = 0; i < 64; i++) bytes[data + i] = i < 32 ? 100 : 156;
  return bytes;
}

test("a module's header and cells read: signature, channels, orders, a cell's sample and period", () => {
  const song = parseMod(makeMod([{ row: 2, channel: 1, period: 428, sample: 1 }]))!;
  assert.equal(song.title, "TEST");
  assert.equal(song.channels, 4);
  assert.equal(song.songLength, 1);
  assert.equal(song.samples[0]!.length, 64);
  assert.equal(song.samples[0]!.data.length, 64);
  assert.deepEqual(song.patterns[0]![2 * 4 + 1], { sample: 1, period: 428, effect: 0, param: 0 });
  assert.equal(parseMod(new Uint8Array(2000)), null, "no signature");
  assert.equal(parseMod(new Uint8Array(10)), null);
});

test("a song plays once through at speed 6, tempo 125: 64 rows of 6 ticks of 20 ms", () => {
  const song = parseMod(makeMod([{ row: 0, channel: 0, period: 428, sample: 1 }]))!;
  const out = renderMod(song, { sampleRate: 8000 });
  assert.equal(out.left.length, 64 * 6 * 160);
  assert.ok(out.left.some((v) => Math.abs(v) > 0.05), "the note sounds");
  assert.ok(out.left.every((v) => v >= -1 && v <= 1));
  // Channel 0 is on the left: more there than on the right (separation 0.5).
  const energy = (a: Float32Array) => a.reduce((s, v) => s + v * v, 0);
  assert.ok(energy(out.left) > energy(out.right) * 1.5);
});

test("tempo and speed effects change the length; a pattern break skips the rest of the pattern", () => {
  const fast = parseMod(makeMod([{ row: 0, channel: 0, period: 428, sample: 1, effect: 0xf, param: 3 }]))!;
  assert.equal(renderMod(fast, { sampleRate: 8000 }).left.length, 64 * 3 * 160);
  const breaks = parseMod(makeMod([{ row: 7, channel: 0, period: 0, sample: 0, effect: 0xd, param: 0 }]))!;
  assert.equal(renderMod(breaks, { sampleRate: 8000 }).left.length, 8 * 6 * 160);
  const tempo = parseMod(makeMod([{ row: 0, channel: 0, period: 0, sample: 0, effect: 0xf, param: 250 }]))!;
  assert.equal(renderMod(tempo, { sampleRate: 8000 }).left.length, 64 * 6 * 80);
});

test("a position jump back to the start ends the render at the loop point", () => {
  const looping = parseMod(makeMod([{ row: 15, channel: 0, period: 0, sample: 0, effect: 0xb, param: 0 }], 1))!;
  const out = renderMod(looping, { sampleRate: 8000 });
  assert.equal(out.loopStartFrame, 0);
  assert.equal(out.left.length, 16 * 6 * 160);
});

test("the mix: a channel's level falls with the square root of the channel count, not the count", () => {
  const one = parseMod(makeMod([{ row: 0, channel: 0, period: 428, sample: 1 }]))!;
  const peak = (a: Float32Array) => a.reduce((m, v) => Math.max(m, Math.abs(v)), 0);
  const four = renderMod(one, { sampleRate: 8000, separation: 0 });
  // A full-volume note (samples of 100 / 128) alone in a four-channel song: MOD_MIX_GAIN / sqrt(4), half to each side at separation 0.
  const level = peak(four.left);
  assert.ok(level > 0 && Math.abs(level - (MOD_MIX_GAIN / 2) * 0.5 * (100 / 128)) < 0.02, `${level}`);
});

test("a pattern loop (E6x) plays its rows again and the song goes on", () => {
  // Rows 0 to 3 three times, then the other 60.
  const loop = parseMod(makeMod([{ row: 0, channel: 0, period: 428, sample: 1, effect: 0xe, param: 0x60 }, { row: 3, channel: 0, period: 0, sample: 0, effect: 0xe, param: 0x62 }]))!;
  assert.equal(renderMod(loop, { sampleRate: 8000 }).left.length, (3 * 4 + 60) * 6 * 160);
  // A jump back to the start after the loop is still where the song loops.
  const jump = parseMod(makeMod([{ row: 3, channel: 0, period: 0, sample: 0, effect: 0xe, param: 0x61 }, { row: 7, channel: 1, period: 0, sample: 0, effect: 0xb, param: 0 }]))!;
  const out = renderMod(jump, { sampleRate: 8000 });
  assert.equal(out.left.length, (2 * 4 + 4) * 6 * 160);
  assert.equal(out.loopStartFrame, 0);
  // Two channels looping on one row with different counts: six passes until neither jumps back.
  const both = parseMod(makeMod([{ row: 1, channel: 0, period: 0, sample: 0, effect: 0xe, param: 0x61 }, { row: 1, channel: 1, period: 0, sample: 0, effect: 0xe, param: 0x62 }]))!;
  assert.equal(renderMod(both, { sampleRate: 8000 }).left.length, (6 * 2 + 62) * 6 * 160);
});

test("a pattern delay (EEx) holds its own row for x more rows, without playing the note again", () => {
  const delay = parseMod(makeMod([{ row: 0, channel: 0, period: 428, sample: 1 }, { row: 1, channel: 1, period: 0, sample: 0, effect: 0xe, param: 0xe3 }]))!;
  assert.equal(renderMod(delay, { sampleRate: 8000 }).left.length, (64 + 3) * 6 * 160);
  const held = parseMod(makeMod([{ row: 0, channel: 0, period: 428, sample: 1, effect: 0xe, param: 0xe1 }]))!;
  const { left } = renderMod(held, { sampleRate: 8000 });
  assert.ok(left.slice(6 * 160, 12 * 160).every((v) => v === 0), "the 64-frame sample is not started again");
});

test("an arpeggio's first tick plays the row's own note, not the last arpeggio's", () => {
  const cells = (param: number) => [{ row: 0, channel: 0, period: 214, sample: 1, effect: 0, param: 0x77 }, { row: 1, channel: 0, period: 856, sample: 1, effect: 0, param }];
  const second = (param: number) => renderMod(parseMod(makeMod(cells(param)))!, { sampleRate: 8000 }).left.slice(6 * 160, 7 * 160);
  assert.ok(second(0).some((v) => v !== 0));
  assert.deepEqual(second(0x37), second(0));
});
