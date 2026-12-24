/*
  The track script and terrain core (src/mtm/sit.ts, heights.ts, txv.ts, srf.ts, src/terrain/height.ts, spline.ts,
  src/texture/png.ts, inflate.ts).

  Synthetic: hand-written scripts and records, zlib streams and PNGs made here, edge cases of every function. Each
  synthetic case is its own kind, named "<area>.<case>"; rust/crates/openphotex/tests/level_fixtures.rs dispatches
  on the part before the first dot.

  Games: every .SIT/.SI2/.SI3, .LVL, .TEX, .TTY, .TXV and .SRF in every archive under GAMES and in the converters'
  output PODs (~/dev/<name>conversion/out/*.POD, recorded by absolute path), every MTM2-family height file a .LVL
  names (with its .TXV terrainGrid), every CP4 height PNG and version 6 terrainHeightMap, every PNG (sampled past
  20,000), and height samples of every level's terrain.
*/
import { readdirSync, readFileSync, statSync, existsSync } from "node:fs";
import { join, relative } from "node:path";
import { deflateSync, deflateRawSync, constants as Z } from "node:zlib";

export const kinds = ["mtm-sit", "mtm-lvl", "tex-list", "tty", "txv", "srf", "mtm2-heights", "mtm2-height-png", "mtm2-v6-heights", "png", "height-sample"];

const DEV = join(process.env.HOME ?? "", "dev");
const MAX_PER_KIND = 20000;

/** A result or the error a call threw, as the Rust side builds it. */
function attempt(fn) {
  try {
    return { ok: fn() };
  } catch (e) {
    return { error: String(e?.code ?? e?.name ?? e), message: String(e?.message ?? e) };
  }
}

/** A deterministic generator (LCG), so every run writes the same synthetic inputs. */
function rng(seed) {
  let s = seed >>> 0;
  return () => ((s = (Math.imul(s, 1664525) + 1013904223) >>> 0) / 4294967296);
}

/** A number for JSON options: NaN and the infinities as strings (JSON would write null). */
const num = (v) => (Number.isFinite(v) ? v : String(v));
const text = (s) => Uint8Array.from(s, (c) => c.charCodeAt(0) & 0xff);
const titleOf = (name) => name.replace(/^.*[\\/]/, "");
const stemOf = (name) => titleOf(name).replace(/\.[^.]*$/, "");

/* ---------- runners: the same calls the Rust test makes ---------- */

function sitRun(lib, bytes, options) {
  const sit = lib.parseMtmSit(bytes, options.title, { worldFt: options.worldFt });
  return {
    sit,
    fogLines: sit.boxes.filter((b) => b.fog).map((b) => lib.formatSitFogLine(b.fog)),
    trackTypeName: lib.sitTrackTypeName(sit.trackTypeCode ?? 0, sit.origin),
    extension: lib.mtm2SituationExtension(options.title),
    v6: lib.isMtm2V6Situation(options.title),
  };
}

const TXV_SET = [["terrainGrid", "spline"], ["NEWKEY", 1.5], ["tool", null], ["10", "ten"], ["2", 2e21], ["Tool", "again"]];

function txvRun(lib, bytes) {
  const lines = lib.parseTxv(bytes);
  return {
    lines,
    engine: lib.parseTxvAsEngine(bytes),
    info: lib.readTxvInfo(lines),
    v6: attempt(() => lib.readTxvV6(lines)),
    usesV6: lib.txvUsesV6Keys(lines),
    ambience: lib.readTxvAmbience(lines),
    written: lib.writeTxv(lines),
    writtenSi3: attempt(() => lib.writeTxv(lines, { situation: "WORLD\\X.SI3" })),
    writtenSi2: attempt(() => lib.writeTxv(lines, { situation: "x.si2" })),
    set: lib.setTxvValues(lines, Object.fromEntries(TXV_SET)),
  };
}

function srfLookups(srf) {
  const names = [];
  for (const n of Object.keys(srf.materials)) names.push(n, n.toUpperCase(), `${n}.RAW`, `${n.slice(0, 15)}XYZ`, `.${n}`);
  names.push("UNLISTED.RAW", "");
  return names;
}

function srfRun(lib, bytes) {
  const srf = lib.parseSrf(bytes);
  const textures = srfLookups(srf);
  return {
    srf,
    textures,
    types: textures.map((t) => lib.srfTypeOf(srf, t)),
    codes: lib.SRF_TYPES.map((t) => lib.srfTypeCode(t)),
  };
}

/** A slice of a height grid, for the float conversions (the grids themselves are hashed). */
const middle = (v) => v.subarray(Math.max(0, (v.length >> 1) - 512), Math.min(v.length, (v.length >> 1) + 512));

function heightsRun(lib, bytes, options) {
  const h = lib.decodeMtm2Heights(bytes, options.terrainGrid);
  const grid = h.fine ?? h.coarse;
  return { heights: h, engineFt: lib.mtm2EngineHeightsFt(middle(grid)), feet: lib.mtm2HeightsToFeet(middle(grid)) };
}

function heightPngRun(lib, bytes, options) {
  const h = lib.decodeMtm2HeightPng(bytes, options.terrainGrid);
  return { heights: h, engineFt: lib.mtm2EngineHeightsFt(middle(h.fine ?? h.coarse)) };
}

function v6Run(lib, bytes, options) {
  const h = lib.decodeMtm2V6Heights(bytes, options);
  return {
    heights: h,
    h128: lib.mtm2V6HeightsH128(h.coarse, h.step, h.base),
    ft: lib.mtm2V6HeightsFt(middle(h.fine ?? h.coarse), h.step, h.base),
  };
}

function samplePoints(seed, size) {
  const r = rng(seed);
  const points = [];
  for (let i = 0; i < 48; i++) points.push([r() * (size + 4) - 2, r() * (size + 4) - 2]);
  points.push([0, 0], [size - 1, size - 1], [3.5, 7.25], [-1, 2], [size + 3, 1.5]);
  return points;
}

function heightSampleRun(lib, raw, options) {
  const { grid, points } = options;
  return {
    cells: points.map(([x, z]) => lib.heightAtCell(grid, raw, Math.floor(x), Math.floor(z))),
    fixed: points.map(([x, z]) => lib.heightAtPoint(grid, raw, x, z, "fixed")),
    checkerboard: points.map(([x, z]) => lib.heightAtPoint(grid, raw, x, z, "checkerboard")),
  };
}

/* ---------- a PNG writer for the synthetic images ---------- */

function chunk(lib, type, data) {
  const out = new Uint8Array(12 + data.length);
  const dv = new DataView(out.buffer);
  dv.setUint32(0, data.length);
  out.set(text(type), 4);
  out.set(data, 8);
  dv.setUint32(8 + data.length, lib.crc32(out.subarray(4, 8 + data.length)) >>> 0);
  return out;
}

function concat(parts) {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}

const SIG = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);

function ihdr(width, height, depth, colorType, interlace = 0) {
  const d = new Uint8Array(13);
  const dv = new DataView(d.buffer);
  dv.setUint32(0, width); dv.setUint32(4, height);
  d[8] = depth; d[9] = colorType; d[12] = interlace;
  return d;
}

/** Rows of random bytes (`stride` a row), each filtered with a filter from `filters` (cycled). */
function filteredRows(r, stride, height, bpp, filters, max = 256) {
  const raw = [];
  const image = [];
  for (let y = 0; y < height; y++) image.push(Uint8Array.from({ length: stride }, () => Math.floor(r() * max)));
  for (let y = 0; y < height; y++) {
    const f = filters[y % filters.length];
    const cur = image[y], prev = y ? image[y - 1] : new Uint8Array(stride);
    raw.push(f);
    for (let i = 0; i < stride; i++) {
      const a = i >= bpp ? cur[i - bpp] : 0, b = prev[i], c = i >= bpp ? prev[i - bpp] : 0;
      const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
      const pred = [0, a, b, (a + b) >> 1, pa <= pb && pa <= pc ? a : pb <= pc ? b : c][f];
      raw.push((cur[i] - pred) & 255);
    }
  }
  return Uint8Array.from(raw);
}

function makePng(lib, { width, height, depth, colorType, seed = 1, filters = [0, 1, 2, 3, 4], plte = null, trns = null, extra = [], level = 6, maxSample = 256 }) {
  const channels = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 }[colorType] ?? 1;
  const packed = depth < 8;
  const bpp = packed ? 1 : channels * (depth / 8);
  const stride = packed ? Math.ceil((width * depth) / 8) : width * bpp;
  const raw = filteredRows(rng(seed), stride, height, bpp, filters, maxSample);
  const parts = [SIG, chunk(lib, "IHDR", ihdr(width, height, depth, colorType))];
  if (plte) parts.push(chunk(lib, "PLTE", plte));
  if (trns) parts.push(chunk(lib, "tRNS", trns));
  for (const e of extra) parts.push(chunk(lib, e[0], e[1]));
  const z = deflateSync(raw, { level });
  // Two IDAT chunks, to check they are joined.
  const half = z.length >> 1;
  parts.push(chunk(lib, "IDAT", z.subarray(0, half)), chunk(lib, "IDAT", z.subarray(half)), chunk(lib, "IEND", new Uint8Array(0)));
  return concat(parts);
}

/** A grey PNG of exact u16 (or u8) samples, filter 0. */
function greyPng(lib, side, depth, samples, colorType = 0) {
  const channels = colorType === 4 ? 2 : 1;
  const bytes = depth / 8;
  const stride = side * channels * bytes;
  const raw = new Uint8Array((stride + 1) * side);
  for (let y = 0; y < side; y++) {
    const row = y * (stride + 1);
    for (let x = 0; x < side; x++) {
      const v = samples[y * side + x];
      const o = row + 1 + x * channels * bytes;
      if (bytes === 2) { raw[o] = v >> 8; raw[o + 1] = v & 255; } else raw[o] = v;
      if (channels === 2) raw[o + bytes] = 255;
    }
  }
  return concat([SIG, chunk(lib, "IHDR", ihdr(side, side, depth, colorType)), chunk(lib, "IDAT", deflateSync(raw)), chunk(lib, "IEND", new Uint8Array(0))]);
}

function u16Raw(samples) {
  const out = new Uint8Array(samples.length * 2);
  for (let i = 0; i < samples.length; i++) { out[2 * i] = samples[i] & 255; out[2 * i + 1] = samples[i] >> 8; }
  return out;
}

function smoothGrid(seed, side, amplitude = 20000, base = 30000, noise = 300) {
  const r = rng(seed);
  const a = r() * 6, b = r() * 6;
  return Uint16Array.from({ length: side * side }, (_, i) => {
    const x = i % side, z = Math.floor(i / side);
    const v = base + amplitude * Math.sin((x / side) * 6.283 * 3 + a) * Math.cos((z / side) * 6.283 * 2 + b) + (r() - 0.5) * noise;
    return Math.max(0, Math.min(65535, Math.round(v)));
  });
}

/* ---------- synthetic ---------- */

const SIT_HEADER = [
  "LEVELS\\TEST.LVL", "!Race Track Name", "  Test Track  ", "Race Track Locale", "Nowhere", "Track Logo .BMP file", "  ",
  "Track Map .BMP file", "map.bmp", "Track Description .TXT file", "desc.txt", "Track Announcer .WAV file", "ann.wav",
  "Track Fly-By .AVI file", "12.5", "Track Race Type", "1", "@Redbook Audio Track", " 7x", "Track Longtitude, Latitude", " 1, 2 ",
  "$racetime, raceStartTime, dragDebugTimer", "1.5,2.5,abc", "viewmode,spotd,spotp,spoth,zoom", "0,1,2,3,4",
  "controlflag, autoShift, autoStage, bothStaged, bothStagedPrev", "1,1,0,0,0", "stageComFlag, bonusLapFlag", "0,0",
];

function sitBox(fields) {
  return ["********************", ...fields];
}

const SIT_FULL = [
  ...SIT_HEADER,
  "!ambient sound,track length,weather mask", "3, 12000.5 ,511",
  "*** Ramps ***", "2",
  ...sitBox(["ipos", "-10.5, 20, 30.25", "theta,phi,psi", "1,2,3", "model", "models\\ramp.bin", "length,width,height", "10.5,20.5,-3.5", "mass", "abc"]),
  ...sitBox(["ipos", "100,0.5,-100", "theta,phi,psi", "0x10,+5e2x,Infinity", "length,width,height", "1e400,2,3", "p,q,r", "0,0,0", "Mramp front,centre,rear", "150, -4x"]),
  "*** Boxes ***", "6",
  ...sitBox(["ipos", "1,2,3", "!type,flags", "6,3", "model", "MODELS\\CHECK.BIN", "@sound effect entries", "NULL.WAV", " crash.wav "]),
  ...sitBox(["ipos", "4,5,6", "!type,flags", "12", "Llight rad,hgt,r,g,b,glow,glowRad,coneLen,coneRim,coneBase,bright,aimOff,allWx", "5000,9,0.5,x,1,2.7,6,125,10,3.5,2.13,0,1,99", "priority", "2"]),
  ...sitBox(["ipos", "7,8,9", "!type,flags", "14,0", "Ffog w,l,h,base,vis,r,g,b,half,edge,top,maxOp,wmask,round,wisp,wsize,wspd,bot", "100,200,-5,-20000,0,0.5,2,0.3,8,20,5,1,0x1ff,1,0.5,0,3,7"]),
  ...sitBox(["ipos", "1,1,1", "!type,flags", "6", "bvel", "1,2", "p,q,r", "0.1,0.2,0.3"]),
  ...sitBox(["ipos", "2,2,2", "!type,flags", "14"]),
  ...sitBox(["ipos", "3,3,3", "!type,flags", "12", "Llight rad,hgt"]),
  "*** Top Crush ***", "3",
  "********************", "ipos", "10,0,10", "ipos2", "-12,1,-12", "theta,phi,psi", "0,90,0", "modelName", "MODELS\\CAR.BIN", "cabModelName", "null.bin", "mass", "1500", "bvel", "0,0,0", "p,q,r", "0,0,0",
  "********************", "ipos", "20,0,20", "theta,phi,psi", "0,45,0", "length,width,height", "10,5,4", "length2,width2,height2", "8,4,3", "mass", "900x", "bvel", "1,2,3", "p,q,r", "4,5,6",
  "********************", "theta,phi,psi", "1,1,1",
  "*** Course ***", "c1Count,course_direction", "2,1",
  "********************", "ctype,cspeed_type", "1", "cstart", "-5,1,5", "cend", "10,2,-10", "cdec_point,cspeed,lastentry", "0.5,30", "&cSpeedLimit,cTrackWidth", "45",
  "********************", "ctype,cspeed_type", "1,2", "cstart", "1,1,1", "cend", "2,2,2",
  "@*********** Extended Course Definitions *************", "7",
  "[Course 1]", "1,0", "********************", "cstart", "3,3,3", "cend", "4,4,4", "&cSpeedLimit,cTrackWidth", "10,20",
  "[Course 2]", "0,1",
  "[Course 3]", "1,1", "********************", "cstart", "5,5,5",
  "*** Cylinders ***", "2", "a", "b",
  "*** Stadium ***", "!stadiumFlag,x,z,sx,sz,stadiumModelName", "1,10,20,4,5,models\\arena.bin",
  "*** Backdrop ***", "backdropType,backdropCount", "2,3", "names", "MODELS\\B1.BIN", "", "MODELS\\B3.BIN",
  "*** Your Truck (Not used anymore) ***", "truckFile", "PLAYER.TRK", "ipos", "1,2,3",
  "*** Vehicles ***", "2",
  "*********************************************", "truckFile", " RAM.TRK ", "ipos", "-1,2,-3", "theta,phi,psi", "0,0,180", "!ap.courseToFollow", "2",
  "bvel", "1,2,3", "p,q,r", "4,5", "faxle.angle", "1,2", "raxle.angle", "3", "xm.gear", "2", "ap.autopilot", "1,5", "@damageCode", "-1",
  "^segments", "1,2,3,4,5,6", "totalracetime", "100.5,20.25", "***Lap time***", "30.5", "*****Checkpoint times*****", "1", "2", "3",
  "***Lap time***", "31",
  "*********************************************", "truckFile", "OTHER.TRK", "ipos", "5,5,5",
];

export function synthetic(ctx) {
  const { lib } = ctx;
  const sitCases = {
    full: [SIT_FULL.join("\r\n"), "WORLD\\TEST.SIT", 8192],
    "full-si3": [SIT_FULL.join("\n"), "world\\test.si3", 16384],
    "cr-only": [SIT_FULL.join("\r"), "TEST.SI2", 8192],
    "count-mismatch": [[...SIT_HEADER, "*** Boxes ***", "4", ...sitBox(["ipos", "1,2,3"]), "*** Course ***", "x", "0,0"].join("\n"), "T.SIT", 8192],
    cpr: [["LEVELS\\CPR.LVL", "^currentPitStop", "Track Race Type", "5", "*** Stadium ***", "stadiumFlag,stadiumModelName", "1,arena.bin", "*** Backdrop ***", "x", "2"].join("\n"), "CPR.SIT", 8192],
    mtm2marker: [["LEVELS\\A.LVL", " !stadiumFlag,x,z,sx,sz,stadiumModelName ", "Track Race Type", "abc", "Track Fly-By .AVI file", "Sonic", "*** Stadium ***", "!stadiumFlag", "0,1,2"].join("\n"), "A.SIT", 8192],
    empty: ["", "", 8192],
    "one-line": ["just one", "X.SI3", 8192],
    latin: [text("LEVELS\\\xe9t\x80.LVL\n!Race Track Name\n\x9f\xff caf\xe9\n*** Boxes ***\n1\n********\nmodel\n\xe0.bin\n"), "Y.SIT", 8192],
    stadium: [["L", "*** Stadium ***", "!stadiumFlag,x,z,sx,sz,stadiumModelName", "1,2,3,4,5", "*** Backdrop ***", "t", "1,99", "n", "***", "x"].join("\n"), "Z.SIT", 8192],
    "box-tail": [["L", "*** Boxes ***", "1", "********", "!type,flags", "12", "Llight", "*** Course ***", "c", "1", "********", "cstart"].join("\n"), "Z.SIT", 8192],
  };
  for (const [name, [input, title, worldFt]] of Object.entries(sitCases)) {
    const bytes = typeof input === "string" ? text(input) : input;
    ctx.synthetic(`sit.${name}`, bytes, () => sitRun(lib, bytes, { title, worldFt }), { title, worldFt });
  }

  const lightFog = [
    null, "", "1,2,3", "5000,9,0.5,x,1,2.7,6,125,10,3.5,2.13,0,1,99", "-5,  7e1 ,1,1,1,-2.5,1,1,1,1,0.124,1,-3.9",
    "0,0,0,0,0,0,0,0,0,0,0,0,0x1ff,0,0,0,0,0", "1e6,-1,Infinity,-Infinity,NaN,2,-2,0.5,1e9,-1,3,1.5,-7.8,2,-1,0.5,1e7,4",
    "0.0078125,0.0000005,123456.789,1e-7,-1e-7,0.5,0.5,0.5,0.123456789,100000,99999.9999999,0.25,511,0.5,0.5,1.5,2.5,-0.0000004",
    " 12 , 34 ", ",,,,,,,,,,,,,,,,,,,",
  ];
  ctx.synthetic("sit-misc.light-fog", null, () => lightFog.map((l) => {
    const fog = lib.parseSitFog(l);
    return { light: lib.parseSitLight(l), fog, fogLine: lib.formatSitFogLine(fog) };
  }), { lines: lightFog });

  const triplets = ["1,2,3", "-1,-2,-3", " 4.5 , x , -0 ", "1,2", "", "1e3,2e-3,3e400", "-8192,0,-0.5", " +7 ,\t8\t, 9abc", "1,2,3,4"];
  const titles = ["A.SIT", "a.si2", "B.SI3", "C.SI4", "D.sit.bak", "", "WORLD\\E.Si3", "F.SIT ", ".SI3"];
  ctx.synthetic("sit-misc.helpers", null, () => ({
    feet: triplets.map((t) => lib.sitFeetTriplet(t)),
    feetV6: triplets.map((t) => lib.sitFeetTriplet(t, 16384)),
    world: triplets.map((t) => lib.sitWorldTriplet(t)),
    origins: titles.map((t) => lib.detectSitOrigin(["*** VARLOW ***"], t)),
    extensions: titles.map((t) => lib.mtm2SituationExtension(t)),
    v6: titles.map((t) => lib.isMtm2V6Situation(t)),
    typeNames: [-1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 1.5].flatMap((c) => ["MTM1", "MTM2", "CPR"].map((o) => lib.sitTrackTypeName(c, o))),
  }), { triplets, titles });

  const lvlCases = {
    full: ["0", "DATA\\T.TXT", "data\\t.raw", "T.CLR", "T.ACT", "T.TEX", "Z.RAW", "T.PUP", "T.ANI", "T.TDF", "art\\sky.raw", "SKY.ACT", "T.DEF", "T.NAV", "MUSIC.MP3", "FOG\\T.FOG", "T.LTE", "1,2,3", "40", "4, x ,6", "200", "7", "!waterHeight", " 33 "],
    short: ["a", "b", "c", "d", "e"],
    six: ["4x", "", "", "", "", ""],
    nullsky: ["0", "", "", "", "", "", "", "", "", "", "NULLSKY.RAW", "", "", "", "", "", "", "1,2"],
    actsky: ["0", "", "", "", "", "", "", "", "", "", "SKY.ACT"],
  };
  for (const [name, lines] of Object.entries(lvlCases)) {
    const bytes = text(lines.join("\r\n"));
    ctx.synthetic(`lvl.${name}`, bytes, () => lib.parseMtmLvl(bytes));
  }
  const texCases = { basic: "3\r\n a.raw \r\n\r\nB.RAW\r\nc\\d.raw\r\nextra", bad: "x\nA", short: "5\nA\nB", empty: "", neg: "-2\nA" };
  for (const [name, s] of Object.entries(texCases)) {
    const bytes = text(s);
    ctx.synthetic(`tex.${name}`, bytes, () => lib.parseTexList(bytes));
  }
  const ttyCases = { basic: "4\nGRASS.RAW,601\nroad.raw , 105\nNOCOMMA\nneg.raw,-150\nx,y", ss: "1\nstra\xdfe.raw,1299", empty: "" };
  for (const [name, s] of Object.entries(ttyCases)) {
    const bytes = text(s);
    ctx.synthetic(`tty.${name}`, bytes, () => lib.parseTty(bytes));
  }

  const txvCases = {
    classic: "# MTM2 track version record - written by Traxx\r\nformatVersion=1\r\ntool=Traxx\r\ntoolVersion=1.6.5\r\nbuilt=2026-09-26\r\nlegacyFallback=0\r\nhdTextures=1\r\n\x1a",
    v6: "formatVersion=6\nworldCells=512\nterrainHeightMap=DATA\\X_H.PNG\nterrainHeightStep=64\nterrainHeightBase=17\nterrainGrid=Spline\n",
    "v6-newer": "formatVersion=+7\nterrainGrid=wavy\nterrainHeightStep=32\n",
    "v6-bad-number": "formatVersion=6.0\n",
    "v6-low": "formatVersion=5\n",
    "v6-missing": "tool=x\n",
    "v6-cells": "formatVersion=6\nworldCells=300\n",
    "v6-step": "formatVersion=6\nterrainHeightStep=3\n",
    "v6-base": "formatVersion=6\nterrainHeightBase=-1\n",
    "v6-map": "formatVersion=6\nterrainHeightMap=heights.bmp\n",
    "v6-empty-map": "formatVersion=6\nterrainHeightMap=\n",
    "v6-512": "formatVersion=6\nworldCells=512\n",
    "v6-huge": "formatVersion=99999999999999999999999\n",
    "v6-neg0": "formatVersion=-0\n",
    repeated: "TOOL=a\ntool=b\nraceRules=DRAG\nuiSmall=\nlogo= L.BMP \nvegetation=x\nfogVolumes=12abc\nterrainGrid= FINE \n#comment=1\n= value\nkey=\n",
    ambience: "skyTopColor=255, 300 ,-5\nskyBottomColor=1 2\nskyHorizon=0\nskyImage= ART\\S.PNG \nfogColor=0x10,1e1,  7.5\nfogStartFt= \nfogEndFt=-5\nlightTint=1,2,3\n",
    "ambience-fog-only": "fogColor=1,2,3\nlightTint=0,0,0\nskyHorizon=abc\n",
    "ambience-tint": "lightTint=8 1e-1 Infinity\n",
    "ambience-tint2": "lightTint=4,2,0\nfogStartFt=2e6\n",
    long: `tool=${"x".repeat(300)}\nformatVersion=6\nnote=${"y".repeat(250)}\n`,
    astral: "name=\u{1F600}€\n",
  };
  for (const [name, s] of Object.entries(txvCases)) {
    const bytes = name === "astral" ? null : text(s);
    ctx.synthetic(`txv.${name}`, bytes, () => (bytes ? txvRun(lib, bytes) : (() => {
      const lines = lib.parseTxv(s);
      return { lines, written: lib.writeTxv(lines), engine: lib.parseTxvAsEngine(s) };
    })()), bytes ? null : { text: s });
  }
  const big = text(`formatVersion=1\n${"#".repeat(70000)}\n`);
  ctx.synthetic("txv.oversize", big, () => txvRun(lib, big));
  const setCases = [
    [["b", "1"], ["a", 2], ["10", "x"], ["1", "y"], ["01", "z"], ["B", null], ["4294967295", "max"], ["4294967294", "idx"]],
    [["formatVersion", 0.1], ["formatversion", 1e-7], ["new", -0], ["n2", 1e21], ["n3", 123456789.125]],
  ];
  const setLines = lib.parseTxv(text("formatVersion=1\n# keep\nb=old\nB=dup\na=old\n10=t\n"));
  ctx.synthetic("txv-set.cases", null, () => setCases.map((values) => lib.setTxvValues(setLines, Object.fromEntries(values))), { lines: setLines, cases: setCases });
  const situations = ["X.SI3", "x.sit", "A.B.SI2", "noext", "a.si3\nb.sit", "line\nx.si3", ".SI3", "x.ı", "C.SI4"];
  const v6Lines = lib.parseTxv(text(txvCases.v6));
  const classicLines = lib.parseTxv(text(txvCases.classic));
  ctx.synthetic("txv-write.situations", null, () => ({
    v6: situations.map((s) => attempt(() => lib.writeTxv(v6Lines, { situation: s }))),
    classic: situations.map((s) => attempt(() => lib.writeTxv(classicLines, { situation: s }))),
  }), { situations, v6: v6Lines, classic: classicLines });

  const srfCases = {
    basic: "; comment\r\n# also\r\nROAD.RAW = cement\r\ngrass=GRASS\r\n* = dirt\r\nnoequals\r\n= sand\r\nx=\r\nlake=water\r\npond=Water2\r\nbad=lava\r\nroad.raw=metal\r\nverylongtexturename01=ice\r\n",
    proto: "__proto__=wood\nconstructor=rocks\nx=constructor\ny=__proto__\nz=tostring\n",
    nul: "a=mud\n\0b=snow\n",
    many: Array.from({ length: 70 }, (_, i) => `t${i}=gravel`).join("\n"),
    "10": "10=sand\n2=snow\nA=ice\n",
  };
  for (const [name, s] of Object.entries(srfCases)) {
    const bytes = text(s);
    ctx.synthetic(`srf.${name}`, bytes, () => srfRun(lib, bytes));
  }

  // inflate: zlib streams of several kinds of data at several settings, and damaged ones.
  const r = rng(7);
  const random = Uint8Array.from({ length: 5000 }, () => Math.floor(r() * 256));
  const repetitive = Uint8Array.from({ length: 70000 }, (_, i) => (i % 37) ^ ((i >> 9) & 3));
  const textish = text("the quick brown fox jumps over the lazy dog ".repeat(300));
  const streams = {
    "empty-6": deflateSync(new Uint8Array(0)),
    "random-0": deflateSync(random, { level: 0 }),
    "random-9": deflateSync(random, { level: 9 }),
    "rep-1": deflateSync(repetitive, { level: 1 }),
    "rep-9": deflateSync(repetitive, { level: 9 }),
    "rep-fixed": deflateSync(repetitive, { strategy: Z.Z_FIXED }),
    "text-huffman": deflateSync(textish, { strategy: Z.Z_HUFFMAN_ONLY }),
    "text-rle": deflateSync(textish, { strategy: Z.Z_RLE }),
    "big-stored": deflateSync(repetitive, { level: 0 }),
    "lib-deflate": lib.deflateZlib(textish),
  };
  for (const [name, z] of Object.entries(streams)) ctx.synthetic(`inflate.${name}`, z, () => lib.inflateZlib(z));
  const good = streams["rep-9"];
  const damaged = {
    truncated: good.subarray(0, good.length >> 1),
    "too-short": new Uint8Array([0x78]),
    "bad-header": Uint8Array.from([0x78, 0x00, ...good.subarray(2)]),
    "bad-method": Uint8Array.from([0x77, 0x9c, 0, 0]),
    dictionary: Uint8Array.from([0x78, 0xbb, 0, 0]),
    "block-type-3": new Uint8Array([0x78, 0x9c, 0x07]),
    "stored-nlen": new Uint8Array([0x78, 0x9c, 0x01, 0x05, 0x00, 0x00, 0x00, 1, 2, 3]),
    "stored-short": new Uint8Array([0x78, 0x9c, 0x01, 0x05, 0x00, 0xfa, 0xff, 1, 2]),
    "stored-header-short": new Uint8Array([0x78, 0x9c, 0x01, 0x05]),
    "flipped": Uint8Array.from(good, (b, i) => (i === 40 ? b ^ 0x55 : b)),
    "garbage": Uint8Array.from([0x78, 0x9c, ...Uint8Array.from({ length: 200 }, () => Math.floor(r() * 256))]),
  };
  for (const [name, z] of Object.entries(damaged)) ctx.synthetic(`inflate.${name}`, z, () => lib.inflateZlib(z));
  for (let i = 0; i < 40; i++) {
    const z = Uint8Array.from([0x78, 0x9c, ...Uint8Array.from({ length: 30 + i * 7 }, () => Math.floor(r() * 256))]);
    ctx.synthetic(`inflate.fuzz${i}`, z, () => lib.inflateZlib(z));
  }
  const rawStream = concat([new Uint8Array([1, 2, 3]), deflateRawSync(textish)]);
  ctx.synthetic("inflate-raw.offset", rawStream, () => lib.inflateRaw(rawStream, 3), { start: 3 });

  // PNG: every colour type and depth, the filters, palettes and tRNS, and damage.
  const pal = Uint8Array.from({ length: 48 }, (_, i) => (i * 37) & 255);
  const pngCases = {
    "grey1": { width: 13, height: 5, depth: 1, colorType: 0 },
    "grey2": { width: 7, height: 4, depth: 2, colorType: 0, trns: new Uint8Array([0, 2]) },
    "grey4": { width: 9, height: 6, depth: 4, colorType: 0 },
    "grey8": { width: 31, height: 17, depth: 8, colorType: 0, trns: new Uint8Array([0, 9, 9]) },
    "grey16": { width: 20, height: 11, depth: 16, colorType: 0, trns: new Uint8Array([1]) },
    "rgb8": { width: 15, height: 9, depth: 8, colorType: 2, trns: new Uint8Array([0, 1, 0, 2, 0, 3]) },
    "rgb16": { width: 6, height: 5, depth: 16, colorType: 2, trns: new Uint8Array([0, 1, 0, 2]) },
    "pal1": { width: 17, height: 3, depth: 1, colorType: 3, plte: pal.subarray(0, 6), maxSample: 256 },
    "pal2": { width: 9, height: 4, depth: 2, colorType: 3, plte: pal.subarray(0, 12), trns: new Uint8Array([0, 128, 255, 7, 7]) },
    "pal4": { width: 11, height: 7, depth: 4, colorType: 3, plte: pal, trns: new Uint8Array([10]) },
    "pal8": { width: 12, height: 12, depth: 8, colorType: 3, plte: pal, maxSample: 16, extra: [["tEXt", text("k\0v")]] },
    "ga8": { width: 10, height: 10, depth: 8, colorType: 4 },
    "ga16": { width: 5, height: 9, depth: 16, colorType: 4 },
    "rgba8": { width: 8, height: 8, depth: 8, colorType: 6, filters: [4, 3, 2, 1, 0] },
    "rgba16": { width: 4, height: 3, depth: 16, colorType: 6, level: 0 },
    "pal16": { width: 4, height: 4, depth: 16, colorType: 3, plte: pal },
    "pal-noplte": { width: 4, height: 4, depth: 8, colorType: 3 },
    "grey3": { width: 4, height: 4, depth: 3, colorType: 0 },
    "rgb4": { width: 4, height: 4, depth: 4, colorType: 2 },
    "type5": { width: 4, height: 4, depth: 8, colorType: 5 },
    "bad-plte": { width: 4, height: 4, depth: 8, colorType: 3, plte: pal.subarray(0, 4) },
  };
  for (const [name, spec] of Object.entries(pngCases)) {
    const png = makePng(lib, spec);
    ctx.synthetic(`png.${name}`, png, () => lib.decodePngSamples(png));
  }
  const okPng = makePng(lib, pngCases.rgb8);
  const badFilter = (() => {
    const raw = new Uint8Array(3 * 5);
    raw[5] = 9;
    return concat([SIG, chunk(lib, "IHDR", ihdr(4, 3, 8, 0)), chunk(lib, "IDAT", deflateSync(raw)), chunk(lib, "IEND", new Uint8Array(0))]);
  })();
  const pngDamage = {
    "bad-signature": Uint8Array.from(okPng, (b, i) => (i === 1 ? 0 : b)),
    "truncated-chunk": okPng.subarray(0, okPng.length - 30),
    "no-ihdr": concat([SIG, chunk(lib, "IEND", new Uint8Array(0))]),
    "interlaced": concat([SIG, chunk(lib, "IHDR", ihdr(4, 4, 8, 0, 1))]),
    "filter-method": concat([SIG, chunk(lib, "IHDR", Uint8Array.from([0, 0, 0, 4, 0, 0, 0, 4, 8, 0, 0, 1, 0]))]),
    "short-ihdr": concat([SIG, chunk(lib, "IHDR", Uint8Array.from([0, 0, 0, 4, 0, 0, 0, 4, 8, 0, 0]))]),
    "short-data": concat([SIG, chunk(lib, "IHDR", ihdr(4, 4, 8, 0)), chunk(lib, "IDAT", deflateSync(new Uint8Array(10))), chunk(lib, "IEND", new Uint8Array(0))]),
    "bad-filter": badFilter,
    "no-iend": okPng.subarray(0, okPng.length - 12),
    "signature-only": SIG,
    "zero-width": concat([SIG, chunk(lib, "IHDR", ihdr(0, 4, 8, 0))]),
  };
  for (const [name, png] of Object.entries(pngDamage)) ctx.synthetic(`png.${name}`, png, () => lib.decodePngSamples(png));

  // Spline.
  const segInputs = [];
  const rs = rng(11);
  for (let i = 0; i < 300; i++) segInputs.push([0, 1, 2, 3].map(() => Math.floor(rs() * 65536)).concat([1 + (i % 3)]));
  segInputs.push([0, 65535, 0, 65535, 1], [65535, 0, 65535, 0, 2], [0, 0, 65535, 65535, 3], [10, 20, 30, 40, 0], [10, 20, 30, 40, 4], [5, 5, 5, 5, 2], [-100, 70000, 3, 90000, 2], [0, 1, 65535, 65536, 1]);
  ctx.synthetic("spline.seg", null, () => segInputs.map(([a, b, c, d, k]) => lib.terrainSplineSeg(a, b, c, d, k)), { inputs: segInputs });
  const grids = {
    "smooth-256": smoothGrid(1, 256),
    "noise-8": Uint16Array.from({ length: 64 }, () => Math.floor(rs() * 65536)),
    "steep-16": Uint16Array.from({ length: 256 }, (_, i) => ((i + (i >> 4)) & 1 ? 65535 : 0)),
    "flat-4": new Uint16Array(16).fill(1234),
    "smooth-512": smoothGrid(2, 512, 30000, 32000),
  };
  for (const [name, g] of Object.entries(grids)) {
    const size = Math.sqrt(g.length);
    ctx.synthetic(`spline.${name}`, u16Raw(g), () => lib.terrainSplineExpand(g, size), { size });
  }
  ctx.synthetic("spline.bad-size", u16Raw(new Uint16Array(9)), () => lib.terrainSplineExpand(new Uint16Array(9), 3), { size: 3 });
  ctx.synthetic("spline.bad-length", u16Raw(new Uint16Array(15)), () => lib.terrainSplineExpand(new Uint16Array(15), 4), { size: 4 });
  ctx.synthetic("spline.size-2", u16Raw(new Uint16Array(4)), () => lib.terrainSplineExpand(new Uint16Array(4), 2), { size: 2 });

  // Heights.
  const keys = [null, "", "  ", "classic", " Spline ", "FINE", "wavy"];
  ctx.synthetic("heights-misc.modes", null, () => ({
    keys: keys.map((k) => lib.parseTerrainGridKey(k)),
    modes: [65536, 131072, 2097152, 100].flatMap((n) => keys.map((k) => attempt(() => lib.resolveMtm2TerrainMode(n, k)))),
  }), { keys, lengths: [65536, 131072, 2097152, 100] });
  const g256 = smoothGrid(3, 256);
  // A 1024 grid in 4 x 4 blocks of the 256 one, plus a ramp: it compresses, so the synthetic PNGs stay small.
  const g1024 = Uint16Array.from({ length: 1024 * 1024 }, (_, i) => g256[(i >> 12) * 256 + ((i & 1023) >> 2)] + ((i & 3) << 4));
  const rawCases = {
    "8bit-spline": [Uint8Array.from(g256, (v) => v >> 8), "spline"],
    "8bit-fine": [Uint8Array.from(g256, (v) => v >> 8), "fine"],
    "16bit-classic": [u16Raw(g256), null],
    "16bit-spline": [u16Raw(g256), "SPLINE"],
    "16bit-unknown": [u16Raw(g256), "x"],
    "fine-spline": [u16Raw(g1024), "spline"],
    "wrong-length": [new Uint8Array(1000), null],
  };
  for (const [name, [bytes, terrainGrid]] of Object.entries(rawCases)) {
    ctx.synthetic(`heights.${name}`, bytes, () => heightsRun(lib, bytes, { terrainGrid }), { terrainGrid });
  }
  const pngHeights = {
    "g16-256": [greyPng(lib, 256, 16, g256), null],
    "g16-256-spline": [greyPng(lib, 256, 16, g256), "spline"],
    "g8-256-alpha": [greyPng(lib, 256, 8, Uint8Array.from(g256, (v) => v >> 8), 4), "fine"],
    "g8-1024": [greyPng(lib, 1024, 8, Uint8Array.from(g1024, (v) => v >> 8)), null],
    "g16-1024-classic": [greyPng(lib, 1024, 16, g1024), "classic"],
    "rgb": [makePng(lib, { width: 256, height: 256, depth: 8, colorType: 2 }), null],
    "grey4": [makePng(lib, { width: 256, height: 256, depth: 4, colorType: 0 }), null],
    "size": [greyPng(lib, 128, 16, new Uint16Array(128 * 128)), null],
  };
  for (const [name, [bytes, terrainGrid]] of Object.entries(pngHeights)) {
    ctx.synthetic(`heights-png.${name}`, bytes, () => heightPngRun(lib, bytes, { terrainGrid }), { terrainGrid });
  }
  const g512 = smoothGrid(5, 512);
  const v6Cases = {
    "raw-256": [u16Raw(g256), { name: "DATA\\A.RAW", cells: 256 }],
    "raw-256-spline": [u16Raw(g256), { name: "a.raw", cells: 256, step: 32, base: 100, terrainGrid: "Spline" }],
    "raw-256-fine": [u16Raw(g256), { name: "a.raw", cells: 256, step: 1, base: 32767, terrainGrid: "fine" }],
    "raw-1024": [u16Raw(g1024), { name: "a.RAW", cells: 256, step: 128, terrainGrid: "classic" }],
    "png-1024-unknown": [greyPng(lib, 1024, 16, g1024), { name: "a.png", cells: 256, terrainGrid: "wavy" }],
    "raw-512-spline": [u16Raw(g512), { name: "B.RAW", cells: 512, step: 64, base: 17, terrainGrid: "spline" }],
    "png-512": [greyPng(lib, 512, 16, g512), { name: "B_H.PNG", cells: 512, step: 64, base: 17, terrainGrid: "classic" }],
    "png-256-8bit": [greyPng(lib, 256, 8, Uint8Array.from(g256, (v) => v >> 8)), { name: "x.png", cells: 256, step: 2 }],
    "png-1024-8bit": [greyPng(lib, 1024, 8, Uint8Array.from(g1024, (v) => v >> 8), 4), { name: "x.png", cells: 256, step: 4, terrainGrid: "" }],
    "png-rgb": [makePng(lib, { width: 256, height: 256, depth: 8, colorType: 2 }), { name: "x.png", cells: 256 }],
    "png-grey2": [makePng(lib, { width: 256, height: 256, depth: 2, colorType: 0 }), { name: "x.png", cells: 256 }],
    "png-size": [greyPng(lib, 512, 16, g512), { name: "x.png", cells: 256 }],
    "raw-size": [new Uint8Array(100), { name: "x.raw", cells: 256 }],
    "bmp": [new Uint8Array(10), { name: "x.bmp", cells: 256 }],
    "bad-step": [u16Raw(g256), { name: "x.raw", cells: 256, step: 3 }],
    "big-step": [u16Raw(g256), { name: "x.raw", cells: 256, step: 256 }],
    "frac-step": [u16Raw(g256), { name: "x.raw", cells: 256, step: 0.5 }],
    "bad-cells": [u16Raw(g256), { name: "x.raw", cells: 300 }],
  };
  for (const [name, [bytes, options]] of Object.entries(v6Cases)) {
    ctx.synthetic(`heights-v6.${name}`, bytes, () => v6Run(lib, bytes, options), options);
  }
  const ranges = [[0, 100], [0.5, 511.99], [17.2, 600], [100, 100], [0, 65535], [0, 65536], [-1, 5], [5, 1], [32767.5, 32800], [NaN, 1], [0, Infinity], [3, 70000.5]];
  const feet = [0, 1.5, 100.0078125, 511.99, -0.001, 600, 1e-9, 0.00390625];
  const rawSamples = [0, 1, 65535, 255.0, 65536, -1, 1.5, NaN];
  ctx.synthetic("heights-misc.writer", null, () => ({
    ranges: ranges.map(([lo, hi]) => attempt(() => lib.mtm2V6StepAndBase(lo, hi))),
    samples: [[128, 0], [64, 0], [1, 0], [3, 0], [2, 1]].map(([step, base]) => attempt(() => lib.mtm2V6SamplesFromFt(feet, step, base))),
    raw: [attempt(() => lib.encodeMtm2HeightRaw16(rawSamples.slice(0, 4))), ...rawSamples.slice(4).map((v) => attempt(() => lib.encodeMtm2HeightRaw16([0, v])))],
    h128: [[128, 0], [1, 32767], [16, 5.5], [5, 0]].map(([step, base]) => attempt(() => lib.mtm2V6HeightsH128(Uint16Array.from([0, 1, 255, 65535]), step, base))),
    ft: [[128, 0], [1, 32767], [16, 5.5]].map(([step, base]) => attempt(() => lib.mtm2V6HeightsFt(Uint16Array.from([0, 1, 255, 65535]), step, base))),
    engine: lib.mtm2EngineHeightsFt(Uint16Array.from([0, 1, 2, 3, 65535, 32768])),
    toFeet: lib.mtm2HeightsToFeet(Uint16Array.from([0, 1, 2, 3, 65535, 32768])),
  }), { ranges: ranges.map((r) => r.map(num)), feet, rawSamples: rawSamples.map(num) });

  // terrain/height.
  const raw16 = Uint8Array.from({ length: 64 * 64 * 2 }, (_, i) => (i * 7919) & 255);
  const grids16 = [
    { gridSize: 64, rawBytesPerCell: 2, heightDivisor: 64, heightUnitScale: 2 },
    { gridSize: 64, rawBytesPerCell: 2, heightDivisor: 32 },
    { gridSize: 64, rawBytesPerCell: 2 },
    { gridSize: 64, rawBytesPerCell: 2, heightDivisor: 64, heightUnitScale: 0 },
    { gridSize: 64 },
  ];
  for (const [i, grid] of grids16.entries()) {
    const options = { grid, points: samplePoints(20 + i, 64) };
    ctx.synthetic(`height.grid${i}`, raw16, () => heightSampleRun(lib, raw16, options), options);
  }
  const tri = [];
  const rt = rng(3);
  for (let i = 0; i < 60; i++) tri.push([rt() * 100, rt() * 100, rt() * 100, rt() * 100, rt(), rt(), i % 2 === 0]);
  tri.push([1, 2, 3, 4, 0.5, 0.5, true], [1, 2, 3, 4, 0.5, 0.5, false], [1, 2, 3, 4, 1, 0, true]);
  const legacy = [0, 1, 255, 256, 257, 65535, 1000];
  const diag = [[0, 0], [1, 0], [2, 3], [-1, 0], [-3, -4], [2147483648, 1], [4294967297, 0]];
  ctx.synthetic("height.misc", null, () => ({
    triangle: tri.map((t) => lib.cellTriangleHeight(...t)),
    legacy: legacy.map((v) => lib.legacyWholeHeight16(v)),
    diagonal: diag.flatMap(([x, z]) => [lib.cellUsesOtherDiagonal(x, z, "fixed"), lib.cellUsesOtherDiagonal(x, z, "checkerboard")]),
    noRaw: [lib.heightAtCell(null, null, 1, 1), lib.heightAtPoint(null, undefined, 1.5, 1.5)],
    defaults: [lib.heightAtCell(null, Uint8Array.from([5, 6, 7]), 1, 0), lib.heightAtPoint(undefined, Uint8Array.from([5, 6, 7]), 0.5, 0.25), lib.heightAtCell({}, new Uint8Array(0), 3, 3)],
    samples: [lib.decodeHeightSample(Uint8Array.from([1, 2, 3]), 1, 2, null), lib.decodeHeightSample(Uint8Array.from([1, 2, 3]), 2, 2, 64, 2), lib.decodeHeightSample(Uint8Array.from([1, 2, 3]), 5, 1, null), lib.decodeHeightSample(Uint8Array.from([1, 2, 3]), 0.5, 1, null)],
  }), { triangle: tri, legacy, diagonal: diag });
}

/* ---------- games ---------- */

function* walk(dir) {
  for (const name of readdirSync(dir).sort()) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) yield* walk(path);
    else yield path;
  }
}

/** Every archive: the games' (pod relative to GAMES) and the converters' output PODs (pod absolute). */
function* archives(ctx) {
  if (existsSync(ctx.GAMES)) {
    for (const game of readdirSync(ctx.GAMES).sort()) {
      const dir = join(ctx.GAMES, game);
      if (!statSync(dir).isDirectory()) continue;
      for (const path of walk(dir)) {
        if (!/\.(pod|epd)$/i.test(path)) continue;
        const bytes = readFileSync(path);
        try { yield { game, pod: relative(ctx.GAMES, path), bytes, archive: ctx.lib.parsePod(bytes) }; } catch { /* the pod group reports it */ }
      }
    }
  }
  if (!existsSync(DEV)) return;
  for (const name of readdirSync(DEV).sort()) {
    if (!/conversion$/.test(name)) continue;
    const out = join(DEV, name, "out");
    if (!existsSync(out)) continue;
    for (const file of readdirSync(out).sort()) {
      if (!/\.pod$/i.test(file)) continue;
      const path = join(out, file);
      const bytes = readFileSync(path);
      try { yield { game: name, pod: path, bytes, archive: ctx.lib.parsePod(bytes) }; } catch { /* not a POD */ }
    }
  }
}

/** Every `step`-th item, so a kind stays near MAX_PER_KIND. */
function sampled(items) {
  const step = Math.max(1, Math.ceil(items.length / MAX_PER_KIND));
  return items.filter((_, i) => i % step === 0);
}

export function games(ctx) {
  const { lib } = ctx;
  const pngs = [];
  for (const a of archives(ctx)) {
    const byName = new Map(a.archive.entries.map((e) => [lib.normalizePodPath(e.name), e]));
    const item = (e) => ({ game: a.game, pod: a.pod, entry: e.name, index: e.index, bytes: lib.readPodEntry(a.bytes, e) });
    const read = (name) => { const e = byName.get(lib.normalizePodPath(name)); return e ? item(e) : null; };
    const txvOf = (stem) => read(`DATA\\${stem}.TXV`);
    const fromGames = !a.pod.startsWith("/");
    for (const e of a.archive.entries) {
      const n = e.name;
      if (/\.SI[T23]$/i.test(n)) {
        const it = item(e);
        const title = titleOf(n);
        ctx.fixture(it, "mtm-sit", () => sitRun(lib, it.bytes, { title, worldFt: 8192 }), { title, worldFt: 8192 });
        if (/\.SI3$/i.test(n)) {
          const txv = txvOf(stemOf(n));
          let v6 = null;
          try { v6 = txv ? lib.readTxvV6(txv.bytes) : null; } catch { v6 = null; }
          if (v6 && v6.worldFt !== 8192) ctx.fixture(it, "mtm-sit", () => sitRun(lib, it.bytes, { title, worldFt: v6.worldFt }), { title, worldFt: v6.worldFt });
          if (v6?.terrainHeightMap) {
            const map = v6.terrainHeightMap;
            const m = read(map.includes("\\") ? map : `DATA\\${titleOf(map)}`);
            const options = { name: map, cells: v6.worldCells, step: v6.terrainHeightStep, base: v6.terrainHeightBase, terrainGrid: v6.terrainGrid };
            if (m) ctx.fixture(m, "mtm2-v6-heights", () => v6Run(lib, m.bytes, options), options);
          }
        }
      } else if (/\.LVL$/i.test(n)) {
        const it = item(e);
        ctx.fixture(it, "mtm-lvl", () => lib.parseMtmLvl(it.bytes));
        let lvl = null;
        try { lvl = lib.parseMtmLvl(it.bytes); } catch { lvl = null; }
        const raw = lvl?.rawName ? read(`DATA\\${titleOf(lvl.rawName)}`) ?? read(lvl.rawName) : null;
        if (!raw) continue;
        const stem = stemOf(n);
        const len = raw.bytes.length;
        const mtm2Family = /^(mtm2|cp4|mtm2-v6)/.test(a.game) || !fromGames;
        if (mtm2Family && (len === 65536 || len === 131072 || len === 2097152)) {
          const txv = txvOf(stem);
          const info = txv ? lib.readTxvInfo(lib.parseTxvAsEngine(txv.bytes)) : null;
          const terrainGrid = info?.terrainGrid ?? null;
          ctx.fixture(raw, "mtm2-heights", () => heightsRun(lib, raw.bytes, { terrainGrid }), { terrainGrid });
          if (info?.terrainHeights) {
            const p = read(info.terrainHeights.includes("\\") ? info.terrainHeights : `DATA\\${titleOf(info.terrainHeights)}`);
            if (p) ctx.fixture(p, "mtm2-height-png", () => heightPngRun(lib, p.bytes, { terrainGrid }), { terrainGrid });
          }
        }
        // Height samples on the level's own encoding.
        const side = (bpc) => Math.round(Math.sqrt(len / bpc));
        let grid;
        if (a.game === "cpr" && len === 131072) grid = { gridSize: 256, rawBytesPerCell: 2, heightDivisor: 64, heightUnitScale: 2 };
        else if (/^evo/.test(a.game) && len === 131072) grid = { gridSize: 256, rawBytesPerCell: 2, heightDivisor: 32 };
        else if (len === 131072) grid = { gridSize: 256, rawBytesPerCell: 2 };
        else grid = { gridSize: side(1) };
        const split = a.game === "cpr" || a.game === "tv" || a.game === "hb" || a.game === "tf" ? "checkerboard" : "fixed";
        const options = { grid, points: samplePoints(len + e.index, grid.gridSize), split };
        ctx.fixture(raw, "height-sample", () => heightSampleRun(lib, raw.bytes, options), options);
      } else if (/\.TEX$/i.test(n)) {
        const it = item(e);
        ctx.fixture(it, "tex-list", () => lib.parseTexList(it.bytes));
      } else if (/\.TTY$/i.test(n)) {
        const it = item(e);
        ctx.fixture(it, "tty", () => lib.parseTty(it.bytes));
      } else if (/\.TXV$/i.test(n)) {
        const it = item(e);
        ctx.fixture(it, "txv", () => txvRun(lib, it.bytes));
      } else if (/\.SRF$/i.test(n)) {
        const it = item(e);
        ctx.fixture(it, "srf", () => srfRun(lib, it.bytes));
      } else if (/\.PNG$/i.test(n)) {
        if (/_H\.PNG$/i.test(n)) {
          const it = item(e);
          ctx.fixture(it, "mtm2-height-png", () => heightPngRun(lib, it.bytes, { terrainGrid: null }), { terrainGrid: null });
        }
        pngs.push({ a, e });
      }
    }
  }
  for (const { a, e } of sampled(pngs)) {
    const it = { game: a.game, pod: a.pod, entry: e.name, index: e.index, bytes: lib.readPodEntry(a.bytes, e) };
    ctx.fixture(it, "png", () => lib.decodePngSamples(it.bytes));
  }
  for (const f of ctx.looseFiles(/\.(SIT|SI2|SI3)$/i)) {
    const title = titleOf(f.file);
    ctx.fixture(f, "mtm-sit", () => sitRun(lib, f.bytes, { title, worldFt: 8192 }), { title, worldFt: 8192 });
  }
  for (const f of ctx.looseFiles(/\.LVL$/i)) ctx.fixture(f, "mtm-lvl", () => lib.parseMtmLvl(f.bytes));
  for (const f of ctx.looseFiles(/\.TEX$/i)) ctx.fixture(f, "tex-list", () => lib.parseTexList(f.bytes));
  for (const f of ctx.looseFiles(/\.TTY$/i)) ctx.fixture(f, "tty", () => lib.parseTty(f.bytes));
  for (const f of ctx.looseFiles(/\.TXV$/i)) ctx.fixture(f, "txv", () => txvRun(lib, f.bytes));
  for (const f of ctx.looseFiles(/\.SRF$/i)) ctx.fixture(f, "srf", () => srfRun(lib, f.bytes));
  for (const f of ctx.looseFiles(/\.PNG$/i)) ctx.fixture(f, "png", () => lib.decodePngSamples(f.bytes));
}
