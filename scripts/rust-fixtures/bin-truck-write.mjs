/*
  The .BIN and truck manifest writers (src/model/bin-write.ts, writeMtm2Trk and writeMtm2Tr2 of src/mtm/write.ts).

  Synthetic kinds are "<handler>--<case>" and carry the whole input as `options.model` or `options.truck`:

    bin-write   { bytes, degenerateFaces } of writeBin(options.model)
    trk-write   { bytes, text } of writeMtm2Trk(options.truck)
    tr2-write   { bytes, text } of writeMtm2Tr2(options.truck)

  Game kinds write what a game file parses to, so that no input has to be recorded:

    bin-rewrite    a .BIN through parseBin, then `asGroups` below, then writeBin
    truck-rewrite  a .TRK or .TR2 through parseMtmTrkLines (no source name), its missing texts replaced by
                   `options.fill` unless that is null (`truckOf` below), then writeMtm2Trk (`options.form` "trk") or
                   writeMtm2Tr2 ("tr2"). For "tr2" `options.parts`, `flags` and `engineSounds` stand in for a truck that
                   names no part.
*/
export const kinds = ["bin-rewrite", "truck-rewrite"];

/** One distinct .BIN in this many is rewritten, besides the first of each way of drawing a face. */
const BIN_STEP = 12;

/** A parsed model as writer groups: one per run of faces drawn the same way. */
function asGroups(model) {
  const groups = [];
  let key = null;
  for (const face of model.faces) {
    const next = JSON.stringify([face.textureName, face.opcode, face.material, face.material2]);
    if (next !== key) {
      groups.push({
        texture: face.textureName, opcode: face.opcode, faces: [],
        material: face.material === null ? null : model.materials[face.material],
        material2: face.material2 === null ? null : model.materials2[face.material2],
      });
      key = next;
    }
    groups[groups.length - 1].faces.push({ vertexIndices: face.vertexIndices, u: face.u, v: face.v });
  }
  return groups;
}

/** A parsed manifest as writer input, with `fill` for each text the file does not give. */
function truckOf(trk, fill) {
  if (fill === null) return trk;
  const out = { ...trk, lights: trk.lights.map((l) => ({ ...l, sourceBitmap: l.sourceBitmap || fill })) };
  for (const key of ["truckName", "truckModelBaseName", "tireModelBaseName", "axleModelName", "shockTextureName", "barTextureName", "instrumentCluster"]) {
    out[key] = trk[key] || fill;
  }
  out.waveFiles = trk.waveFiles.map((name) => name || fill);
  return out;
}

const manifest = (bytes) => ({ bytes, text: new TextDecoder("latin1").decode(bytes) });
const v = (x, y, z) => ({ x, y, z });

export function synthetic(ctx) {
  const { lib } = ctx;
  const M = lib.MRGL;

  // ---- writeBin
  const bin = (name, model) => ctx.synthetic(`bin-write--${name}`, null, () => lib.writeBin(model), { model });
  const square = [0, 0, 0, 256, 0, 0, 256, 0, 256, 0, 0, 256];
  const tilted = [-1000, 37, 2147483647, 123456, -98765, -2147483648, 777, 31, -5, 90000, 1, 70001, 5, 5, 5];
  const tri = { vertexIndices: [0, 1, 2], u: [0, 0xff0000, 0xff0000], v: [0, -65536, 0xff0000] };
  const quad = { vertexIndices: [3, 2, 1, 0], u: [1.4, 1.5, -1.5, -2.6], v: [4294967296, 2147483648, 7] };
  const one = (opcode, faces, more = {}) => ({ texture: "GRASS.RAW", opcode, faces, ...more });
  bin("basic", { vertices: square, groups: [one(M.ZFACETTMAP, [tri])] });
  bin("no-groups", { vertices: square, groups: [] });
  bin("no-vertices", { vertices: [], groups: [one(M.FACET, [])] });
  bin("magnify", { magnify: 4294967295, vertices: [...square, 9, 9], groups: [one(M.FACET, [tri, quad])] });
  // Every facet this writer emits, over corners whose cross product passes 2^53 and whose plane term wraps.
  bin("every-facet", { magnify: 1024, vertices: tilted, groups: [...lib.BIN_MAPPED_FACETS, ...lib.BIN_UNMAPPED_FACETS].map((op) => one(op, [tri, quad, { vertexIndices: [4, 3, 1, 0, 2] }])) });
  bin("textures", {
    vertices: square,
    groups: ["", "", "A", "FIFTEEN_BYTES__", "SIXTEEN_BYTES___", "A", "\u00c9T\u00c9.RAW", "\u00c9\u00c9\u00c9\u00c9\u00c9\u00c9\u00c9\u00c9", "\u20ac\u2122", "x".repeat(62), "y".repeat(63), "z".repeat(64), "w".repeat(90)]
      .map((texture) => ({ texture, opcode: M.ZGFACETTMAP, faces: [tri] })),
  });
  bin("bad-texture", { vertices: square, groups: [{ texture: "\u2603", opcode: M.ZGFACETTMAP, faces: [tri] }] });
  const material = {
    flags: 0x80000091, reflectivity: 0.5, fresnelBias: -0.25, fresnelStrength: 1 / 3, baseAlpha: 0, specPower: 40000, emissive: 0.00001, tint: [1, 0.5, 0.25],
    alphaRef: 0x1ff80, translucency: 0xfffe,
  };
  bin("materials", {
    vertices: square,
    groups: [
      one(M.MATFACET, [tri], { material: { flags: 1 } }),
      one(M.MATFACET, [quad], { material, material2: { flags2: 0xffffffff } }),
      one(M.MATFACET, [tri], { material2: { flags2: 1, normalStrength: 0.75, reserved: [1, -2, 3] } }),
      one(M.MATFACET, [tri], { material: null, material2: null }),
      one(M.ZFACET, [tri], { material, material2: { flags2: 0, normalStrength: -1.5, reserved: [1, 2, 3, 4, 5, 6] } }),
    ],
  });
  bin("fractions", { vertices: square.map((w, i) => w + (i % 4) * 0.5 - 0.75), groups: [one(M.UZFACETTMAP, [tri, quad])] });
  bin("degenerate", { vertices: square, groups: [one(M.ZFACET, [{ vertexIndices: [0, 0, 1] }, tri, { vertexIndices: [1, 1, 1, 2] }])] });
  // Past the writer's first 4096 bytes, twice over.
  const many = Array.from({ length: 900 }, (_, i) => (i * 7919) % 5003 - 2500);
  bin("large", { vertices: many, groups: [one(M.FACETTMAP, Array.from({ length: 298 }, (_, i) => ({ vertexIndices: [i, i + 1, i + 2], u: [i, i, i] })))] });
  bin("bad-opcode", { vertices: square, groups: [one(M.TEXTURE, [])] });
  bin("bad-skipped-facet", { vertices: square, groups: [one(M.TFACET, [tri])] });
  bin("bad-corners", { vertices: square, groups: [one(M.ZFACET, [{ vertexIndices: [0, 1] }])] });
  bin("bad-index", { vertices: square, groups: [one(M.ZFACET, [{ vertexIndices: [0, 1, 4] }])] });
  bin("bad-negative-index", { vertices: square, groups: [one(M.ZFACET, [{ vertexIndices: [0, -1, 2] }])] });

  // ---- writeMtm2Trk
  const trk = (name, truck) => ctx.synthetic(`trk-write--${name}`, null, () => manifest(lib.writeMtm2Trk(truck)), { truck });
  const light = {
    type: 3, pos: v(1, 2, 3), bitmapRadius: 0.5, heading: -3.14159265, pitch: 1e-7, spinSpeed: -1e-9, coneLength: 12.3456785, coneBaseRadius: 0.0000005,
    coneRimRadius: 1e21, coneTexture: "cone.raw", sourceBitmap: "glow.raw", msOn: 100, msOff: 50.5,
  };
  const base = {
    truckName: "Test Truck", truckModelBaseName: "test", tireModelBaseName: "tire", axleModelName: "axle.bin",
    shockTextureName: "shock.raw", barTextureName: "bar.raw", axlebarOffset: v(0, -1.5, 0), driveshaftPos: null,
    wheelAnchors: Object.fromEntries(lib.MTM_WHEEL_KEYS.map((key, i) => [key, v(i % 2 ? -4.292 : 4.292, -3.0000005, i < 2 ? 5 : -5)])),
    scrapePoints: [v(1, 2, 3), v(-1, 2.6666666, 3)], instrumentCluster: "cluster.bmp", waveFiles: ["engine.wav", "horn.wav"],
    lights: [light], superiorAxlebarOffset: { frontAxleY: 1, rearAxleY: 2, middleY: 3 },
  };
  trk("basic", base);
  trk("sparse", {
    ...base, axlebarOffset: { y: 2 }, wheelAnchors: { [lib.MTM_WHEEL_KEYS[2]]: { z: 1.5 }, other: v(1, 1, 1) }, scrapePoints: [], waveFiles: [],
    lights: [{ sourceBitmap: "a" }, { sourceBitmap: "b", bitmapRadius: null, pos: { x: 9 } }], superiorAxlebarOffset: null,
  });
  trk("no-lights", { ...base, lights: [] });
  trk("text", { ...base, truckName: "  Champs-\u00c9lys\u00e9es \u20ac\u2122 ", waveFiles: ["a b.wav"] });
  trk("bad-text", { ...base, truckName: "\u2603" });
  for (const key of ["truckName", "truckModelBaseName", "tireModelBaseName", "axleModelName", "shockTextureName", "barTextureName", "instrumentCluster"]) trk(`empty-${key}`, { ...base, [key]: "" });
  trk("null-name", { ...base, axleModelName: null });
  trk("blank-name", { ...base, axleModelName: " \u00a0\t" });
  trk("blank-wave", { ...base, waveFiles: ["a.wav", " "] });
  trk("no-source", { ...base, lights: [{ ...light, sourceBitmap: undefined }] });

  // ---- writeMtm2Tr2
  const tr2 = (name, more) => {
    const truck = { ...base, lights: [light, light], parts: [], ...more };
    ctx.synthetic(`tr2-write--${name}`, null, () => manifest(lib.writeMtm2Tr2(truck)), { truck });
  };
  const hood = { modelBaseName: "hood", offset: v(0, 0, 0), pivot: v(0, 2, 3), hinge: { axis: v(1, 0, 0), angle: -1.1 }, zones: [1, 12, 2], lights: [1, 0] };
  const bar = { modelBaseName: "bar.bin", offset: v(0, 4.5, 0), pivot: null, hinge: null, zones: null, lights: [] };
  const flag = { textureName: "us.raw", pos: v(1, 2, -3), pole: v(0, 0.6, -0.8), length: 4, height: 2.5, part: 1 };
  tr2("plain", {});
  tr2("parts", { parts: [hood, bar, { modelBaseName: "min" }, { modelBaseName: "p", offset: { z: -1 }, pivot: {}, zones: [], hinge: { axis: { z: 2 }, angle: 0 } }] });
  tr2("flags", {
    parts: [hood, bar],
    flags: [flag, { textureName: "b", pos: {}, pole: v(0, 1, 0), part: null }, { textureName: "c", pos: v(0, 5, 0), pole: v(0, -1, 0), length: 0.1, part: 0 }, { textureName: "d", pos: v(0, 5, 0), pole: { x: 1 }, height: 20 }],
  });
  tr2("sounds", { engineSounds: { thirdGear: "none", idle: "v8 idle.wav", run: "run", throttle: null, secondGear: "" } });
  tr2("all-sounds", { engineSounds: { idle: "a", run: "b", throttle: "c", secondGear: "d", thirdGear: "e" } });
  tr2("sixteen", { parts: Array.from({ length: 16 }, (_, i) => ({ modelBaseName: `p${i}` })) });
  tr2("bad-seventeen", { parts: Array.from({ length: 17 }, (_, i) => ({ modelBaseName: `p${i}` })) });
  tr2("bad-five-flags", { flags: Array.from({ length: 5 }, () => ({ textureName: "f", pos: v(0, 0, 0) })) });
  tr2("bad-zone", { parts: [{ ...bar, zones: [3, 13] }] });
  tr2("bad-zone-0", { parts: [{ ...bar, zones: [0] }] });
  tr2("bad-light", { parts: [{ ...bar, lights: [2] }] });
  tr2("bad-light-negative", { parts: [{ ...bar, lights: [-1] }] });
  tr2("bad-hinge", { parts: [{ ...bar, hinge: { axis: {}, angle: 1 } }] });
  tr2("bad-flag-part", { parts: [bar], flags: [flag] });
  tr2("bad-flag-place", { parts: [hood, bar], flags: [{ ...flag, pos: null }] });
  tr2("bad-part-name", { parts: [{ ...bar, modelBaseName: "" }] });
  tr2("bad-flag-name", { parts: [hood, bar], flags: [{ ...flag, textureName: " " }] });
  tr2("bad-sound", { engineSounds: { idle: " " } });
}

export function games(ctx) {
  const { lib } = ctx;
  const seen = new Set();
  const styles = new Set();
  /** Whether these bytes are new: the same model ships in many archives, and only distinct ones are counted. */
  const fresh = (bytes) => {
    const digest = ctx.sha256(bytes);
    return !seen.has(digest) && !!seen.add(digest);
  };

  let models = 0;
  for (const e of [...ctx.entries(/\.BIN$/i), ...ctx.looseFiles(/\.BIN$/i)]) {
    if (!fresh(e.bytes)) continue;
    let model;
    try { model = lib.parseBin(e.bytes); } catch { continue; }
    if (model.kind !== "mrgl" || !model.faces.length) continue;
    const groups = asGroups(model);
    let first = false;
    for (const g of groups) {
      const style = [e.game, g.opcode, !!g.material, !!g.material2, g.texture.length > 15].join();
      if (!styles.has(style)) { styles.add(style); first = true; }
    }
    if (models++ % BIN_STEP !== 0 && !first) continue;
    ctx.fixture(e, "bin-rewrite", () => lib.writeBin({ magnify: model.magnify, vertices: model.vertices, groups }));
  }

  const extra = {
    parts: [
      { modelBaseName: "hood", pivot: v(0, 2.6, 3.2), hinge: { axis: v(1, 0, 0), angle: -1.1 }, zones: [3, 4], lights: [0] },
      { modelBaseName: "bar", offset: v(0, 4.9, -0.5) },
    ],
    flags: [{ textureName: "us.raw", pos: v(-3.1, 6.58, -10.3), pole: v(0, 0.6, -0.8), length: 4.75, height: 2.5, part: 1 }],
    engineSounds: { idle: "v8idle.wav", secondGear: "none" },
  };
  let trucks = 0;
  for (const e of [...ctx.entries(/\.(TRK|TR2)$/i), ...ctx.looseFiles(/\.(TRK|TR2)$/i)]) {
    if (!fresh(e.bytes)) continue;
    const lines = lib.truckManifestLines(e.bytes);
    if (lib.detectTruckManifest(lines) !== "mtm") continue;
    const trk = lib.parseMtmTrkLines(lines);
    const fixture = (options, run) => ctx.fixture(e, "truck-rewrite", () => {
      const bytes = run(truckOf(trk, options.fill));
      return { bytes, text: new TextDecoder("latin1").decode(bytes) };
    }, options);
    fixture({ form: "trk", fill: "none.raw" }, lib.writeMtm2Trk);
    if (trucks % 5 === 0) fixture({ form: "trk", fill: null }, lib.writeMtm2Trk);
    if (trucks % 4 === 0 || trk.parts.length) {
      fixture({ form: "tr2", fill: "none.raw", ...extra }, (truck) => lib.writeMtm2Tr2(trk.parts.length ? truck : { ...truck, ...extra }));
    }
    trucks++;
  }
}
