/*
  Media (src/model/, src/truck/, src/audio/, src/video/): .BIN models and their collision soups, MTM TRK and CPR CAR
  manifests, sound probing, ProTracker modules and Smacker video.

  Games: every .BIN, .TRK, .CAR, sound file (.WAV, .MP3, .OGG, .MOD) in every archive and loose under GAMES, and every
  loose .SMK. Large decoded outputs are summarized: a module's patterns as one Uint16Array, its rendering as its
  length and every 1009th frame of each channel, and a film as sha256 digests over every frame's pixels, palettes and audio.
*/
import { createHash } from "node:crypto";
import * as cs from "../../dist/model/coll-soup.js";

export const kinds = ["bin", "coll-soup", "truck-lines", "mtm-trk", "cpr-car", "audio-probe", "mod", "mod-render", "smk"];

/** Every int32 word, little-endian. */
function words(list) {
  const out = new Uint8Array(list.length * 4);
  const view = new DataView(out.buffer);
  list.forEach((w, i) => view.setInt32(i * 4, w, true));
  return out;
}

function lines(ctx, bytes) {
  const l = ctx.lib.truckManifestLines(bytes);
  return { lines: l, isCprCar: ctx.lib.isCprCarLines(l), cockpit: ctx.lib.mtmTrkCockpit(l) };
}

/** A module as fixture JSON: patterns flattened to one Uint16Array of (sample, period, effect, param) cells. */
function modSummary(song) {
  if (!song) return null;
  const cells = [];
  for (const p of song.patterns) for (const c of p) cells.push(c.sample, c.period, c.effect, c.param);
  return { ...song, patterns: song.patterns.length, cells: new Uint16Array(cells) };
}

/** A film decoded to the end (or to its first error): digests over every frame. */
function smkSummary(ctx, bytes) {
  const d = ctx.lib.openSmk(bytes);
  const pixels = createHash("sha256"), palettes = createHash("sha256");
  const audio = new Map();
  const changed = [];
  let decoded = 0, error = null;
  for (;;) {
    let f;
    try { f = d.next(); } catch (e) { error = String(e?.code ?? e?.name ?? e); break; }
    if (!f) break;
    decoded++;
    pixels.update(f.pixels);
    palettes.update(f.palette);
    if (f.paletteChanged) changed.push(f.index);
    for (const a of f.audio) {
      const t = audio.get(a.track) ?? { hash: createHash("sha256"), samples: 0, chunks: 0 };
      t.hash.update(new Uint8Array(a.samples.buffer, a.samples.byteOffset, a.samples.byteLength));
      t.samples += a.samples.length;
      t.chunks++;
      audio.set(a.track, t);
    }
  }
  return {
    info: d.info, decoded, error, paletteChanged: changed,
    pixels: pixels.digest("hex"), palettes: palettes.digest("hex"),
    audio: [...audio].map(([track, t]) => ({ track, samples: t.samples, chunks: t.chunks, sha256: t.hash.digest("hex") })),
  };
}

const RENDER = { sampleRate: 44100 };

/** A rendering as fixture JSON: its length, and every 1009th frame of each channel. */
function renderSummary(out) {
  const pick = (a) => Float32Array.from({ length: Math.ceil(a.length / 1009) }, (_, i) => a[i * 1009]);
  return { sampleRate: out.sampleRate, frames: out.left.length, loopStartFrame: out.loopStartFrame, left: pick(out.left), right: pick(out.right) };
}

export function synthetic(ctx) {
  const { lib } = ctx;
  const bin = (name, w) => {
    const bytes = words(w);
    ctx.synthetic(name, bytes, () => lib.parseBin(bytes));
    ctx.synthetic(`${name}-soup`, bytes, () => cs.binBytesCollisionSoup(bytes));
  };
  const M = lib.MRGL;
  const verts = [3, 0, 0, 0, 200, 0, 0, 0, 200, 0, 200, 200, 0];
  // A small model with every state record and both facet forms.
  bin("bin-basic", [
    M.MAGNIFY, 2, M.VLIST, 0, 4, 0, 0, 0, 256, 0, 0, 0, 256, 0, 256, 256, -6,
    M.TEXTURE, 0, 0x534b4142, 0x41, 0, 0,
    M.FACETTMAP, 3, 1, 2, 3, 4, 0, 0, 0, 1, 0xff0000, 0, 2, 0, 0xff0000,
    M.COLOR, 0x7f123456,
    M.FACET, 3, 0, 0, 0, 0, 1, 2, 3,
    M.MATERIAL, 0x80000091, 65536, 32768, 1, -65536, 2, 3, 4, 5, 6, 0xabcd1234,
    M.MATERIAL2, 1, 98304, 1, 2, 3, 4, 5,
    M.MATFACET, 3, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 3, 0, 0,
    M.MAGNIFY, 5, M.ORDER, 1, 2, 3, 4, 5, 6, M.ORGIN, 1, 2, 3, M.EOL,
  ]);
  bin("bin-cycle", [
    M.MAGNIFY, 1, M.VLIST, 0, ...verts.slice(0, 10),
    M.TEXTURECYCLE, 0, 2, 0, 0, 0, 0, ...Array(8).fill(0x41414141), ...Array(8).fill(0x42424242),
    M.UZFACETTMAP, 3, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0,
    M.TEXTURE64, 0, ...Array(16).fill(0x43434343),
    M.ZFACET, 3, 0, 0, 0, 0, 0, 1, 2,
  ]);
  bin("bin-unknown-op", [M.MAGNIFY, 1, M.VLIST, 0, ...verts.slice(0, 10), M.FACET, 3, 0, 0, 0, 0, 0, 1, 2, 99, 1, 2]);
  bin("bin-past-end", [M.MAGNIFY, 1, M.VLIST, 0, ...verts.slice(0, 10), M.TFACET, 10, 0, 0]);
  bin("bin-facet-last", [M.MAGNIFY, 1, M.VLIST, 0, ...verts.slice(0, 10), M.FACET]);
  bin("bin-bad-vertices", [M.MAGNIFY, 1, M.VLIST, 0, 1000000]);
  bin("bin-one-based", [M.MAGNIFY, 1, M.VLIST, 0, ...verts.slice(0, 10), M.FACET, 3, 0, 0, 0, 0, 1, 2, 3, M.FACET, 3, 0, 0, 0, 0, 0, 2, 9]);
  bin("bin-zero-magnify", [M.MAGNIFY, 0, M.VLIST, 0, ...verts.slice(0, 10), M.FACET, 3, 0, 0, 0, 0, 0, 1, 2]);
  bin("bin-truncated", [M.MAGNIFY, 1, M.VLIST, 0, ...verts.slice(0, 10), M.MATERIAL, 1, 2]);
  bin("bin-lwo", [0x4d524f46, 0]);
  bin("bin-animated", [0x20, 0, 3, 13107, 0, 0, 0x6d617266, 0x31, 0, 0, 0x20202020, 0x20202020, 0x20202020, 0x20202020, 0x6d617266]);
  bin("bin-short", []);

  const text = (name, s) => {
    const bytes = new Uint8Array([...s].map((c) => c.charCodeAt(0)));
    ctx.synthetic(`${name}-lines`, bytes, () => lines(ctx, bytes));
    ctx.synthetic(`${name}-trk`, bytes, () => lib.parseMtmTrkLines(lib.truckManifestLines(bytes)));
    ctx.synthetic(`${name}-car`, bytes, () => lib.parseCprCarLines(lib.truckManifestLines(bytes)));
  };
  text("trk-edge", "MTM2.1 truckName\r\n Big \u0085 \rsuperiorAxlebarOffset\n1.5,,x\nLight 2 body axis pos\n1,2\nLight 2 ms on\n 12x\n"
    + "Light 0 cone: a\n1e3,.5,-0,  tex \nWave File\nA.WAV\nB.WAV\nfoo.X\n 0x10\nfoo.y\n-Infinity\n__proto__\n3\nNumber of Lights\n-0\nScrape point 1\n1,2,3,4\n\u001a\u0000COCKPIT\nmy.cpt\n");
  text("car-edge", "gtruckName\nCar\ntireModelName\na\nb\nHelmet name\nh\nWave File\nw1\nw2\npaceCarFlag\n7.9\npaceCarTireRadius\n.25e1x\nr.x\n+5\nScrape point 0");
  text("trk-mtm1", "truckName\nOld\ntruckModelName\nold.bin\nInstrument Cluster\n");
  text("empty", "");
  // MTM2.2: every part key, its edges, a block ended by another label, an unknown part key kept, parts past the 16th.
  text("trk-tr2", "MTM2.2 truckName\nParts\ntruckModelBaseName\nframe\npartOffset\n9,9,9\ntruckPartModelBaseName\nhood\npartOffset\n1,2\npartPivot\n0,3.3,5.5\n"
    + "partHinge\n1,0,0,-0.9\npartZones\n3,4,3,13,0,x\npartLights\n0,1,-1,1\npartGlow\n7\ntruckPartModelBaseName\nflat.bin\npartHinge\n0,0,0,1\npartZones\n0\n"
    + "tireModelBaseName\nbfc\npartOffset\n5,5,5\nWave File\nA.WAV\n" + Array.from({ length: 16 }, (_, i) => `truckPartModelBaseName\np${i}\n`).join(""));
  const flags = "truckModelBaseName\nframe\ntruckPartModelBaseName\npole\nflagPos\n1,1,1\ntruckFlagTextureName\nus.raw\nflagPos\n-3.1,6.58,-10.3\nflagPole\n0,3,-4\n"
    + "flagSize\n4.75,2.5\nflagPart\n0\nflagGlow\n7\ntruckFlagTextureName\nb.png\nflagSize\n20,-1\nflagPole\n0,0,0\nflagPart\n-1\ntruckFlagTextureName\nc\nflagSize\n0,x\n"
    + "tireModelBaseName\nbfc\nflagPos\n5,5,5\nWave File\nA.WAV\nengineIdleSound\nv8 idle.wav\nengineRunSound\nNone\nengineRunSound\nlate.wav\nengineSecondGearSound\nNONE\n"
    + "Wave File\nB.WAV\n" + Array.from({ length: 3 }, (_, i) => `truckFlagTextureName\nf${i}\nflagPos\n${i},0,0\n`).join("");
  text("trk-tr2-flags", `MTM2.2 truckName\nFlags\n${flags}`);
  // In a truck of another dialect none of it means anything.
  text("trk-flags", `MTM2.1 truckName\nFlags\n${flags}`);

  // A part's defaults from its box, and its hinge turn (truck/tr2.ts).
  const part = (o) => ({ modelBaseName: "p", offset: { x: 0, y: 0, z: 0 }, pivot: null, hinge: null, zones: null, lights: [], ...o });
  const box = { min: { x: -3, y: 1, z: 4 }, max: { x: 3, y: 2.5, z: 9 } };
  const v = (x, y, z) => ({ x, y, z });
  const points = [v(-3, 0, 10), v(3, -1, 10), v(-3, 3, 8), v(3, 4.6, 8), v(-3, 4.1, 4), v(3, 4, 4), v(0, 2, 2.4), v(0, 2, 2.6), v(-20, 0, 0)];
  const geometry = (name, options) => ctx.synthetic(name, null, () => ({
    pivot: lib.mtmPartPivot(options.part, options.box), zones: lib.mtmPartZones(options.part, options.box, options.points),
    turned: options.part.hinge ? options.points.map((p) => lib.mtmHingePoint(p, lib.mtmPartPivot(options.part, options.box), options.part.hinge, options.angle)) : null,
  }), options);
  geometry("tr2-part-defaults", { part: part({}), box, points });
  geometry("tr2-part-offset", { part: part({ offset: v(0, 1.5, -6) }), box, points });
  geometry("tr2-part-hinged", { part: part({ pivot: v(0, 3.3, 5.5), hinge: { axis: v(1, 2, -0.5), angle: -0.9 }, zones: [4, 3] }), box, points });
  geometry("tr2-part-half-way", { part: part({ hinge: { axis: v(0, 0, 3), angle: 1.2 } }), box, points, angle: 0.6 });

  const probe = (name, bytes) => ctx.synthetic(name, bytes, () => ({ format: lib.detectAudioFormat(bytes), rate: lib.audioSampleRate(bytes) }));
  const b = (...parts) => new Uint8Array(parts.flatMap((p) => (typeof p === "string" ? [...p].map((c) => c.charCodeAt(0)) : p)));
  probe("probe-wav", b("RIFF", [0, 0, 0, 0], "WAVE", "LIST", [3, 0, 0, 0], [1, 2, 3, 0], "fmt ", [16, 0, 0, 0], [1, 0, 2, 0], [0x22, 0x56, 0, 0]));
  probe("probe-wav-zero", b("RIFF", [0, 0, 0, 0], "WAVE", "fmt ", [16, 0, 0, 0], [1, 0, 2, 0], [0, 0, 0, 0]));
  probe("probe-ogg", b("OggS", Array(22).fill(0), [1], [30], [1], "vorbis", [0, 0, 0, 0], [2], [0x44, 0xac, 0, 0]));
  probe("probe-opus", b("OggS", Array(22).fill(0), [0], "OpusHead"));
  probe("probe-mp3", b("ID3", [3, 0, 0x10, 0, 0, 0, 2], [0, 0], Array(10).fill(0), [0xff, 0xf3, 0x84, 0]));
  probe("probe-mp3-bad", b([0xff, 0xff, 0xfc, 0]));
  probe("probe-none", b("hello"));

  // A 4-channel module exercising most effects, rendered short.
  const mod = new Uint8Array(1084 + 64 * 16 * 2 + 64);
  mod.set(b("synthetic"), 0);
  mod.set(b("sq", [], ), 20);
  mod.set([0, 32, 0x0f, 48, 0, 4, 0, 16], 20 + 22);
  mod[950] = 2; mod[952] = 0; mod[953] = 1;
  mod.set(b("M.K."), 1080);
  const cell = (p, r, c, s, period, e, x) => {
    const at = 1084 + p * 1024 + (r * 4 + c) * 4;
    mod.set([(s & 0xf0) | (period >> 8), period & 255, ((s & 15) << 4) | e, x], at);
  };
  const fx = [[0, 0x37], [1, 3], [2, 3], [3, 4], [4, 0x44], [5, 0x12], [6, 0x21], [7, 0x33], [9, 1], [0xa, 0x20], [0xc, 70], [0xe, 0x13], [0xe, 0x23],
    [0xe, 0x41], [0xe, 0x55], [0xe, 0x60], [0xe, 0x62], [0xe, 0x71], [0xe, 0x93], [0xe, 0xa2], [0xe, 0xb2], [0xe, 0xc2], [0xe, 0xd2], [0xe, 0xe1], [0xf, 3], [0xf, 150]];
  fx.forEach(([e, x], i) => { cell(0, i, i & 3, 1, [428, 381, 340, 286][i & 3], e, x); cell(1, i, (i + 1) & 3, 1, 0, e, x); });
  cell(1, 40, 0, 1, 254, 0xd, 0x12);
  for (let i = 0; i < 64; i++) mod[1084 + 2048 + i] = (i * 37) & 255;
  ctx.synthetic("mod-synthetic", mod, () => modSummary(lib.parseMod(mod)));
  ctx.synthetic("mod-render-synthetic", mod, () => renderSummary(lib.renderMod(lib.parseMod(mod), RENDER)), RENDER);
  const opts = { sampleRate: 8000, separation: 1, maxSeconds: 3 };
  ctx.synthetic("mod-render-opts", mod, () => renderSummary(lib.renderMod(lib.parseMod(mod), opts)), opts);
  // Pattern loops (nested over two channels, ended by a jump back), delays over slides and an arpeggio, one effect at a time.
  const flow = mod.slice();
  flow.fill(0, 1084, 1084 + 2048);
  const at = (r, c, s, period, e, x) => {
    const o = 1084 + (r * 4 + c) * 4;
    flow.set([(s & 0xf0) | (period >> 8), period & 255, ((s & 15) << 4) | e, x], o);
  };
  flow[950] = 1;
  at(0, 0, 1, 428, 0xf, 2); at(1, 0, 1, 428, 0xe, 0x60); at(1, 1, 1, 381, 0, 0x47); at(2, 1, 0, 0, 0xe, 0x60); at(3, 1, 0, 0, 0xe, 0x62);
  at(4, 0, 0, 0, 0xe, 0x61); at(4, 1, 0, 0, 0xe, 0xb3); at(5, 0, 0, 0, 0xe, 0xe3); at(5, 1, 0, 0, 0xe, 0x15); at(5, 2, 1, 254, 0, 0x37);
  at(5, 3, 1, 340, 0xa, 0x04); at(6, 0, 0, 0, 0xe, 0xe2); at(6, 1, 0, 0, 0xe, 0x91); at(6, 2, 0, 0, 0xe, 0xa1); at(7, 2, 0, 0, 0xb, 0);
  ctx.synthetic("mod-render-flow", flow, () => renderSummary(lib.renderMod(lib.parseMod(flow), opts)), opts);
  ctx.synthetic("mod-truncated", mod.slice(0, 1200), () => modSummary(lib.parseMod(mod.slice(0, 1200))));
  ctx.synthetic("mod-channels", null, () => ["M.K.", "6CHN", "FLT8", "12CH", "00CH", "1CH", "xxxx"].map((s) => lib.modChannels(s)));

  ctx.synthetic("smk-short", b("SMK2", Array(50).fill(0)), () => smkSummary(ctx, b("SMK2", Array(50).fill(0))));
  ctx.synthetic("smk-bad", b("SMK3", Array(120).fill(0)), () => smkSummary(ctx, b("SMK3", Array(120).fill(0))));
}

export function games(ctx) {
  const { lib } = ctx;
  const sources = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)];
  for (const e of sources(/\.BIN$/i)) {
    ctx.fixture(e, "bin", () => lib.parseBin(e.bytes));
    ctx.fixture(e, "coll-soup", () => cs.binBytesCollisionSoup(e.bytes));
  }
  for (const e of sources(/\.(TRK|CAR)$/i)) {
    ctx.fixture(e, "truck-lines", () => lines(ctx, e.bytes));
    ctx.fixture(e, "mtm-trk", () => lib.parseMtmTrkLines(lib.truckManifestLines(e.bytes)));
    ctx.fixture(e, "cpr-car", () => lib.parseCprCarLines(lib.truckManifestLines(e.bytes)));
  }
  for (const e of sources(/\.(WAV|MP3|OGG|MOD|KLP)$/i)) {
    ctx.fixture(e, "audio-probe", () => ({ format: lib.detectAudioFormat(e.bytes), rate: lib.audioSampleRate(e.bytes) }));
  }
  for (const e of sources(/\.MOD$/i)) {
    // A copy, so a module read past its end behaves as a file of its own (parseMod's Int8Array view).
    const bytes = e.bytes.slice();
    ctx.fixture(e, "mod", () => modSummary(lib.parseMod(bytes)));
    ctx.fixture(e, "mod-render", () => {
      const song = lib.parseMod(bytes);
      return song && renderSummary(lib.renderMod(song, RENDER));
    }, RENDER);
  }
  for (const e of ctx.looseFiles(/\.SMK$/i)) ctx.fixture(e, "smk", () => smkSummary(ctx, e.bytes));
}
