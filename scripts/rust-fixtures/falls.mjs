/*
  Community Patch 4's waterfall build (src/sim/cp4/falls.ts, fall-sheet.ts, fall-droplets.ts): the engine's .WFL
  reader, the record checks and validation, the walk and the hotfix 3 sheet, the landings, mist, sound, looks and the
  droplet emitter.

  Synthetic kinds are named "<handler>--<case>"; the Rust test (crates/openphotex-sim/tests/cp4_falls_fixtures.rs)
  dispatches on the part before "--". "build" cases walk named ground and water functions (GROUNDS, WATERS below,
  mirrored in the Rust test); "grid" cases walk fallGround and fallWater over a height grid and lake map stored in
  the case's .bin. Games: every .WFL in every archive under GAMES, built on its track's terrain and lakes as OpenMTM2
  does (worker/cp4-falls.js).
*/
export const kinds = ["falls-track"];

// ---- Scenes (mirrored by the Rust test) ----

const GROUNDS = {
  shelf: (_x, z) => (z >= 1000 ? 100 : 20),
  slope: (_x, z) => (z >= 2000 ? 100 : z >= 1960 ? 100 - (2000 - z) : 60),
  flat: () => 0,
  cliff: (_x, z) => (z >= 4000 ? 175 : 0),
  channel: (x, z) => (z >= 1000 ? 100 : Math.abs(x - 1020) < 1 ? 100 - (1000 - z) * 0.6 : 99.7),
  ridge: (x, z) => (z >= 1000 ? 100 : 100 - (1000 - z) * 0.6 + Math.max(0, 12 - Math.abs(x - 1020)) * 3),
  terraces: (_x, z) => (z >= 1000 ? 100 : 100 - 10 * Math.floor((1000 - z) / 15)),
  funnel: (x, z) => (z >= 1000 ? 100 : 100 - (1000 - z) * 0.5 + Math.abs(x - 1020) * 0.4),
};
const WATERS = {
  dry: () => () => null,
  const: (h) => () => h,
  twoPools: () => (x) => (x < 1012 || x > 1028 ? 50 : null),
  stripes: () => (x) => (Math.floor(x / 6) % 2 === 0 ? 50 : null),
  below: (h) => (_x, z) => (z < 990 ? h : null),
};
const sceneGround = (s) => GROUNDS[s.ground];
const sceneWater = (s) => WATERS[s.water](s.h ?? 0);

/** A record as parseWfl gives it, crest points in feet (the TS test's `rec`). */
function rec(o) {
  const speed = o.speed ?? 96, flags = o.flags ?? 2;
  return {
    id: o.id ?? 1, source: o.source ?? 0, flags, freeze: (flags & 1) !== 0, splash: (flags & 2) !== 0, sound: (flags & 4) !== 0,
    speed, speedFtPerSec: speed / 16, height: o.height, heightFt: o.height / 2,
    points: o.pts.map(([x, z]) => ({ x: Math.round(x * 16), z: Math.round(z * 16) })),
    opacity: o.opacity ?? 100, mist: o.mist ?? 100, volume: o.volume ?? 100, mistDepth: o.mistDepth ?? 100, mistHeight: o.mistHeight ?? 100,
    roughFrom: o.roughFrom ?? 0, soundName: o.sound ?? "", textureName: o.texture ?? "",
  };
}

/**
 * Everything read off a build: the meshes, the debug columns of fall 0 at its spacing, every fall's mists, sounds,
 * and a droplet run. `o.droplets` is a list of steps whose `player` is an offset from fall 0's first stream;
 * `o.dropletFlags` replaces every fall's flags for the droplet run.
 */
function report(lib, meshes, falls, o, debug) {
  const out = { meshes };
  if (debug && o.debug !== false && meshes.falls.length) {
    const f = meshes.falls[0];
    out.debug = debug(falls[f.index], f.spacing);
  }
  out.mists = lib.fallMists(meshes.falls, o.mists ?? {});
  out.recordMists = meshes.falls.map((f) => lib.fallMist(f, falls[f.index], { waterfallMistPct: 50, stream: f.streams.length - 1 }));
  out.sounds = meshes.falls.map((f) => [lib.fallSound(f), lib.fallSound(f, falls[f.index], { snow: true })]);
  if (o.droplets && meshes.falls.length && meshes.falls[0].streams.length) {
    const dropFalls = o.dropletFlags === undefined ? meshes.falls : meshes.falls.map((f) => ({ ...f, flags: o.dropletFlags }));
    const s0 = meshes.falls[0].streams[0];
    const state = lib.createFallDroplets(dropFalls);
    out.droplets = o.droplets.map((step) => {
      const bursts = lib.stepFallDroplets(state, dropFalls, { ...step, player: [s0.x + step.player[0], s0.z + step.player[1]] });
      return { bursts, budget: state.budget };
    });
    out.dropletState = state;
  }
  return out;
}

const STEPS = [
  { dt: 1 / 60, player: [0, 0], enabled: true }, { dt: 1 / 30, player: [3, -2], enabled: true },
  { dt: 0.25, player: [0, 0], enabled: true, dropletsPct: 250 }, { dt: 10, player: [0, 0], enabled: true },
  { dt: 1 / 60, player: [400, 0], enabled: true }, { dt: 0.1, player: [8192, 0], enabled: true },
  { dt: 0.1, player: [0, 0], enabled: true, weather: 5 }, { dt: 0.1, player: [0, 0], enabled: false },
  { dt: 0.1, player: [0, 0], enabled: true, dropletsPct: 0 }, { dt: -1, player: [0, 0], enabled: true, dropletsPct: 1 },
  { dt: 0.5, player: [10, 10], enabled: true, dropletsPct: 999 },
];

function buildScene(lib, c) {
  const ground = sceneGround(c.scene), water = sceneWater(c.scene);
  const opts = { ...(c.lakes ?? {}), ground, water };
  for (const k of ["heightRange", "wfDepthScale", "waterfallBulk"]) if (c[k] !== undefined) opts[k] = c[k];
  const meshes = lib.buildFallMeshes(c.falls, opts);
  return report(lib, meshes, c.falls, c, c.debug ? (f, sp) => lib.fallDebugColumns(f, sp, { ground, water, cells: c.lakes?.cells }) : null);
}

// ---- Height grids for the "grid" cases ----

/** A deterministic hash in [0, 1). */
const noise = (i) => { let x = (i * 2654435761) >>> 0; x ^= x >>> 15; x = Math.imul(x, 0x2c1b3c6d) >>> 0; x ^= x >>> 12; return (x >>> 8) / 16777216; };

/** A classic or fine grid (cells a side at 32 ft or 8 ft): a plateau from z 3200 ft, a cliff, slopes and pools below. */
function terrainFt(xft, zft) {
  if (zft >= 3200) return 149 + 2 * noise(Math.floor(xft) * 7 + Math.floor(zft));
  if (zft >= 3150) return 40 + (zft - 3150) * 2;
  return 30 + 10 * noise(Math.floor(xft / 32) * 131 + Math.floor(zft / 32)) + Math.max(0, 2500 - zft) * 0.02;
}

function gridCase(lib, { cells, fine, h128, step = 128, base = 0 }) {
  const side = fine ? 4 * cells : cells, cellFt = fine ? 8 : 32;
  const n = side * side;
  const samples = h128 ? new Int32Array(n) : new Uint16Array(n);
  for (let z = 0; z < side; z++) for (let x = 0; x < side; x++) {
    const ft = terrainFt(x * cellFt, z * cellFt);
    samples[z * side + x] = h128 ? Math.round(ft * 128) + base * 128 : Math.round(ft * 128);
  }
  const map = new Uint8Array(cells * cells);
  for (let tz = 0; tz < cells; tz++) for (let tx = 0; tx < cells; tx++) {
    if (tz >= 100 && tz < 140 && tx >= 20 && tx < 60) map[tz * cells + tx] = 2; // the source lake on the plateau
    else if (tz >= 70 && tz < 97 && tx >= 25 && tx < 50) map[tz * cells + tx] = 1; // the pool below
    else if (tz >= 70 && tz < 97 && tx >= 52 && tx < 56) map[tz * cells + tx] = 7; // a lake the loader refused
  }
  const bytes = new Uint8Array(samples.byteLength + map.length);
  bytes.set(new Uint8Array(samples.buffer), 0);
  bytes.set(map, samples.byteLength);
  return { bytes, samples, map, layout: { type: h128 ? "i32" : "u16", count: n, mapOffset: samples.byteLength, mapCount: map.length } };
}

function gridRun(lib, g, c) {
  const heights = { mode: c.mode, coarse: c.fine ? null : g.samples, fine: c.fine ? g.samples : null };
  const lakes = { lakes: c.lakeTable, tileMap: g.map, cells: c.cells };
  const ground = lib.fallGround(heights, { cells: c.cells, h128: !!c.h128 });
  const water = lib.fallWater(lakes, c.lvlWaterFt);
  const at = c.probes.map(([x, z, s]) => [ground(x, z), water(x, z, s)]);
  const meshes = lib.buildFallMeshes(c.falls, { ...lakes, ground, water, heightRange: c.heightRange });
  return { at, ...report(lib, meshes, c.falls, { debug: c.name === "classic", ...c }, (f, sp) => lib.fallDebugColumns(f, sp, { ground, water, cells: c.cells })) };
}

export function synthetic(ctx) {
  const { lib } = ctx;
  const W = (name, options, run) => ctx.synthetic(name, null, () => run(options), options);

  // ---- The engine's reader
  const fileOf = (n = 1, extra = {}) => lib.writeWfl(Array.from({ length: n }, (_, i) => ({
    source: 0, flags: 2, speed: 96, height: 200, points: [{ x: 1600 + i * 64, z: 1600 }, { x: 1600 + i * 64, z: 2400 }],
    opacity: 80, mist: 50, volume: 100, soundName: "ROAR", textureName: "", ...extra,
  })));
  const poke16 = (b, o, v) => { const c = b.slice(); c[o] = v & 255; c[o + 1] = v >> 8; return c; };
  const poke32 = (b, o, v) => { const c = poke16(b, o, v & 0xffff); c[o + 2] = (v >>> 16) & 255; c[o + 3] = v >>> 24; return c; };
  const ok = fileOf();
  const two = new Uint8Array(ok.length + 16);
  two.set(ok.slice(0, 48)); two.set(ok.slice(32, 48), 48); two.set(ok.slice(48), 64);
  const named = fileOf(1);
  for (let i = 0; i < 16; i++) named[56 + 0x50 + i] = 0x41;
  named[56 + 0x60] = 0xe9;
  const rough = lib.writeWfl([0, 25, 250, 251, 254, 255].map((roughFrom, i) => ({
    source: 0, flags: 2, speed: 96, height: 200, points: [{ x: 1600 + i * 64, z: 1600 }, { x: 1600 + i * 64, z: 2400 }],
    opacity: 80, mist: 50, volume: 100, soundName: "", textureName: "", roughFrom,
  })));
  const v2 = lib.writeWfl([{ source: 1, flags: 7, speed: 200, height: -40, points: [{ x: 262000, z: 5 }, { x: 100, z: 5 }], opacity: 90, mist: 10, volume: 5 }], { cells: 512 });
  const reads = {
    ok: [ok], two: [fileOf(2, { mistDepth: 150, mistHeight: 0 })], empty: [new Uint8Array(0)], short: [ok.slice(0, 3)],
    magic: [Uint8Array.from([0x4d, 0x57, 0x46, 0x58, ...ok.slice(4)])], header: [ok.slice(0, 0x1f)],
    major3: [poke16(ok, 4, 3)], major0: [poke16(ok, 4, 0)], "dir-inside": [poke32(ok, 8, 0x10)], "dir-past": [poke32(ok, 12, 99)],
    size: [poke16(ok, 0x10, 128)], "v1-as-512": [ok, 512], "v2-at-256": [v2, 256], v2: [v2, 512],
    unknown: [(() => { const u = ok.slice(); u.set([0x58, 0x58, 0x58, 0x58], 32); return u; })()],
    "bad-version": [poke32(ok, 36, 2)], "out-of-bounds": [poke32(ok, 44, 100000)], stride: [poke16(ok, 52, 0x7f)],
    "no-records": [poke32(ok, 48, 0)], duplicate: [poke32(poke32(poke32(two, 12, 2), 40, 64), 56, 64)],
    truncated: [poke32(fileOf(3), 48, 9)], "chunk-small": [poke32(ok, 44, 4)], "nine-points": [poke16(fileOf(2), 56 + 2, 9)],
    "one-point": [poke16(fileOf(1), 56 + 2, 1)], named: [named], many: [fileOf(64)], rough: [rough],
    "zero-room": [poke32(poke32(ok, 44, 100), 48, 5)],
  };
  for (const [name, [bytes, cells]] of Object.entries(reads)) {
    const o = cells ? { cells } : {};
    ctx.synthetic(`read--${name}`, bytes, () => {
      const file = lib.readFallFile(bytes, o);
      return { file, check: lib.checkFallRecords(file.falls, { cells }) };
    }, o);
  }

  // ---- Record checks
  const okRec = (id, o = {}) => ({ ...rec({ id, pts: [[100, 100], [110, 100]], height: 100 }), ...o });
  const records = {
    mixed: [[
      okRec(1, { opacity: 150, mist: 250, volume: 230, mistDepth: 0, mistHeight: 255 }), okRec(0), okRec(1),
      okRec(3, { points: [{ x: 0x20000, z: 0 }, { x: 0, z: 0 }] }), okRec(4, { speed: 15 }), okRec(5, { speed: 1601 }),
      okRec(6, { height: 0 }), okRec(7, { height: 4097 }), okRec(8, { flags: 8 }), okRec(9, { soundName: "ABCDEFGHIJKLMNOP" }),
      okRec(10, { points: [{ x: 1, z: 1 }] }), okRec(11, { speed: 16, height: 4096, flags: 7 }), okRec(12, { textureName: "☃".repeat(15) }),
    ], {}],
    held: [[okRec(5, { speed: 1 }), okRec(5)], {}],
    many: [Array.from({ length: 66 }, (_, i) => okRec(i + 1)), {}],
    v2: [[okRec(1, { height: -10 }), okRec(2, { height: 5000, points: [{ x: 0x3ffff, z: 0 }, { x: 0, z: 0 }] }), okRec(3, { points: [{ x: 0x40000, z: 0 }, { x: 0, z: 0 }] })],
      { cells: 512, heightRange: lib.fallHeightRange(2, { step: 32, base: -10 }) }],
    alt: [[okRec(1, { height: 4096 }), okRec(2, { height: 5000 }), okRec(3, { height: 9000 })], { heightRange: lib.fallHeightRange(1, { step: 64, base: 2000, si3: true }) }],
  };
  for (const [name, [falls, o]] of Object.entries(records)) W(`records--${name}`, { falls, ...o }, (c) => lib.checkFallRecords(c.falls, { cells: c.cells, heightRange: c.heightRange }));

  // ---- Validation
  const tileMap = new Uint8Array(65536);
  for (let tx = 30; tx <= 40; tx++) tileMap[100 * 256 + tx] = 1;
  const vctx = { lakes: [{ id: 1, height: 200 }], tileMap: [...tileMap.entries()].filter(([, v]) => v).map(([i, v]) => [i, v]) };
  const fed = rec({ pts: [[1000, 3200], [1040, 3200]], height: 200, source: 1 });
  const validations = [
    [fed, true], [{ ...fed, source: 2 }, true], [fed, false], [{ ...fed, height: 201 }, true],
    [rec({ pts: [[1040, 3200], [1000, 3200]], height: 200, source: 1 }), true], [rec({ pts: [[1000, 3200], [1001.5, 3200]], height: 200 }), false],
    [rec({ pts: [[1000, 3200], [1010, 3200], [1001, 3201]], height: 200 }), false], [rec({ pts: [[1000, 3200], [2100, 3200]], height: 200 }), false],
    [rec({ pts: [[1000, 3200], [2024, 3200]], height: 200 }), false], [rec({ pts: [[1000, 3200], [1001, 3200], [2100, 3200]], height: 200, source: 9 }), true],
    [rec({ pts: [[8190, 100], [2, 100]], height: 200 }), false], [{ ...fed, source: 0, height: 999 }, true],
    [rec({ pts: [[1000, 3200], [1320, 3200]], height: 200, source: 1 }), true],
    [rec({ pts: [[3000, 3000], [3020, 3000], [3030, 3000 - 17.3125]], height: 200 }), false],
    [rec({ pts: [[3000, 3000], [3020, 3000], [3010, 3000 - 17.3125]], height: 200 }), false],
    [rec({ pts: [[1000, 3200], [1020, 3200], [1040, 3200], [1040, 3200]], height: 200, source: 1 }), true],
    [rec({ pts: [[1000, 3200], [1020, 3200], [1040, 3201]], height: 200, source: 1 }), true],
  ];
  W("validate--cases", { cases: validations.map(([f, withCtx]) => ({ fall: f, ctx: withCtx })), ctx: vctx }, (c) => {
    const map = new Uint8Array(65536);
    for (const [i, v] of c.ctx.tileMap) map[i] = v;
    const full = { lakes: c.ctx.lakes, tileMap: map };
    return c.cases.map(({ fall, ctx: w }) => lib.validateFall(fall, w ? full : {}));
  });
  W("validate--v6", { fall: rec({ pts: [[16380, 100], [6, 100]], height: 200, source: 3 }), lakes: [{ id: 3, height: 200 }] }, (c) => {
    const map = new Uint8Array(512 * 512);
    for (let tx = 0; tx < 512; tx++) map[4 * 512 + tx] = 3;
    return [lib.validateFall(c.fall, { lakes: c.lakes, tileMap: map, cells: 512 }), lib.validateFall(c.fall, { lakes: c.lakes, tileMap: map }), lib.validateFall(c.fall, { lakes: c.lakes, tileMap: map.subarray(0, 100), cells: 512 })];
  });

  // ---- Builds on named grounds
  const shelf = rec({ pts: [[1000, 1000], [1040, 1000]], height: 200, speed: 96, flags: 7, sound: "ROAR", mistHeight: 100 });
  const wide = (id) => rec({ id, pts: [[500, 4000], [1500, 4000]], height: 350 });
  const builds = {
    shelf: { debug: true, falls: [shelf], scene: { ground: "shelf", water: "const", h: 50 }, droplets: STEPS },
    "shelf-pools": { falls: [shelf], scene: { ground: "shelf", water: "twoPools" }, droplets: STEPS },
    "shelf-pools-two": { falls: [shelf, { ...shelf, id: 2 }], scene: { ground: "shelf", water: "twoPools" }, mists: { sitFogVolumes: 61, waterfallMistPct: 80 } },
    "shelf-stripes": { falls: [{ ...shelf, roughFrom: 40 }], scene: { ground: "shelf", water: "stripes" }, droplets: STEPS.slice(0, 4) },
    "shelf-thick": { falls: [shelf], scene: { ground: "shelf", water: "const", h: 50 }, waterfallBulk: 400, wfDepthScale: 250 },
    "shelf-thin": { falls: [shelf], scene: { ground: "shelf", water: "const", h: 50 }, waterfallBulk: 0, wfDepthScale: 5000 },
    "shelf-quiet": { falls: [{ ...shelf, flags: 3 }], scene: { ground: "shelf", water: "const", h: 50 }, droplets: STEPS.slice(0, 3), dropletFlags: 2 },
    slope: { debug: true, falls: [rec({ pts: [[2000, 2000], [2010, 2000]], height: 200 })], scene: { ground: "slope", water: "dry" }, droplets: STEPS.slice(0, 3) },
    bent: { debug: true, falls: [rec({ pts: [[3000, 3000], [3020, 3000], [3030, 3000 - 17.3125]], height: 200 })], scene: { ground: "flat", water: "const", h: 10 } },
    refused: {
      falls: [fed, { ...fed, id: 2, height: 202 }, { ...fed, id: 3, source: 4 }], scene: { ground: "flat", water: "const", h: 10 },
      lakes: { lakes: [{ id: 1, height: 200 }] },
    },
    records: { falls: [okRec(1), okRec(1), okRec(2, { speed: 3 })], scene: { ground: "flat", water: "const", h: 10 } },
    budget: { falls: [...Array.from({ length: 40 }, (_, i) => wide(i + 1)), rec({ id: 41, pts: [[100, 4000], [104, 4000]], height: 350 })], scene: { ground: "cliff", water: "const", h: 100 } },
    shortened: { falls: [rec({ pts: [[500, 4000], [1500, 4000]], height: 4096 })], scene: { ground: "flat", water: "const", h: 1 } },
    channel: { debug: true, falls: [rec({ pts: [[1010, 1000], [1030, 1000]], height: 200, speed: 48 })], scene: { ground: "channel", water: "dry" }, droplets: STEPS.slice(0, 4) },
    ridge: { debug: true, falls: [rec({ pts: [[1000, 1000], [1040, 1000]], height: 200, speed: 48 })], scene: { ground: "ridge", water: "const", h: 40 } },
    terraces: { debug: true, falls: [rec({ pts: [[1000, 1000], [1030, 1000], [1060, 1010]], height: 210, speed: 300, flags: 6, sound: "FALLS" })], scene: { ground: "terraces", water: "below", h: 75 } },
    funnel: { debug: true, falls: [rec({ pts: [[990, 1000], [1050, 1000]], height: 220, speed: 64, mist: 0 })], scene: { ground: "funnel", water: "const", h: 60 } },
    "funnel-dry": { falls: [rec({ pts: [[990, 1000], [1050, 1000]], height: 220, speed: 20 })], scene: { ground: "funnel", water: "dry" } },
    "two-points-close": { falls: [rec({ pts: [[1000, 1000], [1000.5, 1000]], height: 200 })], scene: { ground: "shelf", water: "const", h: 50 } },
    "high-range": { falls: [rec({ pts: [[1000, 1000], [1020, 1000]], height: 5000 })], scene: { ground: "shelf", water: "const", h: 50 }, heightRange: { min: 1, max: 6000 } },
  };
  for (const [name, c] of Object.entries(builds)) W(`build--${name}`, c, (o) => buildScene(lib, o));

  // ---- Builds on height grids (fallGround, fallWater)
  const plateauFed = rec({ id: 5, pts: [[1000, 3200], [1100, 3200]], height: 300, source: 2, speed: 80, flags: 7, sound: "FALLS", mistDepth: 150 });
  const probes = [[1010, 3210, 0], [1010, 3210, 2], [1000, 2600, 2], [1700, 2600, 0], [100, 100, 0], [-50.5, 8192 + 3, 0], [3000.25, 3199.9, 1], [1680, 2600, 0]];
  const grids = {
    classic: { cells: 256, mode: "classic16", falls: [plateauFed, rec({ id: 6, pts: [[2000, 3240], [2016, 3220]], height: 330, speed: 40 }), rec({ id: 7, pts: [[8180, 3300], [6, 3300]], height: 320 })],
      lakeTable: [{ id: 1, height: 100 }, { id: 2, height: 300 }], lvlWaterFt: 20, droplets: STEPS.slice(0, 5) },
    "classic-no-lvl": { cells: 256, mode: "classic8", falls: [plateauFed], lakeTable: [{ id: 2, height: 300 }], lvlWaterFt: 1 / 512 },
    fine: { cells: 256, mode: "fine", fine: true, falls: [plateauFed, rec({ id: 6, pts: [[2000, 3240], [2016, 3220]], height: 330, speed: 40 })],
      lakeTable: [{ id: 1, height: 100 }, { id: 2, height: 300 }], lvlWaterFt: null },
    v6: { cells: 512, mode: "classic16", h128: true, base: 1000, falls: [{ ...plateauFed, height: 2300 }, rec({ id: 8, pts: [[16380, 3300], [10, 3300]], height: 2320 })],
      lakeTable: [{ id: 1, height: 2100 }, { id: 2, height: 2300 }], lvlWaterFt: 1010, heightRange: lib.fallHeightRange(2, { step: 32, base: 1000 }) },
    "h128-fine": { cells: 256, mode: "spline", fine: true, h128: true, base: 1000, falls: [{ ...plateauFed, height: 2300 }],
      lakeTable: [{ id: 1, height: 2100 }, { id: 2, height: 2300 }], lvlWaterFt: null, heightRange: lib.fallHeightRange(1, { step: 32, base: 1000, si3: true }) },
  };
  for (const [name, c] of Object.entries(grids)) {
    const g = gridCase(lib, c);
    const options = { ...c, name, probes, layout: g.layout };
    ctx.synthetic(`grid--${name}`, g.bytes, () => gridRun(lib, g, options), options);
  }

  // ---- Ground and water by hand
  W("ground--points", { corners: [[1, 256], [0, 129]], fine: [[1, 1280], [1024 * 3 + 7, 4000]] }, (c) => {
    const coarse = new Uint16Array(65536), c16 = new Uint16Array(65536), fine = new Uint16Array(1024 * 1024);
    coarse[c.corners[0][0]] = c.corners[0][1]; c16[c.corners[1][0]] = c.corners[1][1];
    for (const [i, v] of c.fine) fine[i] = v;
    const g = lib.fallGround({ mode: "classic8", coarse, fine: null });
    const g16 = lib.fallGround({ mode: "classic16", coarse: c16, fine: null });
    const gf = lib.fallGround({ mode: "fine", coarse: new Uint16Array(65536), fine });
    const xs = [[0, 0], [32, 0], [16, 0], [3, 0], [1.01, 0], [-16, 0], [8192 - 16, 0], [16 + 8192, 0], [16, 8], [8, 16], [40, 0], [8, 0], [4, 0], [60, 30], [-1e-9, 5]];
    return { g: xs.map(([x, z]) => g(x, z)), g16: xs.map(([x, z]) => g16(x, z)), gf: xs.map(([x, z]) => gf(x, z)),
      direct: lib.fallTerrainHeight(Int32Array.from(fine, (v) => v >> 1), 1024, 4, 0), h128: lib.fallTerrainHeight(Int32Array.from([0, 256, 0, 0]), 2, 1, 1, 2) };
  });
  W("ground--bad", { cells: 512 }, (c) => lib.fallGround({ mode: "classic16", coarse: new Uint16Array(65536), fine: null }, { cells: c.cells }));
  W("ground--no-fine", {}, () => lib.fallGround({ mode: "spline", coarse: new Uint16Array(65536), fine: null }));
  W("water--points", {}, () => {
    const map = new Uint8Array(65536);
    map[3 * 256 + 2] = 1; map[3 * 256 + 3] = 7;
    const wtr = { lakes: [{ id: 1, height: 300 }, { id: 0, height: 5 }, { id: 256, height: 5 }, { id: 2.5, height: 9 }], tileMap: map };
    const w = lib.fallWater(wtr, 20);
    const pts = [[70, 100, 0], [70, 100, 1], [10, 10, 1], [110, 100, 0], [70 - 8192, 100 + 8192, 0], [10, 10, 0]];
    return { w: pts.map(([x, z, s]) => w(x, z, s)), low: lib.fallWater(wtr, 1 / 512)(10, 10, 0), edge: lib.fallWater(wtr, 1 / 256)(10, 10, 0), none: lib.fallWater(null, null)(70, 100, 0),
      noMap: lib.fallWater({ lakes: [{ id: 1, height: 3 }] }, 7)(70, 100, 1), short: lib.fallWater({ lakes: [{ id: 1, height: 3 }], tileMap: map.subarray(0, 50) }, 7)(70, 100, 0) };
  });

  // ---- Small functions
  W("misc--values", {}, () => {
    const slabBase = { v0: 6, vE: 6, air: 1, drop: 50, s: 10, lEnd: 100, a: 5, b: 5, columns: 21 };
    const slabs = [{}, { air: 0, vE: 3 }, { air: 0, vE: 60 }, { air: 0.5 }, { v0: 16, vE: 16, drop: 200 }, { a: 1, b: 3 }, { a: 0, b: 6 }, { s: 0.5 }, { s: 99 }, { columns: 2 },
      { air: 0, k: 2 }, { ds: 2 }, { air: 0, vE: 60, bulk: 3 }, { bulk: 3 }, { vE: 0 }, { vE: 0, v0: 0 }, { a: 0, b: 0 }, { ds: -1, bulk: 0 }, { air: 2, drop: -5 }];
    const cb = (rows, air) => lib.fallCountBack(rows, rows.map((n, c) => { const a = new Uint8Array(n); for (const [cc, r] of air) if (cc === c) a[r] = 1; return a; }));
    const looks = [];
    for (const waterRealism of [false, true]) for (const enhancedWater of [false, true]) for (const weather of [0, 5]) for (const flags of [0, 1]) for (const gpu of [0, 1, 4, 5]) {
      looks.push(lib.fallLook({ waterRealism, enhancedWater, weather, flags, gpu }));
    }
    const hashes = [0, 1, 0x9e3779b1, 0xffffffff, 123456789].map((h) => [lib.fallDropletHash(h), lib.fallSprayHash(h)]);
    return {
      slabs: slabs.map((o) => lib.fallSlabThickness({ ...slabBase, ...o })),
      countBack: [cb([3, 3, 3], []), cb([3, 3, 3], [[1, 1]]), cb([3, 3], [[1, 1]]), cb([2, 4, 2], [[1, 3]]), cb([5, 2, 4, 1], [[0, 4], [2, 3], [3, 0]])],
      ribbons: [[1, 2], [10, 2], [2, 8], [0.5, 3], [0, 2]].map(([w, s]) => lib.fallRibbonWidth(w, s)),
      ranges: [lib.fallHeightRange(1), lib.fallHeightRange(1, { si3: true }), lib.fallHeightRange(2), lib.fallHeightRange(2, { step: 1, base: -300 }), lib.fallHeightRange(0, { step: 64, base: 10, si3: true })],
      fits: [0, 1, 4096, 4097, 9000, 21, -599].map((h) => [lib.fallHeightFits(h, lib.fallHeightRange(1, { step: 64, base: 10, si3: true })), lib.fallHeightFits(h, lib.fallHeightRange(2, { step: 1, base: -300 }))]),
      looks,
      ripple: [0, 0.24, 0.25, 1, 3.4, 3.5, 100, -0.1, -3.6].map((s) => lib.fallRippleFrame(s)),
      textures: ["", "WATER", "WATER.RAW", "A.B.C", "falls"].map((s) => lib.fallTextureName(s)),
      gains: [[1, 1, 0], [1, 1, 250], [0.5, 2, 999], [1, 1, 1000], [1, 1, -4], [2, 1.5, 10, 100]].map(([v, h, d, r]) => lib.fallSoundGain(v, h, d, r)),
      slots: [[0, 0], [63, 0], [63, 1], [10, 54], [64, 0]].map(([a, b]) => lib.fallMistSlotFree(a, b)),
      hashes,
    };
  });
}

export function games(ctx) {
  const { lib } = ctx;
  for (const e of ctx.entries(/\.WFL$/i)) {
    const stem = e.entry.replace(/^.*\\/, "").replace(/\.WFL$/i, "");
    const find = (name) => lib.findPodEntry(e.archive, name);
    const read = (name) => { const x = find(name); return x ? lib.readPodEntry(e.podBytes, x) : null; };
    const txvBytes = read(`DATA\\${stem}.TXV`);
    const txv = txvBytes ? lib.parseTxv(txvBytes) : [];
    const info = lib.readTxvInfo(txv);
    let v6 = {};
    try { v6 = lib.readTxvV6(txv); } catch { /* not a version 6 track */ }
    const cells = v6.worldCells ?? 256;
    const options = { stem, cells, terrainGrid: info.terrainGrid ?? null, wtr: `WORLD\\${stem}.WTR`, lvl: `LEVELS\\${stem}.LVL` };
    if (v6.terrainHeightMap) Object.assign(options, { heights: v6.terrainHeightMap, v6: { step: v6.terrainHeightStep ?? 128, base: v6.terrainHeightBase ?? 0 } });
    else options.heights = `DATA\\${stem}.RAW`;
    ctx.fixture(e, "falls-track", () => {
      const file = lib.readFallFile(e.bytes, { cells });
      let heights;
      if (options.v6) {
        const h = lib.decodeMtm2V6Heights(read(options.heights), { name: options.heights, cells, step: options.v6.step, base: options.v6.base, terrainGrid: options.terrainGrid });
        const h128 = (s) => lib.mtm2V6HeightsH128(s, h.step, h.base);
        heights = { mode: h.fine ? (h.mode === "fine" ? "fine" : "spline") : "classic16", coarse: h128(h.coarse), fine: h.fine ? h128(h.fine) : null, h128: true };
      } else {
        heights = lib.decodeMtm2Heights(read(options.heights), options.terrainGrid);
      }
      const wtrBytes = read(options.wtr), lvlBytes = read(options.lvl);
      const wtr = wtrBytes ? lib.parseWtr(wtrBytes, { cells }) : null;
      const lvl = lvlBytes ? lib.parseMtmLvl(lvlBytes) : null;
      const lakes = { lakes: (wtr?.lakes ?? []).map((k) => ({ id: k.id, height: k.height })), tileMap: wtr?.tileMap ?? null, cells };
      const lvlWaterFt = lvl?.waterHeight == null ? null : lvl.waterHeight * 0.5;
      const ground = lib.fallGround(heights, { cells, h128: !!heights.h128 });
      const water = lib.fallWater(lakes, lvlWaterFt);
      const heightRange = lib.fallHeightRange(file.major, options.v6 ? { ...options.v6, si3: true } : {});
      const meshes = lib.buildFallMeshes(file.falls, { ...lakes, heightRange, ground, water });
      return { file, lvlWaterFt, ...report(lib, meshes, file.falls, { droplets: STEPS.slice(0, 6) }, (f) => lib.fallDebugColumns(f, 8, { ground, water, cells })) };
    }, options);
  }
}
