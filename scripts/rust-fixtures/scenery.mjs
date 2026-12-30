/*
  Scenery: a level's side files. CP4 lakes (.WTR), falls (.WFL) and vegetation (.VEG), message replacements (.LOC),
  the sun (SUN.TXT), animated textures (.ANI, tv/ani), cockpits (.CPT and POWERBIG.200/.400/.480), sounds (.KLP, SOUNDnnn.TXT) and ground boxes
  (.RA0/.RA1/.CL0, .RA4/.RA5/.CL2, .CLR and the version 6 grid size rules).

  Synthetic kinds are named "<handler>--<case>"; the Rust test (tests/scenery_fixtures.rs) dispatches on the part
  before "--". Game kinds are the handler names themselves.
*/
export const kinds = [
  "wtr", "wtr-rewrite", "wfl", "wfl-rewrite", "veg", "veg-rewrite", "loc", "sun", "cpt", "cockpit", "klp", "ambient",
  "text-stress", "ani", "gbox", "clr-grid", "grid-size", "gbox-depth",
];

const LIMIT = 20000;
const latin1 = (s) => Buffer.from(s, "latin1");

/* Deterministic sample: every item when under the limit, else an even stride. */
function sample(list, limit = LIMIT) {
  if (list.length <= limit) return list;
  const step = list.length / limit;
  return Array.from({ length: limit }, (_, i) => list[Math.floor(i * step)]);
}

const AT = [[0, 0], [100.5, 2000], [-33, 4100], [8191.9, 8191.9], [16383, 3], [5000, -1], [123456, 654321]];

function wtrRun(lib, bytes, options) {
  const wtr = lib.parseWtr(bytes, options.cells === undefined ? {} : { cells: options.cells });
  return { wtr, lakeAt: options.at.map(([x, z]) => lib.wtrLakeAt(wtr, x, z)) };
}

function wflRun(lib, bytes, options) {
  const wfl = lib.parseWfl(bytes, options.cells === undefined ? {} : { cells: options.cells });
  return { wfl, pointsFt: wfl.falls.map((f) => lib.wflPointsFt(f)) };
}

function vegRun(lib, bytes) {
  const veg = lib.parseMtm2Veg(bytes);
  const t = veg.trees.count, c = veg.clumps;
  const trees = [...new Set([0, 1, Math.floor(t / 2), t - 1])].filter((i) => i >= 0 && i < t).map((i) => ({ i, at: lib.vegTreeAt(veg.trees, i) }));
  const clumps = [];
  for (const k of [0, Math.floor(c.tiles.length / 2), c.tiles.length - 1]) {
    const tile = c.tiles[k];
    if (tile && tile.count > 0 && tile.first < c.count) clumps.push({ tile: k, i: tile.first, at: lib.vegClumpAt(c, tile, tile.first) });
  }
  return { veg, trees, clumps };
}

const wtrWriteLakes = (wtr) => wtr.lakes.map((k) => ({ flags: k.flags, height: k.height, seeds: k.seeds, box: k.box, tileCount: k.tileCount }));
const wflWriteFalls = (wfl) => wfl.falls.map((f) => ({
  source: f.source, flags: f.flags, speed: f.speed, height: f.height, points: f.points, opacity: f.opacity, mist: f.mist, volume: f.volume,
  mistDepth: f.mistDepth, mistHeight: f.mistHeight, roughFrom: f.roughFrom, soundName: f.soundName, textureName: f.textureName,
}));

function cockpitRun(lib, bytes) {
  return { sections: lib.parseCockpitSections(bytes), layout: lib.parseCockpitLayout(bytes) };
}

function klpRun(lib, bytes) {
  const klp = lib.parseKlp(bytes);
  return { klp, written: klp ? lib.writeKlp(klp) : null };
}

function ambientRun(lib, bytes) {
  const sounds = lib.parseMtmAmbientSounds(bytes);
  const masks = [...sounds.oneShots, ...sounds.loops].map((s) => Array.from({ length: 9 }, (_, w) => lib.weatherMaskIncludes(s.weatherMask, w)));
  return { sounds, masks };
}

function stressRun(lib, bytes) {
  return {
    cpt: lib.parseCpt(bytes), sun: lib.parseMtmSun(bytes), ambient: lib.parseMtmAmbientSounds(bytes),
    loc: lib.parseLoc(bytes), klp: lib.parseKlp(bytes),
  };
}

/* decodeGroundBoxes as Int32Array columns (a level holds thousands of boxes), and the grids encodeGroundBoxes rebuilds. */
/* A parsed .ANI and what writeAnimations makes of it. */
function aniRun(lib, bytes) {
  const animations = lib.parseAnimations(bytes);
  return { animations, written: lib.writeAnimations(animations), baseFps: lib.ANIMATION_BASE_FPS };
}

function gboxRun(lib, ra0, ra1, cl0, o) {
  const boxes = lib.decodeGroundBoxes(ra0, ra1, cl0, o.gridSize, o.heightOffset, o.depth);
  const col = (f) => Int32Array.from(boxes, f);
  const faces = (key) => Int32Array.from(boxes.flatMap((b) => b[key]));
  const encoded = lib.encodeGroundBoxes(boxes, o.gridSize, o.heightOffset, o.depth);
  return {
    count: boxes.length,
    x: col((b) => b.x), y: col((b) => b.y), lower: col((b) => b.lower), upper: col((b) => b.upper),
    midX: col((b) => b.midX), midY: col((b) => b.midY), midZ: col((b) => b.midZ),
    faceTexture: faces("faceTexture"), faceRotation: faces("faceRotation"), faceMirror: faces("faceMirror"),
    encoded,
  };
}

export function synthetic(ctx) {
  const { lib } = ctx;
  const S = (name, bytes, run, options = null) => ctx.synthetic(name, bytes, run, options);
  const W = (name, options, run) => ctx.synthetic(name, null, run, options);

  // ---- WTR
  const map256 = new Uint8Array(65536);
  map256.fill(1, 0, 10); map256.fill(2, 300, 305);
  const lakes = [
    { flags: 1, height: 200, seeds: [{ x: 1, z: 0 }], box: { minX: 0, minZ: 0, maxX: 9, maxZ: 0 }, tileCount: 10 },
    { flags: 0, height: 4096, seeds: [{ x: 44, z: 1 }, { x: 45, z: 1 }], box: { minX: 44, minZ: 1, maxX: 48, maxZ: 1 }, tileCount: 5 },
  ];
  const map512 = new Uint8Array(512 * 512);
  map512.fill(1, 1000, 1100);
  const lakes512 = [{ flags: 1, height: -40, seeds: [{ x: 500, z: 1 }], box: { minX: 488, minZ: 1, maxX: 511, maxZ: 2 }, tileCount: 100 }];
  const wtrWrites = {
    v1: [lakes, map256, {}], edge: [lakes, map256, { edgeRule: true }], v2: [lakes512, map512, {}],
    "v2-version": [lakes512, map512, { version: 2 }], "v1-as-v2": [lakes, map256, { version: 2 }],
    "bad-map": [lakes, new Uint8Array(1000), {}], "no-lakes": [[], map256, {}],
    "high": [[{ ...lakes[0], height: 4097 }], map256, {}],
    "window": [[{ ...lakes[0], height: 9000 }], map256, { heightWindow: { step: 16, base: 100 } }],
    "window-neg": [[{ ...lakes[0], height: -50 }], map256, { heightWindow: { step: 128, base: -100 } }],
    "frac": [[{ ...lakes[0], height: 10.5 }], map256, {}], "v2-frac": [[{ ...lakes512[0], height: 1.5 }], map512, {}],
    "v2-huge": [[{ ...lakes512[0], height: 2 ** 31 }], map512, {}],
    "no-seeds": [[{ ...lakes[0], seeds: [] }], map256, {}],
    "nine-seeds": [[{ ...lakes[0], seeds: Array(9).fill({ x: 1, z: 1 }) }], map256, {}],
    "box-out": [[{ ...lakes[0], box: { minX: 0, minZ: 0, maxX: 256, maxZ: 0 } }], map256, {}],
    "box-frac": [[{ ...lakes[0], box: { minX: 0.5, minZ: 0, maxX: 2, maxZ: 0 } }], map256, {}],
    "odd-numbers": [[{ flags: 70000.7, height: 3, seeds: [{ x: -1, z: 65537 }], box: { minX: 1, minZ: 2, maxX: 3, maxZ: 4 }, tileCount: -5 }], map256, {}],
  };
  for (const [name, [l, m, o]] of Object.entries(wtrWrites)) {
    W(`wtr-write--${name}`, { lakes: l, tileMap: Array.from(m.length > 2000 ? [] : m), mapSize: m.length, fill: m === map256 ? "map256" : m === map512 ? "map512" : null, opts: o }, () => lib.writeWtr(l, m, o));
  }
  const good = lib.writeWtr(lakes, map256, { edgeRule: true });
  const good2 = lib.writeWtr(lakes512, map512);
  const patch = (base, edits) => { const b = Uint8Array.from(base); const v = new DataView(b.buffer); for (const [o, kind, val] of edits) v[kind](o, val, true); return b; };
  // BODY at 64; record 0 at 72, record 1 at 136; TMAP at 64 + 8 + 2 * 64 = 200.
  const wtrParses = {
    good: [good, {}], "good-cells": [good, { cells: 256 }], "cells-512": [good, { cells: 512 }],
    v2: [good2, {}], "v2-cells": [good2, { cells: 512 }], "v2-cells-256": [good2, { cells: 256 }],
    short: [good.subarray(0, 20), {}], magic: [patch(good, [[0, "setUint8", 0x4e]]), {}],
    major0: [patch(good, [[4, "setUint16", 0]]), {}], major3: [patch(good, [[4, "setUint16", 3]]), {}],
    "header-small": [patch(good, [[8, "setUint32", 16]]), {}], "count-big": [patch(good, [[12, "setUint32", 100000]]), {}],
    "v1-tiles-odd": [patch(good, [[16, "setUint16", 128]]), {}], "v1-tiles-odd-cells": [patch(good, [[16, "setUint16", 128]]), { cells: 256 }],
    "v2-tiles": [patch(good2, [[18, "setUint16", 256]]), {}],
    "no-body": [patch(good, [[32, "setUint8", 0x58]]), {}], "body-past": [patch(good, [[40, "setUint32", 0xffffff]]), {}],
    "tmap-size": [patch(good, [[60, "setUint32", 100]]), {}], "tmap-size-cells": [patch(good, [[60, "setUint32", 100]]), { cells: 256 }],
    "v2-tmap-size": [patch(good2, [[60, "setUint32", 100]]), {}],
    "body-stride": [patch(good, [[68, "setUint16", 32]]), {}], "body-n": [patch(good, [[64, "setUint32", 3]]), {}],
    "dup-id": [patch(good, [[136, "setUint8", 1]]), {}], "zero-id": [patch(good, [[72, "setUint8", 0]]), {}],
    "seeds-0": [patch(good, [[73, "setUint8", 0]]), {}], "seeds-9": [patch(good, [[137, "setUint8", 9]]), {}],
    "tile-count": [patch(good, [[72 + 44, "setUint32", 11]]), {}], "tile-orphan": [patch(good, [[200 + 5000, "setUint8", 7]]), {}],
    "v2-neg": [patch(good2, [[72 + 4, "setInt32", -1000]]), {}],
    "tmap-gone": [patch(good, [[48, "setUint8", 0x41]]), {}],
    "dup-body": [(() => { const b = patch(good, [[12, "setUint32", 3]]); return b; })(), {}],
  };
  for (const [name, [b, o]] of Object.entries(wtrParses)) S(`wtr--${name}`, b, () => wtrRun(lib, b, { ...o, at: AT }), { ...o, at: AT });
  for (const [name, h, w] of [["in", 10, null], ["low", 0, null], ["top", 4096, null], ["frac", 2.5, null], ["win", 600, { step: 128, base: 10 }], ["win-hi", 1045, { step: 128, base: 10 }], ["win-out", 1046, { step: 128, base: 10 }], ["neg", -5, { step: 64, base: -20 }]]) {
    W(`wtr-height--${name}`, { height: h, window: w }, () => ({ ok: lib.wtrV1HeightOk(h, w ?? undefined), wfl: lib.wflFallFitsV1({ height: h }, w ?? undefined), range: lib.wtrHeightRange(2, w?.step, w?.base), range1: lib.wtrHeightRange(1) }));
  }

  // ---- WFL
  const fall = { source: 1, flags: 7, speed: 160, height: 300, points: [{ x: 16, z: 32 }, { x: 4000, z: 32 }], opacity: 80, mist: 50, volume: 100, soundName: "FALLS", textureName: "WATER\xe9" };
  const wflWrites = {
    v10: [[fall], {}], v11: [[{ ...fall, mistDepth: 150 }, { ...fall, roughFrom: 255, points: Array(8).fill({ x: 1, z: 2 }) }], {}],
    "v11-defaults": [[{ ...fall, mistDepth: 100, mistHeight: 0, roughFrom: 0 }], {}],
    v2: [[{ ...fall, height: -100, points: [{ x: 0, z: 0 }, { x: 262143, z: 5 }] }], { cells: 512 }],
    "cells-300": [[fall], { cells: 300 }], none: [[], {}], many: [Array(65).fill(fall), {}],
    "one-point": [[{ ...fall, points: [{ x: 1, z: 1 }] }], {}], "nine-points": [[{ ...fall, points: Array(9).fill({ x: 1, z: 1 }) }], {}],
    "point-out": [[{ ...fall, points: [{ x: 1, z: 1 }, { x: 131072, z: 0 }] }], {}],
    "point-frac": [[{ ...fall, points: [{ x: 1.5, z: 1 }, { x: 2, z: 0 }] }], {}],
    "high": [[{ ...fall, height: 4097 }], {}], "high-window": [[{ ...fall, height: 4097 }], { heightWindow: { step: 32, base: 0 } }],
    "neg-v1": [[{ ...fall, height: -1 }], {}], "frac-v2": [[{ ...fall, height: 0.5 }], { cells: 512 }],
    "source-256": [[{ ...fall, source: 256 }], {}], "opacity-frac": [[{ ...fall, opacity: 1.5 }], {}],
    "name-long": [[{ ...fall, soundName: "ABCDEFGHIJKLMNOP" }], {}], "name-15": [[{ ...fall, soundName: "ABCDEFGHIJKLMNO" }], {}],
    "name-wide": [[{ ...fall, textureName: "€" }], {}], "name-nul": [[{ ...fall, textureName: "A\0B" }], {}],
    "rough-bad": [[{ ...fall, roughFrom: 300 }], {}], "flags-wide": [[{ ...fall, flags: 0x12345, speed: -1 }], {}],
  };
  for (const [name, [f, o]] of Object.entries(wflWrites)) W(`wfl-write--${name}`, { falls: f, opts: o }, () => lib.writeWfl(f, o));
  const wgood = lib.writeWfl([fall, { ...fall, mistDepth: 30, mistHeight: 255, roughFrom: 252 }]);
  const wgood10 = lib.writeWfl([fall]);
  const wgood2 = lib.writeWfl([{ ...fall, height: -7 }], { cells: 512 });
  // FALL chunk at 48; record 0 at 56.
  const wflParses = {
    good: [wgood, {}], "good-10": [wgood10, {}], "good-cells": [wgood, { cells: 256 }], "cells-512": [wgood, { cells: 512 }],
    v2: [wgood2, {}], "v2-cells": [wgood2, { cells: 512 }], short: [wgood.subarray(0, 31), {}],
    magic: [patch(wgood, [[3, "setUint8", 0]]), {}], major0: [patch(wgood, [[4, "setUint16", 0]]), {}], major3: [patch(wgood, [[4, "setUint16", 3]]), {}],
    "v1-512": [patch(wgood, [[16, "setUint16", 512], [18, "setUint16", 512]]), {}], "tiles-z": [patch(wgood, [[18, "setUint16", 255]]), {}],
    "header-big": [patch(wgood, [[8, "setUint32", 1 << 30]]), {}], "count-big": [patch(wgood, [[12, "setUint32", 1000]]), {}],
    "fall-ver": [patch(wgood, [[36, "setUint32", 2]]), {}], "fall-past": [patch(wgood, [[44, "setUint32", 1 << 20]]), {}],
    "not-fall": [patch(wgood, [[32, "setUint8", 0x47]]), {}], "chunk-small": [patch(wgood, [[44, "setUint32", 4]]), {}],
    stride: [patch(wgood, [[52, "setUint16", 100]]), {}], n65: [patch(wgood, [[48, "setUint32", 65]]), {}], n3: [patch(wgood, [[48, "setUint32", 3]]), {}],
    "points-1": [patch(wgood, [[58, "setUint8", 1]]), {}], "points-9": [patch(wgood, [[58, "setUint8", 9]]), {}],
    "name-full": [patch(wgood, [[56 + 80, "setUint32", 0x41414141], [56 + 84, "setUint32", 0x41414141], [56 + 88, "setUint32", 0x41414141], [56 + 92, "setUint32", 0x9f9f8141]]), {}],
    "v1-height-big": [patch(wgood, [[64, "setUint32", 0xfffffff0]]), {}],
  };
  for (const [name, [b, o]] of Object.entries(wflParses)) S(`wfl--${name}`, b, () => wflRun(lib, b, o), o);

  // ---- VEG
  const species = [
    { model: "PINE01.BIN", farModel: "PINE01F.BIN", kind: 0, collide: 1, flags: 9, trunkDiameter: 64, trunkHeight: 160, modelFade: [800, 950], cardBand: [900, 3000], grassDistance: 0, name: "Pine \xe9" },
    { model: "GRASS.BIN", farModel: "", kind: 1, collide: 2, flags: 0, trunkDiameter: 0, trunkHeight: 0, grassDistance: 700, name: "" },
    { model: "X".repeat(70), farModel: "\u{1F600}Y", kind: 0, collide: 0, flags: 4, trunkDiameter: 1, trunkHeight: 2 },
  ];
  const trees = {
    count: 4, position: Int32Array.from([9000, 10, 9000, 100, 20, 100, 8191, 0, 9000, -5000, 7, 3]), species: Uint16Array.from([0, 0, 2, 0]),
    heading: Uint16Array.from([0, 16384, 65535, 3]), scale: Uint16Array.from([4096, 100, 8192, 256]), tint: Uint8Array.from([1, 2, 3, 4]), tier: Uint8Array.from([0, 1, 2, 1]),
  };
  const clumps = {
    count: 3, tiles: [{ tx: 1, tz: 2, first: 0, count: 2 }, { tx: 5, tz: 2, first: 2, count: 1 }], species: Uint16Array.from([1, 1, 1]),
    offset: Uint8Array.from([0, 255, 128, 3, 7, 9]), y: Int32Array.from([-256, 512, 77]), heading: Uint8Array.from([0, 128, 255]), scale: Uint8Array.from([0, 64, 255]), tint: Uint8Array.from([0, 0, 0]),
  };
  const vegIn = { species, trees, clumps, rule: "seed=1\r\nmask=ART\\X_V.PNG\r\n", info: "tool=Traxx\r\n# note=1\r\n=bad\r\n__proto__=x\r\n toolVersion = 1.7 \r\nbuilt=\x85\r\ntool=again" };
  const vegJson = (v) => ctx.plain(v);
  const vegWrites = {
    full: [vegIn, {}], "full-cells": [vegIn, { cells: 256 }], "tree-out": [vegIn, { cells: 1 }],
    "tile-out": [{ ...vegIn, trees: { ...trees, count: 0 } }, { cells: 4 }], empty: [{ species: [], trees: { ...trees, count: 0 }, clumps: { ...clumps, count: 0 } }, {}],
    "no-text": [{ ...vegIn, rule: null, info: "" }, {}],
  };
  for (const [name, [v, o]] of Object.entries(vegWrites)) W(`veg-write--${name}`, { veg: vegJson(v), raw: { species: v.species, trees: { count: v.trees.count, position: [...v.trees.position], species: [...v.trees.species], heading: [...v.trees.heading], scale: [...v.trees.scale], tint: [...v.trees.tint], tier: [...v.trees.tier] }, clumps: { count: v.clumps.count, tiles: v.clumps.tiles, species: [...v.clumps.species], offset: [...v.clumps.offset], y: [...v.clumps.y], heading: [...v.clumps.heading], scale: [...v.clumps.scale], tint: [...v.clumps.tint] }, rule: v.rule ?? null, info: v.info ?? null }, opts: o }, () => lib.writeMtm2Veg(v, o));
  const vgood = lib.writeMtm2Veg(vegIn);
  // Directory at 32: SPEC 32, TREE 48, GRAS 64, RULE 80, INFO 96.
  const r32 = (b, o) => new DataView(b.buffer, b.byteOffset).getUint32(o, true);
  const specOff = r32(vgood, 40), treeOff = r32(vgood, 56), grasOff = r32(vgood, 72);
  const shortSpec = (() => {
    // A SPEC of stride 136 (no fade bands or name).
    const b = Uint8Array.from(vgood); const v = new DataView(b.buffer); v.setUint16(specOff + 4, 136, true); return b;
  })();
  const vegParses = {
    good: vgood, short: vgood.subarray(0, 31), magic: patch(vgood, [[0, "setUint8", 0]]), major2: patch(vgood, [[4, "setUint16", 2]]),
    "header-small": patch(vgood, [[8, "setUint32", 31]]), "count-big": patch(vgood, [[12, "setUint32", 1 << 20]]),
    "spec-136": shortSpec, "spec-stride": patch(vgood, [[specOff + 4, "setUint16", 100]]), "spec-n": patch(vgood, [[specOff, "setUint32", 50]]),
    "tree-stride": patch(vgood, [[treeOff + 4, "setUint16", 19]]), "tree-n": patch(vgood, [[treeOff, "setUint32", 1e6]]),
    "gras-tiles": patch(vgood, [[grasOff + 8, "setUint32", 0xffffffff]]), "gras-stride": patch(vgood, [[grasOff + 4, "setUint16", 8]]),
    "spec-ver": patch(vgood, [[36, "setUint32", 2]]), "dup-id": patch(vgood, [[48, "setUint32", 0x43455053]]),
    "info-past": patch(vgood, [[108, "setUint32", 1e6]]), "spec-zero-n": patch(vgood, [[specOff, "setUint32", 0]]),
  };
  for (const [name, b] of Object.entries(vegParses)) S(`veg--${name}`, b, () => vegRun(lib, b));

  // ---- Text formats
  const text = {
    loc: {
      basic: "TRI Message System\r\n256\r\nLOC\r\n@@TAG\r\nHello\r\n@@STRING\r\nOla\r\nmundo\r\n@@COMMENT\r\nnot me\r\n@@TAG\r\n\r\nTwo\r\n@@STRING\r\n\r\n@@END\r\n@@TAG\r\nlate\r\n",
      "no-end": "TRI Message System\n256xyz\nLOC\n@@TAGjunk\nA\n@@STRINGx\nB\rC",
      "comment-only": "TRI Message System\r\n 256\r\nLOC\r\n@@COMMENT\r\nx\r\n",
      empty: "TRI Message System\r\n256\r\nLOC", "bad-header": "TRI Message System \r\n256\r\nLOC\r\n", "bad-count": "TRI Message System\r\n255\r\nLOC\r\n",
      "no-rows": "TRI Message System", "tag-no-string": "TRI Message System\r\n256\r\nLOC\r\n@@TAG\r\na\r\nb\r\n@@TAG\r\n\xe9\x85\r\n",
    },
    sun: {
      basic: "// type\r\n1\r\n// pos\r\n 100, -2.5e3 , 7x\r\n// radius\r\n.5\r\n// layers\r\n2\r\nFLARE1, 1, 0.25, 0, 0, 63, 63\r\nFLARE2,-0.5,abc,1.9,x\r\n// rays\r\n3\r\n1,2,3\r\n\r\n4\r\n",
      empty: "", junk: "abc\r\nInfinity\r\n-0\r\n1e400\r\n0x10\r\nA\r\n5\r\n1,2\r\n",
      "few-layers": "0\r\n1,2,3\r\n10\r\n5\r\nA,1,1,1,1,1,1\r\n", nbsp: "\xa0 2 \xa0\r\n\x85,1,2\r\n3",
      "neg-count": "1\r\n0,0,0\r\n1\r\n-3\r\n-2\r\n",
    },
    cpt: {
      basic: "; comment\r\nVERSION = 1\r\nCAB = _DEFAULT_CP.BIN\r\nEYE = 0, 4, 1\r\nSPEEDO = _N1.BIN, -1.2, 3.1, 2.7, 0, 0, 1, 304.5, 2.65\r\nTACH = _N2.BIN, 0.8, 3.2, 2.7, 0, 0, 1, 153, 0.0261\r\nWHEEL = _W.BIN, 0, 2.9, 1.85, 0, 0, 1, 7\r\nSHIFTER = _S.BIN, 1, 2, 3, 1, 0, 0, -5.42, 5.38, 17.74, 30.26, 42.62, 53.42\r\nGEARLAMP_P = P.BIN\r\nGEARLAMP_1 = 1.BIN\r\nSHIFTLIGHT = L.BIN, 6500\r\nMIRROR = 1.02, 4.4, 2.75, 0, 0, -1, 1.15, 0.35, 65536\r\n\x1a",
      numbers: "version = 0x1F\r\neye = 1e3, .5, 5.\r\nMirror = , 1 , +2, -0x10, 0b11, 0o7, Infinity, -Infinity, 1_0, 12px, \xa01\xa0\r\nspeedo = A, 1, 2\r\nwheel = W,1,2,3,4,5,6\r\nshiftlight = \r\nshiftlight = X\r\ngearlamp_ = Z\r\ngearlamp_r =\r\ngearlamp_\xdf = B\r\nnoequals\r\n=v\r\nEYE = 1,2\r\nCAB =\r\nVERSION =\r\n",
      empty: "", "eye-short": "EYE = 1, 2\r\nVERSION = x\r\n",
    },
    cockpit: {
      basic: "; Background\r\nMAIN.RAW\r\nLEFT.RAW\r\n; 3d window\r\n0,0,640,200\r\n; speedo center\r\n100, 300\r\n; radius\r\n40\r\n; needle\r\nNEEDLE.BIN\r\n; zero\r\n-135\r\n; dpu\r\n2.25\r\n; face\r\n1,2,3,4\r\n; tach\r\n500,300\r\n30\r\nN2.BIN\r\n-90\r\n0.03\r\n5,6,7,8\r\n; wheel\r\n1,1,1,1\r\n; erase\r\n2,2,2,2\r\n; wheel base\r\nWHEEL\r\n; mirrors\r\n1\r\n10,10,100,40\r\n0,0,32768\r\n0,1.5,-2\r\n49152\r\n0,0,90,30\r\nMIRROR.RAW\r\n; shifter\r\nSHIFT\r\n9,9,9,9\r\n; light\r\nLIGHT\r\n8,8,8,8\r\n",
      short: "; Background\r\nMAIN.RAW\r\n; 3d\r\n0,0,1,1\r\n", empty: "", "no-comment": "A\r\nB\r\n;x\r\nC",
      "huge-mirrors": "; bg\r\nM\r\n; w\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n50\r\n",
      "endless-mirrors": "; bg\r\nM\r\n; w\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n1\r\n99999999999\r\n",
      "zero-mirrors": "; bg\r\nM\r\n" + "; v\r\n1,2\r\n".repeat(16) + "; m\r\nx\r\n; s\r\nS\r\n1\r\nL\r\n2,3\r\n",
    },
    klp: {
      t0: "0", t1: "1 100 5000\r\n", t2: " 2\t7\n0 ", t3: "3 2\r\n500 10\r\n0 20\r\n", t4: "4 1 9 8", t5: "5 1 -3 2", t6: "6 2 1 2 3 4",
      t7: "7 1 2", neg: "-1 1 2", empty: "  \r\n", junk: "1 x 3", partial: "1 12abc 3", "t1-short": "1 5", "count-0": "3 0", "count-21": "3 21 " + "1 ".repeat(42),
      "count-short": "3 2 1 2 3", big: "1 99999999999999999999999 1e5", "plus": "+2 +5 -0",
    },
    ambient: {
      basic: "checkpoint wav\r\nCHECK.WAV\r\nfinish\r\nLAP.WAV\r\nnum one shots\r\n2\r\nwav, vol, min, max, mask\r\nBIRD.WAV, 0.8, 5, 10, 511\r\nOWL, 1e-1, x, 3\r\nnum loops\r\n1\r\nwav, vol, mask\r\nWIND.WAV, 1, 0x3\r\n",
      empty: "", "loop-only": "a\r\nb\r\nc\r\nd\r\ne\r\n0\r\nlabels\r\nf\r\n2\r\nlabels\r\nL1,2,-1\r\n", "count-junk": "a\r\nb\r\nc\r\nd\r\ne\r\nzz\r\nl\r\nX,1,2,3,4\r\n",
    },
    ani: {
      basic: "4\r\nFAN1.RAW\r\n4,16384\r\nFAN1.RAW\r\nFAN2.RAW\r\nFAN3.RAW\r\nFAN4.RAW\r\nFS1.RAW\r\n2,32768\r\nFS1.RAW\r\nFS2.RAW\r\nL1.RAW\r\n3,8192\r\nL1.RAW\r\nL2.RAW\r\nL3.RAW\r\nW1.RAW\r\n2,65536\r\nW1.RAW\r\nW2.RAW\r\n",
      lf: "2\nA.RAW\n2,16384\nA.RAW\nB.RAW\nC.RAW\n3,4096\nC.RAW\nD.RAW\nE.RAW\n",
      cr: "2\rA.RAW\r2,16384\rA.RAW\rB.RAW\rC.RAW\r2,100\rC.RAW\rD.RAW",
      mixed: "1\r\nA\nB\r2,7\r\n\rA\nB\r\n",
      "leading-blank": "\r\n\r\n  \r\n\t\r\n1\r\nA.RAW\r\n2,16384\r\nA.RAW\r\nB.RAW\r\n",
      eof: "1\r\nA.RAW\x1a\r\n2,1\x1a6384\r\nA\x1a.RAW\r\nB.RAW\r\n\x1a",
      "eof-only": "\x1a\r\n\x1a1\r\nA\r\n2\r\nA\r\nB\r\n\x1a\x1a",
      empty: "", blank: "\r\n\r\n  \r\n", "count-junk": "x4\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-trail": "2abc\r\nA\r\n2,1\r\nA\r\nB\r\nC\r\n2,2\r\nC\r\nD\r\n",
      "count-neg": "-1\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-neg-zero": "-0\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-plus": "+1\r\nA\r\n2,1\r\nA\r\nB\r\n",
      "count-1024": "1024\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-1025": "1025\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-huge": "9".repeat(400) + "\r\nA\r\n2,1\r\nA\r\nB\r\n",
      "count-zero": "0\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-float": "1.9\r\nA\r\n2,1\r\nA\r\nB\r\nC\r\n2,1\r\nC\r\nD\r\n", "count-space": " \xa0 1 2\r\nA\r\n2,1\r\nA\r\nB\r\n",
      "count-over": "5\r\nA\r\n2,1\r\nA\r\nB\r\n",
      "frames-0": "2\r\nA\r\n0,1\r\nB\r\n2,1\r\nB\r\nC\r\n", "frames-1": "2\r\nA\r\n1,1\r\nA\r\nB\r\n2,1\r\nB\r\nC\r\n",
      "frames-256": "1\r\nA\r\n256,16384\r\n" + Array.from({ length: 256 }, (_, i) => `F${i}.RAW\r\n`).join(""),
      "frames-257": "1\r\nA\r\n257,16384\r\n" + Array.from({ length: 257 }, (_, i) => `F${i}.RAW\r\n`).join(""),
      "frames-neg": "1\r\nA\r\n-2,1\r\nA\r\nB\r\n", "frames-junk": "1\r\nA\r\nx,1\r\nA\r\nB\r\n", "frames-trail": "1\r\nA\r\n2x,1\r\nA\r\nB\r\n",
      "frames-space": "1\r\nA\r\n 2 , 300 \r\nA\r\nB\r\n",
      "single-skipped": "3\r\nA\r\n1,16384\r\nA\r\nB\r\n2,16384\r\nB1\r\nB2\r\nC\r\n1,5\r\nC\r\n",
      "no-rate": "1\r\nA\r\n2\r\nA\r\nB\r\n", "rate-empty": "1\r\nA\r\n2,\r\nA\r\nB\r\n", "rate-junk": "1\r\nA\r\n2,abc\r\nA\r\nB\r\n",
      "rate-trail": "1\r\nA\r\n2,16384px,9\r\nA\r\nB\r\n", "rate-neg": "1\r\nA\r\n2,-8192\r\nA\r\nB\r\n", "rate-zero": "1\r\nA\r\n2,0\r\nA\r\nB\r\n",
      "rate-neg-zero": "1\r\nA\r\n2,-0\r\nA\r\nB\r\n", "rate-float": "1\r\nA\r\n2,1.5e9\r\nA\r\nB\r\n", "rate-hex": "1\r\nA\r\n2,0x10\r\nA\r\nB\r\n",
      "rate-huge": "1\r\nA\r\n2," + "9".repeat(400) + "\r\nA\r\nB\r\n", "rate-big": "1\r\nA\r\n2,99999999999999999999\r\nA\r\nB\r\n",
      "truncated-frames": "1\r\nA\r\n4,16384\r\nA\r\nB", "truncated-one": "2\r\nA\r\n2,1\r\nA\r\nB\r\nC\r\n3,1\r\nC", "truncated-header": "2\r\nA\r\n2,1\r\nA\r\nB\r\nC",
      "truncated-name": "2\r\nA\r\n2,1\r\nA\r\nB\r\n", "count-only": "3",
      "blank-name": "2\r\nA\r\n2,1\r\nA\r\nB\r\n\r\nC\r\n2,1\r\nC\r\nD\r\n", "blank-frame": "1\r\nA\r\n3,1\r\nA\r\n\r\nB\r\n",
      lower: "1\r\nfan1.raw\r\n2,16384\r\nfan1.raw\r\nFan2.Raw\r\n", accents: "1\r\n\xe9t\xe9\xdf\xff\r\n2,1\r\n\xe0\x9a\r\n\xb5\x83\r\n",
      "inner-space": "1\r\n  A B.RAW  \r\n2,1\r\nFAN1.RAW  FAN2.RAW\r\nX\r\n",
    },
  };
  const runners = {
    loc: (b) => lib.parseLoc(b), sun: (b) => lib.parseMtmSun(b), cpt: (b) => lib.parseCpt(b), cockpit: (b) => cockpitRun(lib, b),
    klp: (b) => klpRun(lib, b), ambient: (b) => ambientRun(lib, b), ani: (b) => aniRun(lib, b),
  };
  for (const [kind, cases] of Object.entries(text)) {
    for (const [name, s] of Object.entries(cases)) {
      const b = latin1(s);
      S(`${kind}--${name}`, b, () => runners[kind](b));
    }
  }
  for (const [name, k] of Object.entries({
    t0: { type: 0, loops: [] }, t1: { type: 1, loops: [{ start: 5, end: 99 }] }, "t2-open": { type: 2, loops: [{ start: 0, end: null }] }, "t2-none": { type: 2, loops: [] },
    t5: { type: 5, loops: [{ start: 1, end: 2 }, { start: 3, end: null }] }, floats: { type: 3, loops: [{ start: 1.5, end: 1e21 }, { start: -0.000001, end: 1.5e-7 }, { start: 123456789012, end: -2 }] },
  })) W(`klp-write--${name}`, k, () => lib.writeKlp(k));
  // writeAnimations: numbers as strings so NaN and the infinities survive JSON.
  for (const [name, list] of Object.entries({
    none: [], basic: [{ baseName: "FAN1.RAW", frames: ["FAN1.RAW", "FAN2.RAW"], rate: 16384 }, { baseName: "L1", frames: ["L1", "L2", "L3"], rate: 8192 }],
    "one-frame": [{ baseName: "A", frames: ["A"], rate: 1 }], "no-frames": [{ baseName: "A", frames: [], rate: 1 }],
    rates: [1.9, -1.9, -0.5, 0, -0, 2 ** 40 + 0.5, 1e21, 1e-7, NaN, Infinity, -Infinity].map((rate, i) => ({ baseName: `R${i}`, frames: ["X", "Y"], rate })),
    text: [{ baseName: "\xe9\xdf\xff", frames: ["\u0100\u20ac", "\u{1F600}", "a\x1ab", "", " pad "], rate: 3 }],
  })) {
    W(`ani-write--${name}`, { animations: list.map((a) => ({ ...a, rate: String(a.rate) })) }, () => lib.writeAnimations(list));
  }
  for (const [name, s] of Object.entries({ basic: "2\r\nA\r\n2,1\r\nA\r\nB\r\nC\r\n3,99\r\nC\r\nD\r\nE\r\n", lower: "1\nfan\n2\nfan1\nfan2" })) {
    const b = latin1(s);
    S(`ani-roundtrip--${name}`, b, () => { const a = lib.parseAnimations(b); const w = lib.writeAnimations(a); return { written: w, again: lib.parseAnimations(w) }; });
  }
  for (const [name, m, w] of [["all", 511, 8], ["none", 0, 0], ["bit", 4, 2], ["neg", -1, 31], ["shift-wrap", 2, 33], ["frac", 3.9, 1.5]]) {
    W(`weather--${name}`, { mask: m, weather: w }, () => lib.weatherMaskIncludes(m, w));
  }

  // ---- Ground boxes
  const g = 4, cells = 16;
  const ra0 = new Uint8Array(cells).map((_, i) => i * 3), ra1 = new Uint8Array(cells).map((_, i) => (i % 3 ? i * 5 : 0));
  const cl0 = new Uint8Array(cells * 12).map((_, i) => (i * 37) & 0xff);
  const cl0n = new Uint8Array(cells * 6).map((_, i) => i * 7);
  const ra16 = new Uint8Array(cells * 2).map((_, i) => (i * 91) & 0xff);
  const gb = {
    basic: [ra0, ra1, cl0, g, 0, 8], "no-faces": [ra0, ra1, null, g, 0, 8], narrow: [ra0, ra1, cl0n, g, 0, 8], "faces-bad": [ra0, ra1, cl0.subarray(0, 100), g, 0, 8],
    "faces-long": [ra0, ra1, new Uint8Array(cells * 12 + 5).fill(0xff), g, 0, 8], short: [ra0.subarray(0, 10), ra1, cl0, g, 0, 8],
    offset: [ra0, ra1, cl0, g, -255, 8], d16: [ra16, ra16, cl0, g, 7, 16], "d16-short": [ra0, ra1, cl0, g, 0, 16],
  };
  for (const [name, [a, b, c, gs, off, d]] of Object.entries(gb)) {
    const o = { gridSize: gs, heightOffset: off, depth: d };
    // Input bytes: ra0, ra1, cl0 (lengths in options).
    const joined = Uint8Array.from([...a, ...b, ...(c ?? [])]);
    S(`gbox--${name}`, joined, () => ({ boxes: lib.decodeGroundBoxes(a, b, c, gs, off, d), cols: gboxRun(lib, a, b, c, o) }), { ...o, lengths: [a.length, b.length, c ? c.length : null] });
  }
  const box = (x, y, lower, upper, t = [1, 2, 3, 4, 5, 6], r = [0, 1, 2, 3, 0, 1], m = [3, 2, 1, 0, 0, 0]) => ({ x, y, lower, upper, faceTexture: t, faceRotation: r, faceMirror: m });
  const encodes = {
    basic: [[box(0, 0, 0, 1), box(3, 3, 100, 255, [-5, 4095, 4096, NaN, 9.7, 70000])], 4, 0, 8],
    replace: [[box(1, 1, 0, 1), box(1, 1, 5, 6, [7])], 4, 0, 8], offset: [[box(2, 1, -200, -100)], 4, -255, 8],
    d16: [[box(0, 1, 300, 65535, [], [9], [7])], 4, 0, 16], "out": [[box(4, 0, 0, 1)], 4, 0, 8], neg: [[box(-1, 0, 0, 1)], 4, 0, 8],
    "upper-0": [[box(0, 0, 0, 0)], 4, 0, 8], "upper-256": [[box(0, 0, 0, 256)], 4, 0, 8], "lower-frac": [[box(0, 0, 0.5, 3)], 4, 0, 8],
    "x-frac": [[box(0.5, 0, 1, 3), box(0.25, 1, 1, 3)], 4, 0, 16], "x-nan": [[box(NaN, 0, 1, 3)], 4, 0, 8],
  };
  for (const [name, [boxes, gs, off, d]] of Object.entries(encodes)) {
    W(`gbox-encode--${name}`, { boxes: boxes.map((b) => ({ ...b, x: String(b.x), faceTexture: b.faceTexture.map(String) })), gridSize: gs, heightOffset: off, depth: d }, () => lib.encodeGroundBoxes(boxes, gs, off, d));
  }
  for (const [name, w] of [["zero", 0], ["max", 0xffff], ["mixed", 0x9abc], ["neg", -1], ["big", 2 ** 33 + 5], ["frac", 4097.9]]) {
    W(`clr-word--${name}`, { word: w }, () => ({ word: lib.decodeClrWord(w), back: lib.encodeClrWord(w & 0xfff, (w >> 12) & 3, (w >> 14) & 3), defaults: lib.encodeClrWord(w) }));
  }
  const clr = new Uint8Array(32).map((_, i) => i * 9);
  for (const [name, b, gs] of [["wide", clr, 4], ["narrow", clr.subarray(0, 16), 4], ["short", clr.subarray(0, 20), 4], ["long", clr, 3], ["zero", new Uint8Array(0), 0]]) {
    S(`clr-grid--${name}`, b, () => { const grid = lib.decodeClrGrid(b, gs); return { grid, bytes: grid ? lib.encodeClrGrid(grid) : null }; }, { gridSize: gs });
  }
  W("clr-encode--numbers", { words: [0, 1, 65535, 65536, -1, 300.7, -300.7, 2 ** 32 + 2] }, () => lib.encodeClrGrid([0, 1, 65535, 65536, -1, 300.7, -300.7, 2 ** 32 + 2]));
  for (const [name, file, length, c] of [
    ["clr", "DATA\\X.CLR", 131072, 256], ["lower", "x.ra0", 512 * 512 * 2, 512], ["ra-8", "A.B.RA5", 65536, 256], ["bad", "X.RA0", 65537, 256],
    ["ext", "X.TXT", 1, 1], ["noext", "RA1", 4, 2], ["lte", "T.LTE", 7 * 9, 3], ["newline", "a.b\nc.RA0", 4, 2], ["newline-ext", "a\nb.RA0", 4, 2],
  ]) W(`grid-size--${name}`, { name: file, length, cells: c }, () => lib.checkMtm2GridSize(file, length, c));
  for (const [name, a, b, c, names] of [["d8", 16, 16, 4, null], ["d16", 32, 32, 4, null], ["mixed", 16, 32, 4, null], ["bad", 15, 16, 4, ["RA4", "RA5"]], ["names", 16, 16, 4, ["X.RA4", "Y.RA5"]]]) {
    W(`gbox-depth--${name}`, { lower: a, upper: b, cells: c, names }, () => lib.mtm2GroundBoxDepth(new Uint8Array(a), new Uint8Array(b), c, names ?? undefined));
  }
  for (const [name, v, d, st, ba] of [["d8", 10, 8, undefined, undefined], ["d16", 1000, 16, undefined, undefined], ["d16-step", 1000, 16, 32, -50], ["d8-base", 3, 8, 64, 12.5]]) {
    W(`gbox-ft--${name}`, { value: v, depth: d, step: st ?? null, base: ba ?? null }, () => lib.mtm2GroundBoxHeightFt(v, d, st, ba));
  }
}

export function games(ctx) {
  const { lib } = ctx;
  const items = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)];
  for (const e of items(/\.WTR$/i)) {
    for (const cells of [undefined, 256, 512]) {
      const o = cells === undefined ? { at: AT } : { cells, at: AT };
      ctx.fixture(e, "wtr", () => wtrRun(lib, e.bytes, o), o);
    }
    let w = null;
    try { w = lib.parseWtr(e.bytes); } catch { /* recorded by "wtr" */ }
    if (w?.tileMap && w.lakes.length) ctx.fixture(e, "wtr-rewrite", () => lib.writeWtr(wtrWriteLakes(w), w.tileMap, { edgeRule: w.edgeRule }));
  }
  for (const e of items(/\.WFL$/i)) {
    for (const cells of [undefined, 256, 512]) ctx.fixture(e, "wfl", () => wflRun(lib, e.bytes, cells === undefined ? {} : { cells }), cells === undefined ? null : { cells });
    let w = null;
    try { w = lib.parseWfl(e.bytes); } catch { /* recorded by "wfl" */ }
    if (w?.falls.length) ctx.fixture(e, "wfl-rewrite", () => lib.writeWfl(wflWriteFalls(w), { cells: w.cells }));
  }
  for (const e of items(/\.VEG$/i)) {
    ctx.fixture(e, "veg", () => vegRun(lib, e.bytes));
    let v = null;
    try { v = lib.parseMtm2Veg(e.bytes); } catch { /* recorded by "veg" */ }
    if (v) ctx.fixture(e, "veg-rewrite", () => lib.writeMtm2Veg({ species: v.species, trees: v.trees, clumps: v.clumps, rule: v.rule, info: null }));
  }
  for (const e of items(/\.LOC$/i)) ctx.fixture(e, "loc", () => lib.parseLoc(e.bytes));
  for (const e of items(/(^|[\\/])SUN\.TXT$/i)) ctx.fixture(e, "sun", () => lib.parseMtmSun(e.bytes));
  for (const e of items(/\.ANI$/i)) ctx.fixture(e, "ani", () => aniRun(lib, e.bytes));
  for (const e of items(/\.CPT$/i)) ctx.fixture(e, "cpt", () => lib.parseCpt(e.bytes));
  for (const e of items(/\.(200|400|480)$/i)) ctx.fixture(e, "cockpit", () => cockpitRun(lib, e.bytes));
  for (const e of items(/\.KLP$/i)) ctx.fixture(e, "klp", () => klpRun(lib, e.bytes));
  for (const e of items(/(^|[\\/])SOUND\d*\.TXT$/i)) ctx.fixture(e, "ambient", () => ambientRun(lib, e.bytes));
  // Every small text file through the line parsers that cannot loop on a stray count.
  const texts = items(/\.(TXT|INI|CFG|DEF|CPT|LOC|KLP)$/i).filter((e) => e.bytes.length <= 65536);
  for (const e of sample(texts)) ctx.fixture(e, "text-stress", () => stressRun(lib, e.bytes));

  // Ground boxes: by stem, in each pod (or loose folder).
  const byStem = new Map();
  for (const e of items(/\.(RA[0-5]|CL[0-2]|CLR|LTE)$/i)) {
    const name = e.pod ? e.entry : e.file;
    const where = e.pod ?? "loose";
    const stem = name.replace(/\.[^.\\/]*$/, "").toUpperCase();
    const ext = name.slice(name.lastIndexOf(".") + 1).toUpperCase();
    const key = `${where}|${stem}`;
    if (!byStem.has(key)) byStem.set(key, {});
    byStem.get(key)[ext] = e;
    // The version 6 size rules, for both world sizes.
    for (const cells of [128, 256, 512]) ctx.fixture(e, "grid-size", () => lib.checkMtm2GridSize(name, e.bytes.length, cells), { name: name.replace(/^.*[\\/]/, ""), cells });
    if (ext === "CLR") for (const gs of [128, 256, 512]) ctx.fixture(e, "clr-grid", () => { const grid = lib.decodeClrGrid(e.bytes, gs); return { grid, bytes: grid ? lib.encodeClrGrid(grid) : null }; }, { gridSize: gs });
  }
  const nameOf = (e) => (e.pod ? e.entry : e.file);
  for (const set of byStem.values()) {
    for (const [lo, up, fa] of [["RA0", "RA1", "CL0"], ["RA4", "RA5", "CL2"]]) {
      const a = set[lo], b = set[up], c = set[fa] ?? null;
      if (!a || !b) continue;
      for (const cells of [256, 512]) ctx.fixture(b, "gbox-depth", () => lib.mtm2GroundBoxDepth(a.bytes, b.bytes, cells, [lo, up]), { lower: nameOf(a), cells, names: [lo, up] });
      const n8 = Math.sqrt(b.bytes.length), n16 = Math.sqrt(b.bytes.length / 2);
      const [gridSize, depth] = Number.isInteger(n8) ? [n8, 8] : Number.isInteger(n16) ? [n16, 16] : [256, 8];
      const heightOffset = a.game === "hb" && lo === "RA4" ? -255 : 0;
      const o = { lower: nameOf(a), faces: c ? nameOf(c) : null, gridSize, heightOffset, depth };
      ctx.fixture(b, "gbox", () => gboxRun(lib, a.bytes, b.bytes, c?.bytes ?? null, o), o);
    }
  }
}
