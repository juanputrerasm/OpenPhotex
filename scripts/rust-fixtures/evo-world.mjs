/*
  4x4 Evolution world files: the .SIT scene script (evo/sit), .SMF models (evo/smf), .LVL and .WAT (evo/lvl), .TEX
  (evo/tex), .VEG (evo/veg), .RTD and .SDW with the grass table and generated trees (evo/vegetation), AI lines
  (evo/ai-line), track scripts (evo/script) and Lite tracks (evo/lte).

  Games: every such file in the evo1 and evo2 folders (archive entries and loose files). Synthetic kinds are
  "<handler>--<case>"; the Rust test (tests/evo_world_fixtures.rs) dispatches on the part before "--". A case with
  `options.name` passes that source name; `options.input` carries the inputs of a function that reads no bytes.
*/
export const kinds = ["evo-sit", "evo-smf", "evo-lvl", "evo-wat", "evo-tex", "evo-veg", "evo-rtd", "evo-sdw", "evo-ai-line", "evo-script", "evo-lte"];

const latin1 = (s) => Buffer.from(s, "latin1");
const EVO = new Set(["evo1", "evo2"]);

/** What each handler records of its input: the reader's result, with whatever detection it has. */
export function runners(lib) {
  return {
    sit: (b, name) => ({ isEvo: lib.isEvoSit(b), sit: lib.isEvoSit(b) ? lib.parseEvoSit(b, name) : null }),
    smf: (b, name) => ({ isSmf: lib.isSmfModel(b), model: lib.parseSmf(b, name), textures: lib.parseSmf(b, name).groups.map((g) => lib.smfTextureReference(g.material.textureName)) }),
    lvl: (b, name) => lib.parseEvoLvl(b, name),
    wat: (b, name) => lib.parseEvoWat(b, name),
    tex: (b, name) => lib.parseEvoTex(b, name),
    veg: (b, name) => {
      const veg = lib.parseEvoVeg(b, name);
      return { veg, yaw: veg.trees.slice(0, 50).map((t) => lib.evoTreeYaw(t.value)), slot: veg.trees.slice(0, 50).map((t) => lib.evoTreeSlot(t.index)) };
    },
    rtd: (b) => {
      const rtd = lib.parseEvoRtd(b);
      const probes = [];
      for (let k = 0; k < 64; k++) probes.push([(k * 977.3) % 9000 - 300, (k * 613.7) % 8500]);
      return { rtd, shade: rtd ? probes.map(([x, z]) => lib.evoShadeAt(rtd, x, z)) : null, probes };
    },
    sdw: (b) => lib.parseEvoSdw(b),
    aiLine: (b) => lib.parseEvoAiLine(b),
    script: (b, name) => lib.parseEvoScript(b, name),
    lte: (b, name) => ({ isLite: lib.isEvoLite(b), lite: lib.isEvoLite(b) ? lib.parseEvoLte(b, name) : null }),
  };
}

/** The synthetic tree field: a height, a vegetation class and a blocked strip anyone can reproduce exactly. */
export const treeField = {
  heightAt: (x, z) => (x * 0.01 + z * 0.02) % 300,
  vegClassAt: (x, z) => (Math.floor(x / 32) + Math.floor(z / 32)) % 4,
  blocked: (x) => x > 4000 && x < 4200,
};

export function synthetic(ctx) {
  const { lib } = ctx;
  const R = runners(lib);
  const S = (handler, name, text, file = `${name}.TXT`) => ctx.synthetic(`${handler}--${name}`, latin1(text), () => R[handler](latin1(text), file), { name: file });

  // ---- .SIT
  const v6 = [
    "version", "6", "ASPEN.LVL", "Race Track Name", "Silverton Pass", "authorName", "TRI", "Track Race Type", "2",
    "!ambient sound,track length,weather mask", "3,12.5,7", "Track Logo .BMP file", "LOGO.BMP",
    "*** Boxes ***", "3",
    "Box 1 of 3 --------", "wPos", "1,2,3", "wOrient", "0,0.5,1.25", "model", " TREE.SMF ", "mass", "100", "bvel", "70,0,0",
    "p,q,r", "0,0,0", "!type,flags", "10,4", "priority", "1", "@sound effect entries", "", "", "#parent", "0",
    "$timePerFrame", "0.25", "%castShadowOnMe", "1",
    "box 2 OF 3", "wPos", "1,2", "model", "x.smf", "#parent", "1", "$timePerFrame", "abc",
    "Box 3 of 3", "type,flags", "x,2",
    "*** Vehicles ***", "2", "Vehicle 1 of 2 ----", "staticName", "\"CBLS24.TRK\"", "wPos", "4342.46,149.441,4429.95",
    "wOrient", "0,0,1.5", "ap.courseToFollow", "2", "Vehicle 2 of 2", "staticName", "B.TRK", "wPos", "1,2,3,4",
    "Vehicle 3 of 2", "staticName", "C.TRK",
    "*** Course ***", "c1Count,course_direction", "3,0",
    "***************************************** 1", "ctype,cspeed_type", "1,0", "cstart", "1,2,3", "cend", "4,5,6",
    "cdec_point,cspeed,lastentry", "1,2,3", "&cSpeedLimit,cTrackWidth", "60,32",
    "***************************************** 2", "cstart", "4,5,6", "cend", "7,8,9", "&cSpeedLimit,cTrackWidth", "70",
    "***************************************** 1", "cstart", "x", "cend", "1,1,1",
    "*** End ***",
  ].join("\r\n");
  S("sit", "v6", v6, "V6.SIT");
  const v7 = [
    "version", "7", "PEAK.LVL", "Race Track Name", "Pikes Peak", "Track Race Type", "3",
    "*** Boxes ***", "// boxTypeList", "2", "CCollide 4", "CTrain 2", "// boxCount", "3", "// Box name list", "1 CCollide",
    "// Box data list",
    "{ 1 CCollide", "  \"\"  // name", "  \"SK1PEIR.SMF\"  // staticName", "  41.1267,24.409,200 // size",
    "  10,20,30 // wPos", "  0,0,1 // wOrient", "  2 // parent", "  1 // castShadowOnMe", "  x // unknownField", "} CCollide",
    "{ 7 CTrain", "  \"T\" // name", "  1,2,3 // trainVelocity", "  5 // priority", "} CTrain",
    "{ CMystery", "  1,2,3 // wPos", "} CMystery",
    "*** Vehicles ***", "0",
    "#*** Paths ***", "pathCount", "2", "Path 1 of 2", "pointCount", "2", "type", "1", "direction", "0", "cycles", "3",
    "time", "600", "pauseTimeElapsed", "0", "t", "0.5", "tension", "0.1", "stopFlag", "1", "collisionType", "x", "object", "12",
    "Point 1 of 2", "wPos", "1,2,3", "wOrient", "0,0,1", "vel", "10", "time", "0", "pauseTime", "2", "segmentFlag", "1",
    "orientFlag", "1", "velFlag", "0", "followTerrainFlag", "1", "animationFlag", "0", "lightFlag", "0", "AIFlag", "1",
    "pointWavName", "NULL.WAV", "continuousWavName", "ENGINE.WAV",
    "Point 2 of 2", "wPos", "4,5", "vel", "abc",
    "Path 2 of 2", "object", "0",
  ].join("\n");
  S("sit", "v7", v7, "V7.SIT");
  for (const count of ["-1", "-2", "-9", "99999999999"]) S("sit", `v7-types${count}`, v7.replace("// boxTypeList\n2", `// boxTypeList\n${count}`), "V7.SIT");
  S("sit", "unterminated", ["version", "8", "X.LVL", "*** Boxes ***", "// Box data list", "{ 1 CCollide", "1,2,3 // wPos"].join("\n"), "U.SIT");
  S("sit", "no-data-list", ["version", "7", "X.LVL", "*** Boxes ***", "// boxCount", "4"].join("\n"), "N.SIT");
  S("sit", "no-boxes", ["version", "6", "X.LVL"].join("\n"), "B.SIT");
  S("sit", "bad-version", ["version", "x"].join("\n"), "BAD.SIT");
  S("sit", "mtm", ["WORLD\\TPARK.LVL", "1"].join("\n"), "MTM.SIT");
  S("sit", "header-only", "VERSION \r\n 99", "H.SIT");
  const types = [0, 2, 3, 6, 7, 2.5];
  ctx.synthetic("track-type--all", null, () => types.map((t) => lib.evoTrackTypeName(t)), { input: types });

  // ---- .SMF
  const smf = [
    "C3DModel", "4", "3", "1,250.5",
    "OPAQUE", "1", "1", "3,2,2,info", "1,0.25,32,0,1,\"TEX.RAW\"",
    "0,0,0,0,1,0,0,0", "1,0,0,0,1,0,1,0", "0,1,0,0,1,0,0,1",
    "1,0,0,0,1,0,0,0", "2,0,0,0,1,0,1,0", "0,2,0,0,1,0,0,1",
    "0,1,2", "0,1,5",
    "transpL", "0", "1", "1,0,1", "v1", "1,1,64,1,0,NULL", "\"BUMP.TIF\"", "1,2,3,4,5,6,7,8", "0,0,0",
    "LAST", "1", "1", "0,1,0", "1,1,1,0,0,",
  ].join("\r\n");
  S("smf", "v4", smf, "V4.SMF");
  S("smf", "v1", ["C3DModel", "1", "1", "G", "1", "1,1,0", "1,1,1,0,0,ROCK.RAW", "1,2,3,4,5,6,7,8"].join("\n"), "V1.SMF");
  S("smf", "short", ["C3DModel", "2", "3", "G", "1", "1", "0,1,0", "1,1,1,0,0,X"].join("\n"), "S.SMF");
  for (const [name, text] of [["magic", "C3D"], ["version", "C3DModel\n5\n1"], ["objects", "C3DModel\n1\n5000"], ["counts", "C3DModel\n1\n1\nG\n1\n-1,1,0\nm"], ["verts", "C3DModel\n1\n1\nG\n1\n2,1,0\nm\n1,2,3"], ["faces", "C3DModel\n1\n1\nG\n1\n1,1,2\nm\n1,2,3\n0,0,0"]]) {
    S("smf", `bad-${name}`, text, `${name}.SMF`);
  }
  const refs = ["", "NULL", "null.raw", " \"rock.tif\" ", "NULL.TIF", "a\"b", null];
  ctx.synthetic("smf-texture--all", null, () => refs.map((f) => lib.smfTextureReference(f)), { input: refs });

  // ---- .LVL and .WAT
  const lvl = [
    "// .LVL version", "1", "0", "aspen.raw", "aspen.clr", "aspen.tex", " sky.raw ", "wind.wav",
    "!waterHeight,waterTideHeight,waterTidePeriod", "274,2,30", "@waterR,waterG,waterB,waterOpacity", "10,20,30,128",
    "#detailTexture", " ", "$lightSourceVector", "1,2,3", "%vegTexture", "GRASS.RAW", "signature: 1234 // WARNING", "",
  ].join("\r\n");
  S("lvl", "full", lvl, "ASPEN.LVL");
  S("lvl", "short", ["x", "2"].join("\n"), "S.LVL");
  S("lvl", "bad", ["x", "y"].join("\n"), "B.LVL");
  S("wat", "full", ["VERSION", "1", "BASE NAME", "SKULL", "CYCLE SPEED", "0.1", "x", "SCALE", "0", "32", "SPEC ALPHA", "0.5"].join("\r\n"), "W.WAT");
  S("wat", "empty", "", "E.WAT");

  // ---- .TEX
  S("tex", "full", ["Version", "1", "textureCount,shadowTextureCount", "3,1", "100,1,GRASS.RAW", "", "205,0,A,B.RAW", "x,y,C.RAW", "bad", "0,0,SHADOW.RAW", "1,1,EXTRA.RAW"].join("\r\n"), "T.TEX");
  S("tex", "negative", ["Version", "1", "c", "-1,1", "1,1,A", "2,2,B"].join("\n"), "N.TEX");
  S("tex", "bad", ["Version", "1", "c", "3"].join("\n"), "B.TEX");

  // ---- .VEG
  const veg = [
    "Version", "6", "maxTrees", "5000", "treeModel", "tree1.smf", "TREE2.SMF", "", "tree4.smf", "treeTex", "trees.raw",
    "treeLine", "900.5", "treeMinDist2 Dense", "100", "treeMinDist2 Medium", "400", "treeMinDist2 Sparse", "1600",
    "treeSizeX,treeSizeY,treeBiasY", "10,20,1", "1,2", "3,4,5", "6,7,8", "whackTrees", "1", "grassTexture", "",
    "vegMinSize,vegMaxSize,vegBias", "1,2,0", "1,3,0", "1,4,0", "1,5,0", "vegiColorMin,vegiColorMax,scrubColor", "1,2,3",
    "treeGrid", "2", "1,2,3,200", "4,5,6", "treeGrid", "0", "treeGrid", "1", "7,8,9,10", "treeGrid", "x1",
    "treeGrid", "-4",
  ].join("\r\n");
  S("veg", "full", veg, "V.VEG");
  S("veg", "huge", ["treeGrid", "99999999"].join("\n"), "H.VEG");

  // ---- .RTD, .SDW
  const rtd = new Uint8Array(131072);
  for (let i = 0; i < rtd.length; i++) rtd[i] = (i * 37 + (i >> 7)) & 0xff;
  ctx.synthetic("rtd--pattern", rtd, () => R.rtd(rtd));
  ctx.synthetic("rtd--short", new Uint8Array(10), () => R.rtd(new Uint8Array(10)));
  const sdw = new Uint8Array(131072);
  for (let i = 0; i < sdw.length; i++) sdw[i] = (i * 13) & 0xff;
  ctx.synthetic("sdw--pattern", sdw, () => R.sdw(sdw));
  ctx.synthetic("sdw--short", new Uint8Array(4), () => R.sdw(new Uint8Array(4)));

  // ---- grass, rand, trees
  const rand = lib.evoRand(12345);
  ctx.synthetic("rand--12345", null, () => Array.from({ length: 20 }, () => rand()), { input: 12345 });
  ctx.synthetic("grass--default", null, () => lib.evoGrassPattern(), { input: { sizes: [], seed: 873 } });
  const sizes = [{ min: 1, max: 2 }, { min: 2, max: 5 }, { min: 0.5, max: 1 }];
  ctx.synthetic("grass--sizes", null, () => lib.evoGrassPattern(sizes, 99), { input: { sizes, seed: 99 } });
  ctx.synthetic("grass-count--all", null, () => [0, 1, 2, 3, 4, 5].flatMap((c) => [lib.evoGrassCount(c, false), lib.evoGrassCount(c, true)]), {});
  ctx.synthetic("grass-index--some", null, () => [[0, 0, 0], [5, 9, 17], [31, 7, 7], [3, -1, -9]].map(([t, x, z]) => lib.evoGrassIndex(t, x, z)), {});
  const values = { waterLevelFt: 20, maxTrees: 20000, treeLine: 250, minDistanceSquared: { sparse: 3000, medium: 900, dense: 200 }, biasY: [1, 2, 3, 4] };
  ctx.synthetic("trees--field", null, () => lib.evoGenerateTrees({ ...treeField, ...values }, 4242), { input: { values, seed: 4242 } });
  const noWater = { ...values, waterLevelFt: null, biasY: [5] };
  ctx.synthetic("trees--no-water", null, () => lib.evoGenerateTrees({ heightAt: treeField.heightAt, vegClassAt: treeField.vegClassAt, ...noWater }, 7), { input: { values: noWater, seed: 7, unblocked: true } });

  // ---- AI lines
  const ai = [
    "File Version:     12", "Driver Name:      Antigoon ", "Lap Time:         01m48s07ms", "Class: Class_3", "Point Count: 3",
    "3197.96, 167.77, 4351.55", "139.59", "8", "3198.5,168,4352", "x", "-1.5, -2,3", "12", "Weird: after", "1, 2, 3", "4.",
  ].join("\r\n");
  S("aiLine", "full", ai, "AI_11TRACK.TXT");
  S("aiLine", "empty", "", "E.TXT");
  const names = [["AI\\CLASS1\\AI_13ASPEN.TXT", "aspen"], ["ai/class2/ai_21aspen.txt", "ASPEN"], ["X\\AI\\CLASS3\\AI_32PEAK.TXT", "peak"], ["AI\\CLASS1\\AI_13ASPEN.TXT", "peak"], ["XAI\\CLASS1\\AI_13ASPEN.TXT", "aspen"], ["AI\\CLASS1\\AI_1ASPEN.TXT", "aspen"], ["AI\\CLASS1\\AI_13.TXT", ""]];
  ctx.synthetic("ai-name--cases", null, () => names.map(([n, s]) => lib.matchEvoAiLineName(n, s)), { input: names });
  const runs = [
    { start: [0, 0, 0], end: [100, 0, 0] }, { start: [100, 0, 0], end: [200, 0, 0] }, { start: [200, 0, 0], end: [300, 0, 0] },
    { start: [300, 0, 50], end: [300, 0, 300] }, { start: [0, 0, 500], end: [0, 0, 900] },
  ];
  const lines = [{ points: [[0, 0, 10], [150, 0, 5], [300, 0, 20], [320, 0, 100]] }];
  ctx.synthetic("lap-runs--cases", null, () => [lib.lapRuns(runs, lines).length, lib.lapRuns(runs, []).length, lib.lapRuns(runs.slice(0, 2), lines).length], { input: { runs, lines } });

  // ---- scripts
  const sc = [
    "objectsIntersect(boxc,vehicle1)                ->  startPathObject(9)",
    "foundSecret1 && !gaveSecret1  -> raise(gaveSecret1,forever); foundSecret(1); Message(\"Found, secret // 1\")",
    "co1 & co2 & !gaveComp -> raise(gaveComp,forever); giveMoney(16800) // a comment",
    "unlockObjective(1); unlockObjective(2)",
    "  // only a comment", "", "bad-condition -> ok()", "a -> not a call; f( g(1,2) , \"x,y\" )", "x ->", "f()",
    "Message(\"a -> b\")", "seen && has(\"x->y\") -> Message(\"c -> d\"); f()", "Message(\"open -> f()",
  ].join("\r\n");
  S("script", "full", sc, "TRACK.SC");

  // ---- .LTE: a stream made of literal codes (no repeats) decodes to its own bytes.
  const encode = (bytes) => {
    const bits = [];
    let count = 256, width = 8, previous = false;
    for (const byte of bytes) {
      const top = count - 1;
      let free = false;
      for (let b = width - 1; b >= 0; b--) {
        const mask = 1 << b;
        if (!free && (top & mask) === 0) continue;
        const v = (byte & mask) ? 1 : 0;
        bits.push(v);
        if (!v && !free) free = true;
      }
      if (previous) { if ((count & (count - 1)) === 0) width++; count++; }
      previous = true;
    }
    const out = new Uint8Array(Math.ceil(bits.length / 8));
    bits.forEach((v, i) => { if (v) out[i >> 3] |= 1 << (i & 7); });
    return out;
  };
  const hello = encode(latin1("LTE 1\nZONA\nversion\n6\n"));
  ctx.synthetic("lte--short", hello, () => R.lte(hello, "short.lte"));
  const lzw = encode(latin1("abcabcabcd"));
  ctx.synthetic("lzw--literal", lzw, () => lib.decodeEvoLzw(lzw));
  ctx.synthetic("lzw--bad", new Uint8Array([0xff, 0xff, 0xff, 0xff]), () => lib.decodeEvoLzw(new Uint8Array([0xff, 0xff, 0xff, 0xff])));
}

export function games(ctx) {
  const { lib } = ctx;
  const R = runners(lib);
  const evo = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)].filter((e) => EVO.has(e.game));
  const title = (e) => (e.entry ?? e.file).split(/[\\/]/).pop();
  const each = (regex, kind, run) => {
    for (const e of evo(regex)) ctx.fixture(e, kind, () => run(e.bytes, title(e)), { name: title(e) });
  };
  each(/\.SIT$/i, "evo-sit", R.sit);
  each(/\.SMF$/i, "evo-smf", R.smf);
  each(/\.LVL$/i, "evo-lvl", R.lvl);
  each(/\.WAT$/i, "evo-wat", R.wat);
  each(/\.TEX$/i, "evo-tex", R.tex);
  each(/\.VEG$/i, "evo-veg", R.veg);
  each(/\.RTD$/i, "evo-rtd", R.rtd);
  each(/\.SDW$/i, "evo-sdw", R.sdw);
  each(/(^|[\\/])AI[\\/].*\.TXT$/i, "evo-ai-line", R.aiLine);
  each(/\.SC$/i, "evo-script", R.script);
  each(/\.LTE$/i, "evo-lte", R.lte);
}
