/*
  Textures (src/texture/ and src/mtm/level-palette.ts): .ACT palettes, .RAW decoding, .OPA planes, Evo 2 TIFFs,
  sky gradients, the bundled palettes, palette ranking, the .RAW/.ACT encoder and the MTM2 level palette.

  Game fixtures and how they are sampled (inputs are distinct by content within a kind):
    act                 every .ACT
    raw                 .RAW entries, each drawn through the first usable palette of paletteCandidates' automatic
                        chain for its game; every Nth distinct entry per game (RAW_STRIDE), cutout on every 3rd
    encode              every 25th raw fixture plus every 4th .TIF: histogram, median cut, encodeRawTexture,
                        quantizeToPalette, mtm2LevelPalette, and buildFogMap on every 4th
    tiff                every .TIF
    opa                 every .OPA whose stem has a .TIF or .RAW beside it
    sky                 .ACT entries of the flight games and MTM1, and every 50th distinct .ACT of the rest
    level-act           buildFogMap over MTM2 ART\<track>.ACT level palettes (a .SIT of the same stem exists)
    palette-candidates  up to 12 .RAW entries per archive plus one missing name, rotating through option sets
  Synthetic fixtures (synthetic/texture/) carry `options.op`, the operation the Rust test runs.
*/
export const kinds = ["act", "raw", "encode", "tiff", "opa", "sky", "level-act", "palette-candidates"];

/* Distinct .RAW entries per game between raw fixtures. */
const RAW_STRIDE = { Fly: 25, evo2: 15, mtm2: 2, hb: 2, tf: 2, nocturne: 2, cpr: 2, mtm1: 2, evo1: 2 };

const ORIGIN = { mtm1: "MTM1", mtm2: "MTM2", "mtm2-v6-test": "MTM2", cp4beta052: "MTM2", cp4sandbox: "MTM2", cp4sandbox053: "MTM2", cpr: "CPR", tv: "TV", hb: "HB", tf: "F3" };

const familyOf = (game) => (/^evo/.test(game) ? "evo" : "classic");

/* The first candidate of the automatic chain with 768 bytes, as OpenMTM2's palette resolver picks it. */
function choosePalette(ctx, e, kind = "model") {
  const origin = ORIGIN[e.game];
  const list = ctx.lib.paletteCandidates(e.archive, { name: e.entry, entry: e.archive.entries[e.index] }, { origin, automatic: true, kind });
  for (const c of list) {
    if (c.source === "bundled" || (c.source === "pod-metadata" && !c.entry && c.bundled)) {
      return { spec: { bundled: c.bundled }, palette: ctx.lib.decodeActPalette(ctx.lib.bundledPalette(c.bundled)) };
    }
    if (c.entry) {
      const palette = ctx.lib.decodeActPalette(ctx.lib.readPodEntry(e.podBytes, c.entry));
      if (palette) return { spec: { entry: c.entry.index }, palette };
    }
  }
  return null;
}

const flatHistogram = (h) => Uint32Array.from([...h].flat());

function encodeAll(ctx, rgba, width, height, quantizePalette, fog) {
  const lib = ctx.lib;
  const histogram = lib.sampleForPalette(new Map(), rgba);
  const level = lib.mtm2LevelPalette(histogram);
  return {
    histogram: flatHistogram(histogram),
    cut: lib.medianCutPalette(histogram, 219),
    encoded: lib.encodeRawTexture(rgba, width, height),
    quantized: lib.quantizeToPalette(rgba, width, height, quantizePalette),
    level,
    fog: fog ? lib.buildFogMap(level) : null,
  };
}

/* What a decodeTiff call gives, errors as data so their messages are compared. */
function tiffResult(lib, bytes, name) {
  let image = null, error = null;
  try {
    image = lib.decodeTiff(bytes, name);
  } catch (e) {
    error = e.name === "RangeError" ? "RangeError" : e.message;
  }
  return { isTiff: lib.isTiff(bytes), image, error };
}

const candidateJson = (c) => ("entry" in c ? { ...c, entry: c.entry ? c.entry.index : null } : c);

function candidatesResult(lib, archive, name, entry, opts) {
  return {
    stem: lib.textureStem(name),
    rawSibling: lib.findTextureSibling(archive, name, ".RAW")?.index ?? null,
    actSibling: lib.findTextureSibling(archive, name, ".ACT")?.index ?? null,
    candidates: lib.paletteCandidates(archive, { name, entry }, opts).map(candidateJson),
  };
}

const CANDIDATE_OPTIONS = [
  {},
  { origin: "MTM2", kind: "terrain", trackPalette: true },
  { origin: "MTM2" },
  { origin: "CPR", trackPalette: true },
  { origin: "MTM1", kind: "terrain", trackPalette: true },
  { origin: "MTM1" },
  { origin: "TV", trackPalette: true },
  { origin: "HB", kind: "terrain", trackPalette: true },
  { origin: "F3" },
  { origin: "TV/F3", automatic: false },
  { origin: "XYZ", trackPalette: true },
  { automatic: true },
  { origin: "CPR", kind: "terrain" },
];

/* ---------- synthetic ---------- */

/* A palette whose 0, 1 and 2 are (0,0,0), (7,7,7) and (8,0,0): the cutout key's edges. */
function keyedPalette() {
  const p = new Uint8Array(768).map((_, i) => (i * 5 + 3) & 255);
  p.set([0, 0, 0, 7, 7, 7, 8, 0, 0], 0);
  return p;
}

function gradient(w, h, alpha) {
  const out = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const o = (y * w + x) * 4;
    out[o] = (x * 37 + y * 11) & 255;
    out[o + 1] = (x * 5 + y * 29) & 255;
    out[o + 2] = (x * x + y) & 255;
    out[o + 3] = alpha && (x + y) % 5 === 0 ? (x * 13) & 127 : 255;
  }
  return out;
}

function tiffFile({ order = "II", magic = 42, tags, data = [], ifdAt = 8 }) {
  // tags: [tag, type, count, values[]]; values that do not fit in 4 bytes go after the IFD.
  const le = order === "II";
  const size = { 1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 6: 1, 7: 1, 8: 2, 9: 4, 10: 8, 11: 4, 12: 8, 13: 4 };
  const ifdSize = 2 + tags.length * 12 + 4;
  let extra = ifdAt + ifdSize;
  const blobs = [];
  for (const [, type, count, values] of tags) {
    const bytes = (size[type] ?? 1) * count;
    if (bytes > 4) { blobs.push(extra); extra += bytes; } else blobs.push(null);
  }
  const dataAt = extra;
  const total = dataAt + data.length;
  const buf = new Uint8Array(Math.max(total, ifdAt + 2));
  const view = new DataView(buf.buffer);
  buf[0] = order.charCodeAt(0); buf[1] = order.charCodeAt(1);
  view.setUint16(2, magic, le);
  view.setUint32(4, ifdAt, le);
  if (ifdAt + ifdSize > buf.length) return buf;
  view.setUint16(ifdAt, tags.length, le);
  const put = (at, type, v) => {
    if (type === 3) view.setUint16(at, v, le);
    else if (type === 8) view.setInt16(at, v, le);
    else if (type === 4 || type === 13) view.setUint32(at, v, le);
    else if (type === 9) view.setInt32(at, v, le);
    else if (type === 1 || type === 7 || type === 2 || type === 6) buf[at] = v;
  };
  tags.forEach(([tag, type, count, values], i) => {
    const rec = ifdAt + 2 + i * 12;
    view.setUint16(rec, tag, le);
    view.setUint16(rec + 2, type, le);
    view.setUint32(rec + 4, count, le);
    const at = blobs[i] ?? rec + 8;
    if (blobs[i] !== null) view.setUint32(rec + 8, blobs[i], le);
    const vs = typeof values === "function" ? values(dataAt) : values;
    vs.forEach((v, k) => put(at + k * (size[type] ?? 1), type, v));
  });
  buf.set(data, dataAt);
  return buf;
}

function tiffCases() {
  const px = (w, h, spp) => Array.from({ length: w * h * spp }, (_, i) => (i * 7) & 255);
  const map16 = Array.from({ length: 768 }, (_, i) => (i * 331) & 65535);
  const map8 = Array.from({ length: 768 }, (_, i) => (i * 3) & 255);
  const base = (w, h, photometric, spp, extra = [], opts = {}) => {
    const data = opts.data ?? px(w, h, spp);
    const tags = [
      [256, 3, 1, [w]], [257, 3, 1, [h]], [258, 3, spp, Array(spp).fill(opts.bits ?? 8)], [259, 3, 1, [opts.compression ?? 1]],
      [262, 3, 1, [photometric]], [273, 4, 1, (d) => [d + (opts.stripShift ?? 0)]], [277, 3, 1, [spp]], [278, 3, 1, [opts.rows ?? h]],
      [279, 4, 1, [opts.count ?? data.length]],
      ...extra,
    ];
    return tiffFile({ tags, data, order: opts.order });
  };
  const cmap = (m) => [320, 3, m.length, m];
  return {
    "tiff-palette": base(4, 3, 3, 1, [cmap(map16)]),
    "tiff-palette-alpha": base(4, 4, 3, 2, [cmap(map16)]),
    "tiff-palette-8bit-map": base(4, 4, 3, 1, [cmap(map8)]),
    "tiff-palette-odd-map": base(4, 4, 3, 1, [cmap(Array.from({ length: 769 }, (_, i) => i & 255))]),
    "tiff-palette-big-map": base(2, 2, 3, 1, [[320, 4, 768, Array.from({ length: 768 }, (_, i) => (i * 0x01234567) >>> 0)]]),
    "tiff-rgb": base(5, 2, 2, 3),
    "tiff-rgba": base(3, 3, 2, 4),
    "tiff-rgba-strips": base(4, 4, 2, 4, [], { rows: 1 }),
    "tiff-big-endian": base(4, 3, 3, 1, [cmap(map16)], { order: "MM" }),
    "tiff-lzw": base(4, 4, 3, 1, [cmap(map16)], { compression: 5 }),
    "tiff-grey": base(4, 4, 1, 1),
    "tiff-planar": base(4, 4, 2, 3, [[284, 3, 1, [2]]]),
    "tiff-palette-spp3": base(4, 4, 3, 3, [cmap(map16)]),
    "tiff-rgb-spp2": base(4, 4, 2, 2),
    "tiff-bits4": base(4, 4, 3, 1, [cmap(map16)], { bits: 4 }),
    "tiff-no-map": base(4, 4, 3, 1),
    "tiff-short-map": base(4, 4, 3, 1, [cmap(map16.slice(0, 600))]),
    "tiff-strip-outside": base(4, 4, 2, 3, [], { stripShift: 1000 }),
    "tiff-truncated": base(8, 8, 2, 3, [], { data: px(8, 3, 3), count: 10 }),
    "tiff-no-dimensions": tiffFile({ tags: [[262, 3, 1, [2]]] }),
    "tiff-no-strips": tiffFile({ tags: [[256, 3, 1, [2]], [257, 3, 1, [2]], [262, 3, 1, [2]], [277, 3, 1, [3]]] }),
    "tiff-ifd-outside": new Uint8Array([0x49, 0x49, 42, 0, 0xa0, 0x0f, 0, 0]),
    "tiff-odd-types": base(2, 2, 2, 3, [[300, 13, 1, [5]], [301, 2, 9, [65, 66, 67, 68, 69, 70, 71, 72, 0]], [302, 5, 1, [1, 2]], [303, 8, 2, [-5, 6]], [304, 1, 5000, []]]),
    "tiff-signed-width": tiffFile({ tags: [[256, 8, 1, [-4]], [257, 3, 1, [4]], [262, 3, 1, [2]], [277, 3, 1, [3]], [273, 4, 1, [8]]] }),
    "tiff-bad-magic": tiffFile({ magic: 43, tags: [] }),
    "tiff-short": new Uint8Array([0x49, 0x49, 42, 0, 8, 0, 0]),
    "tiff-not": new Uint8Array([1, 2, 3, 4, 5, 6, 7, 8, 9]),
  };
}

export function synthetic(ctx) {
  const lib = ctx.lib;
  const six = new Uint8Array(768).map((_, i) => i % 64);
  const dark = new Uint8Array(768).map((_, i) => i % 61);
  ctx.synthetic("act-6bit", six, () => ({ palette: lib.decodeActPalette(six), depth: lib.actPaletteDepth(six) }));
  ctx.synthetic("act-dark", dark, () => ({ palette: lib.decodeActPalette(dark), depth: lib.actPaletteDepth(dark) }));
  ctx.synthetic("act-short", new Uint8Array(10), () => ({ palette: lib.decodeActPalette(new Uint8Array(10)), depth: lib.actPaletteDepth(new Uint8Array(10)) }));

  // decodeIndexedImage / decodeRawTexture through keyedPalette() ("keyed") or a 767-byte one ("short").
  const pal = (name) => (name === "short" ? keyedPalette().subarray(0, 767) : keyedPalette());
  const idx = (n) => new Uint8Array(n).map((_, i) => (i * 13) % 256);
  const indexed = [
    ["idx-basic", 16, { width: 4, height: 4 }],
    ["idx-short", 10, { width: 4, height: 4 }],
    ["idx-long", 40, { width: 4, height: 4 }],
    ["idx-nonsquare", 12, { width: 6, height: 2, cutout: true }],
    ["idx-cutout", 64, { width: 8, height: 8, cutout: true }],
    ["idx-zero-width", 16, { width: 0, height: 4 }],
    ["idx-short-palette", 16, { width: 4, height: 4, palette: "short" }],
  ];
  for (const [name, n, o] of indexed) {
    const options = { op: "indexed", palette: "keyed", cutout: false, ...o };
    ctx.synthetic(name, idx(n), () => lib.decodeIndexedImage(idx(n), pal(options.palette), options.width, options.height, { cutout: options.cutout }), options);
  }
  const raws = [
    ["rawdec-32", 1024, { family: "classic", cutout: true }],
    ["rawdec-evo-8", 64, { family: "evo", cutout: false }],
    ["rawdec-evo-32", 1024, { family: "evo", cutout: true }],
    ["rawdec-bad", 100, { family: "classic", cutout: false }],
    ["rawdec-classic-16", 256, { family: "classic", cutout: false }],
    ["rawdec-short-palette", 1024, { family: "classic", cutout: false, palette: "short" }],
  ];
  for (const [name, n, o] of raws) {
    const options = { op: "raw", palette: "keyed", ...o };
    ctx.synthetic(name, idx(n), () => lib.decodeRawTexture(idx(n), pal(options.palette), { family: options.family, cutout: options.cutout }), options);
  }
  const sizes = [0, 1, 63, 64, 256, 1024, 1025, 4096, 16384, 65536, 262144, 1048576, 4194304, 4194305, 16777216];
  ctx.synthetic("raw-sides", null, () => sizes.map((n) => [n, lib.rawTextureSide(n), lib.rawTextureSide(n, "evo")]), { op: "sides", sizes });

  // applyOpacityPlane on idx-basic's 4x4 image.
  for (const [name, plane] of [["opa-apply", idx(16)], ["opa-wrong-size", idx(15)], ["opa-null", null]]) {
    ctx.synthetic(name, plane, () => lib.applyOpacityPlane(lib.decodeIndexedImage(idx(16), keyedPalette(), 4, 4), plane), { op: "opacity" });
  }

  for (const [name, bytes] of Object.entries(tiffCases())) {
    ctx.synthetic(name, bytes, () => tiffResult(lib, bytes, "SYNTH.TIF"), { op: "tiff", name: "SYNTH.TIF" });
  }

  const sky = (bytes) => {
    const gradient = lib.skyGradient(bytes);
    return { gradient, horizon: gradient ? Array.from(lib.skyHorizon(gradient)) : null };
  };
  ctx.synthetic("sky-short", idx(623), () => sky(idx(623)), { op: "sky" });
  ctx.synthetic("sky-exact", idx(624), () => sky(idx(624)), { op: "sky" });
  ctx.synthetic("sky-null", null, () => sky(null), { op: "sky" });
  ctx.synthetic("sky-horizon-short", idx(46), () => Array.from(lib.skyHorizon(idx(46))), { op: "horizon" });

  ctx.synthetic("bundled", null, () => ({
    ids: lib.BUNDLED_PALETTE_IDS,
    palettes: Object.fromEntries(lib.BUNDLED_PALETTE_IDS.map((id) => [id, lib.bundledPalette(id)])),
    byOrigin: lib.BUNDLED_PALETTE_BY_ORIGIN,
    siblingDirs: lib.TEXTURE_SIBLING_DIRS,
  }), { op: "bundled" });
  for (const name of ["art\\Rd4a.raw", "MODELS/X.Y.RAW", "  plain  ", "", "dir/", "NOEXT"]) {
    ctx.synthetic(`stem-${ctx.sha256(Buffer.from(name)).slice(0, 8)}`, null, () => lib.textureStem(name), { op: "stem", name });
  }

  // Encoder. Inputs are RGBA bytes; options say what runs.
  const enc = (name, rgba, options, run) => ctx.synthetic(name, rgba, run, { op: "encode", ...options });
  const g16 = gradient(16, 16, false), g16a = gradient(16, 16, true), g4 = gradient(4, 4, false);
  enc("enc-gradient", g16, { width: 16, height: 16, fog: true }, () => encodeAll(ctx, g16, 16, 16, keyedPalette(), true));
  enc("enc-gradient-alpha", g16a, { width: 16, height: 16, fog: true }, () => encodeAll(ctx, g16a, 16, 16, keyedPalette(), true));
  enc("enc-small", g4, { width: 4, height: 4, fog: false }, () => encodeAll(ctx, g4, 4, 4, keyedPalette(), false));
  enc("enc-nonsquare", gradient(4, 2, false), { width: 4, height: 2, only: "encode" }, () => lib.encodeRawTexture(gradient(4, 2, false), 4, 2));
  enc("enc-short-rgba", g16a.subarray(0, 30), { width: 4, height: 4, only: "encode" }, () => lib.encodeRawTexture(g16a.subarray(0, 30), 4, 4));
  enc("enc-zero", new Uint8Array(0), { width: 0, height: 0, only: "encode" }, () => lib.encodeRawTexture(new Uint8Array(0), 0, 0));
  enc("enc-extra-alpha", (() => { const a = new Uint8Array(g4.length + 4); a.set(g4); a[g4.length + 3] = 5; return a; })(), { width: 4, height: 4, only: "encode" },
    () => { const a = new Uint8Array(g4.length + 4); a.set(g4); a[g4.length + 3] = 5; return lib.encodeRawTexture(a, 4, 4); });
  enc("quant-short-act", g4, { width: 4, height: 4, only: "quantize", act: 700 }, () => lib.quantizeToPalette(g4, 4, 4, keyedPalette().subarray(0, 700)));
  enc("quant-short-rgba", g4, { width: 5, height: 4, only: "quantize", act: 768 }, () => lib.quantizeToPalette(g4, 5, 4, keyedPalette()));
  enc("quant-alpha", g16a, { width: 16, height: 16, only: "quantize", act: 768 }, () => lib.quantizeToPalette(g16a, 16, 16, keyedPalette()));
  for (const budget of [0, 1, 7, 256, 100000]) {
    enc(`sample-budget-${budget}`, g16a, { only: "sample", budget }, () => flatHistogram(lib.sampleForPalette(new Map(), g16a, budget)));
  }
  enc("sample-empty", new Uint8Array(0), { only: "sample", budget: 0 }, () => flatHistogram(lib.sampleForPalette(new Map(), new Uint8Array(0), 0)));
  for (const count of [0, 1, 3, 5, 256]) {
    enc(`cut-${count}`, g4, { only: "cut", count }, () => lib.medianCutPalette(lib.sampleForPalette(new Map(), g4), count));
  }
  enc("cut-empty", null, { only: "cut", count: 10 }, () => lib.medianCutPalette(new Map(), 10));
  ctx.synthetic("enc-cap", null, () => {
    const n = 300000, rgba = new Uint8Array(n * 4);
    for (let i = 0; i < n; i++) rgba.set([i >> 16 & 255, i >> 8 & 255, i & 255, 255], i * 4);
    const h = lib.sampleForPalette(new Map(), rgba, n);
    return { size: h.size, histogram: flatHistogram(h) };
  }, { op: "cap", n: 300000 });

  ctx.synthetic("level-null", null, () => { const level = lib.mtm2LevelPalette(null); return { level, fog: lib.buildFogMap(level) }; }, { op: "level" });
  const few = new Uint8Array([10, 20, 30, 255, 200, 100, 50, 255, 10, 20, 30, 255]);
  ctx.synthetic("level-few", few, () => { const level = lib.mtm2LevelPalette(lib.sampleForPalette(new Map(), few)); return { level, fog: lib.buildFogMap(level) }; }, { op: "level" });
  ctx.synthetic("level-short-fog", idx(400), () => ({ level: null, fog: lib.buildFogMap(idx(400)) }), { op: "fog" });
  ctx.synthetic("level-constants", null, () => [lib.MTM2_PALETTE_WHITE_INDEX, lib.MTM2_PALETTE_FIRST_AUTHORED, lib.MTM2_PALETTE_AUTHORED_COUNT, lib.SKY_PALETTE_FIRST_SLOT, lib.SKY_ACT_FIRST_COLOUR, lib.SKY_GRADIENT_COLOURS], { op: "constants" });
}

/* ---------- games ---------- */

export function games(ctx) {
  const lib = ctx.lib;
  for (const e of ctx.entries(/\.ACT$/i)) {
    ctx.fixture(e, "act", () => ({ palette: lib.decodeActPalette(e.bytes), depth: lib.actPaletteDepth(e.bytes) }));
  }

  // .RAW through the chosen palette; every 25th also through the encoder.
  const seenRaw = new Map();
  let rawCount = 0;
  for (const e of ctx.entries(/\.RAW$/i)) {
    const hash = ctx.sha256(e.bytes);
    const perGame = seenRaw.get(e.game) ?? new Set();
    seenRaw.set(e.game, perGame);
    if (perGame.has(hash)) continue;
    perGame.add(hash);
    if ((perGame.size - 1) % (RAW_STRIDE[e.game] ?? 1) !== 0) continue;
    const chosen = choosePalette(ctx, e);
    if (!chosen) continue;
    const family = familyOf(e.game);
    const n = rawCount++;
    const options = { palette: chosen.spec, family, cutout: family === "classic" && n % 3 === 0 };
    ctx.fixture(e, "raw", () => ({
      classic: lib.rawTextureSide(e.bytes.length),
      evo: lib.rawTextureSide(e.bytes.length, "evo"),
      image: lib.decodeRawTexture(e.bytes, chosen.palette, { family, cutout: options.cutout }),
    }), options);
    const side = lib.rawTextureSide(e.bytes.length, family);
    if (n % 25 === 0 && side && side <= 256) {
      const fog = (n / 25) % 4 === 0;
      ctx.fixture(e, "encode", () => {
        const image = lib.decodeRawTexture(e.bytes, chosen.palette, { family, cutout: options.cutout });
        return encodeAll(ctx, image.rgba, side, side, chosen.palette, fog);
      }, { source: "raw", ...options, fog });
    }
  }

  let tifCount = 0;
  const metal = lib.decodeActPalette(lib.bundledPalette("metalcr2Mtm1"));
  for (const e of ctx.entries(/\.TIF$/i)) {
    ctx.fixture(e, "tiff", () => tiffResult(lib, e.bytes, e.entry), { name: e.entry });
    let image;
    try { image = lib.decodeTiff(e.bytes, e.entry); } catch { continue; }
    if (tifCount++ % 4 !== 0 || image.width * image.height > 65536) continue;
    const fog = tifCount % 16 === 1;
    ctx.fixture(e, "encode", () => encodeAll(ctx, image.rgba, image.width, image.height, metal, fog), { source: "tif", name: e.entry, fog });
  }

  for (const e of ctx.entries(/\.OPA$/i)) {
    const tif = lib.findTextureSibling(e.archive, e.entry, ".TIF");
    let image, options;
    try {
      if (tif) {
        image = lib.decodeTiff(lib.readPodEntry(e.podBytes, tif), tif.name);
        options = { texture: tif.index, form: "tif", name: tif.name };
      } else {
        const raw = lib.findTextureSibling(e.archive, e.entry, ".RAW");
        if (!raw) continue;
        const rawItem = { ...e, entry: raw.name, index: raw.index };
        const chosen = choosePalette(ctx, rawItem);
        if (!chosen) continue;
        image = lib.decodeRawTexture(lib.readPodEntry(e.podBytes, raw), chosen.palette, { family: "evo" });
        options = { texture: raw.index, form: "raw", palette: chosen.spec };
      }
    } catch { continue; }
    ctx.fixture(e, "opa", () => lib.applyOpacityPlane(image, e.bytes), options);
  }

  const seenSky = new Set();
  for (const e of ctx.entries(/\.ACT$/i)) {
    const hash = ctx.sha256(e.bytes);
    if (seenSky.has(hash)) continue;
    seenSky.add(hash);
    // Every sky palette of the flight games and MTM1; every 50th distinct .ACT elsewhere.
    if (!["tv", "hb", "mtm1", "tf"].includes(e.game) && seenSky.size % 50 !== 0) continue;
    ctx.fixture(e, "sky", () => {
      const gradient = lib.skyGradient(e.bytes);
      return { gradient, horizon: gradient ? Array.from(lib.skyHorizon(gradient)) : null };
    });
  }

  for (const e of ctx.entries(/^ART[\\/][^\\/]+\.ACT$/i)) {
    if (!/^(mtm2|cp4|mtm2-v6)/.test(e.game)) continue;
    const stem = lib.textureStem(e.entry);
    if (!e.archive.entries.some((x) => x.title === `${stem}.SIT`)) continue;
    ctx.fixture(e, "level-act", () => ({ fog: lib.buildFogMap(e.bytes) }));
  }

  // Palette ranking: up to 12 .RAW entries per archive, and one name the archive lacks. Entries arrive grouped
  // by archive, so the stride comes from the archive's own .RAW count.
  let optionTurn = 0, pod = null, position = 0, stride = 1;
  for (const e of ctx.entries(/\.RAW$/i)) {
    if (e.pod !== pod) {
      pod = e.pod;
      position = 0;
      stride = Math.max(1, Math.ceil(e.archive.entries.filter((x) => /\.RAW$/i.test(x.name)).length / 12));
    }
    if (position++ % stride !== 0) continue;
    const cases = position === 1 ? [false, true] : [false];
    for (const missing of cases) {
      const opts = CANDIDATE_OPTIONS[optionTurn++ % CANDIDATE_OPTIONS.length];
      const useEntry = !missing && optionTurn % 2 === 0;
      const name = missing ? "ART\\NOPE_MISSING.RAW" : e.entry;
      const entry = useEntry ? e.archive.entries[e.index] : null;
      ctx.fixture(e, "palette-candidates", () => candidatesResult(lib, e.archive, name, entry, opts), { pod, name, useEntry, opts });
    }
  }
}
