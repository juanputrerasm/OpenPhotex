/*
  Writing MTM2 levels (src/mtm/write.ts, without the truck manifests): the .SIT, its truck records and what "Save
  situation" replaces, the .LVL, the .TEX and .TTY lists, the empty side files and ground-box grids, and the .LTE.

  Synthetic kinds are named "<handler>--<case>". Inputs are in the options, as JSON, and the writer runs on what that
  JSON reads back as. A text result is `{ bytes, text }`: its digest, and its windows-1252 text to find a difference in.
  A "parsed" case's input is a SIT, read with parseMtmSit and written back through mtm2SitFromParsed.

  Games: every MTM2 .SIT/.SI2/.SI3 written back ("track-write-sit"; MTM1 and CPR ones record the refusal), every .TTY
  ("track-write-tty") and the .LTE of every MTM2 level's 8-bit terrain under its own sun ("track-write-lte").
*/
export const kinds = ["track-write-sit", "track-write-tty", "track-write-lte"];

const viaJson = (x) => JSON.parse(JSON.stringify(x));
const latin1 = (s) => Uint8Array.from(s, (c) => c.charCodeAt(0) & 0xff);
const decode = (bytes) => new TextDecoder("latin1").decode(bytes);
const shown = (bytes) => ({ bytes, text: decode(bytes) });

/** The live trucks and race clock put into a SIT's text, as UTF-8 bytes. */
const replaced = (lib, text, vehicles, raceTimes) => new TextEncoder().encode(lib.replaceSitVehicles(text, vehicles, raceTimes ? { raceTimes } : {}));

function rewrite(lib, bytes, { title, worldFt }) {
  const input = lib.mtm2SitFromParsed(lib.parseMtmSit(bytes, title, { worldFt }));
  return { written: lib.writeMtm2Sit(input), replaced: replaced(lib, decode(bytes), input.vehicles.slice(0, 2), [1.5, 2.25, 1e6]) };
}

const rest = (x, more = {}) => ({ position: [x, 10, 200], orient: [0, 0, 1.5], ...more });
const LIVE = {
  bvel: [1, -2.5, 60.5], rates: [0.01, 0.0000005, -0.3], gear: 5, autopilot: 1, cnumber: 7, damageCode: 0xc0000003,
  segments: 9, laps: 1, finished: 0, nextCheckpoint: 3, totalRaceTime: 101.25, fastestLap: 88.5, lapTimes: [88.5, 1e-7], checkpointTimes: [[20, 21.125, 22], []],
};
const FULL_STATE = {
  ...LIVE, frontAxle: [0.1, -0.2], rearAxle: [0.3, 0], frontOnGround: [1, -1.9], rearOnGround: [0, 1], apControl: [1, 2, 3], heli: [1.5, 0.25, 0.125, -4],
  heliPos: [100, 200, 300], staged: 2, bonusLaps: 1, dragTimer: 7.0625, lapTimes: Array.from({ length: 23 }, (_, i) => i + 0.1),
  checkpointTimes: Array.from({ length: 21 }, (_, i) => Array.from({ length: 22 }, (_, k) => i * k + 0.3)),
};
const TRUCKS = {
  rest: rest(1), named: rest(-2.005, { truckFile: "BIGFOOT.TRK", courseToFollow: 0 }), text: { position: ["1.5", "x", "-3.123456"], orient: ["0", "0.10", ""] },
  live: rest(5, { state: LIVE }), "live-full": { truckFile: "A.TRK", position: ["5.5", " 7 ", "0x10"], orient: ["junk", 1e21, -0.0000004], courseToFollow: 3, state: FULL_STATE },
  "live-negative-code": rest(5, { state: { ...LIVE, damageCode: -1 } }), "live-wide-code": rest(5, { state: { ...LIVE, damageCode: 2 ** 32 + 5 } }),
  slot: rest(6, { state: { ...LIVE, damageCode: null } }), "slot-full": rest(7, { state: { ...FULL_STATE, damageCode: null } }),
};

const BASE = {
  lvlName: "TEST.LVL", trackName: "Test Track", localeName: "Here", pictureBmp: "UI\\TESTS.BMP", iconBmp: "UI\\TESTL.BMP", descriptionTxt: "TEST.TXT",
  yourTruck: rest(100), vehicles: [], boxes: [], course: [], extendedCourses: [],
};
const model = (more = {}) => ({ position: [10, 20, 30], orient: [0, 0, 0.5], modelName: "ROCK.BIN", ...more });
const segment = (x, more = {}) => ({ start: [x, 0, 0], end: [x + 100, -1.005, 2.675], ...more });
const FOG = { w: 100, l: 200, h: 40, base: -2.5, vis: 300, color: [0.75, 0.78, 0.82], half: 8, edge: 20, top: 5, maxOp: 1, wmask: 511, round: 0.49, wisp: 0.8, wsize: 40, wspd: 3, bot: 0 };

const SITS = {
  minimal: BASE,
  header: {
    ...BASE, trackName: "Two\r\nlines, cut: " + "x".repeat(90), localeName: "Valpara\u00edso \u20ac", longitudeLatitude: "1,2", viewState: "1,2,3,4,5", raceTimes: "1.000000,2,3",
    controlFlags: "1,1,1,1,1", stageFlags: "1,1", flyByAvi: "12.5", announcerWav: "ANN.WAV", raceType: 3, redbookTrack: 0, ambientSound: 14, trackLength: 1234.565, weatherMask: 65535,
  },
  "length-text": { ...BASE, trackLength: "5000.000000", ambientLine: true },
  mtm1: { ...BASE, ambientLine: false, stadium: { placed: false, flag: 1, modelName: "OLDARENA.BIN" } },
  "line-ends": { ...BASE, localeName: "a\nb\r\nc\rd\r", lvlName: "" },
  unencodable: { ...BASE, trackName: "\u4e2d" },
  "high-bytes": { ...BASE, trackName: Array.from({ length: 64 }, (_, i) => String.fromCharCode(0xc0 + i)).join(""), localeName: "\u0081\u0178\u2122\xa0" },
  trucks: { ...BASE, yourTruck: TRUCKS.named, vehicles: Object.values(TRUCKS) },
  ramps: {
    ...BASE,
    ramps: [
      model(), model({ extents: [40, 20.005, 10] }), { position: [1, 2, 3], orient: [0, 0, 0] }, model({ modernRamp: [120, 0, 300] }), model({ modernRamp: [99.9, -5.5, 1000] }),
      model({ mass: 12.5, bvel: [1, 2, 3], rates: ["0.5", 0, 0] }), model({ mass: "7" }),
    ],
  },
  boxes: {
    ...BASE,
    boxes: [
      model({ type: 0 }), model({ type: 6, extents: ["5", 6, 7.129], mass: 1e-7 }), model({ type: 13, flags: 3, priority: 2, bvel: [1, 3, 2], rates: [0, 0.25, 0], hitSound: "HIT.WAV", loopSound: "" }),
      model({ type: 7, position: [1e21, 123456789.125, -0.001], orient: [0.125, 0.375, -0.005], modelName: "" }),
    ],
  },
  lights: {
    ...BASE,
    boxes: [
      model({ type: 12, light: [32, 20, 1, 1, 1, 2, 4, 90, 8, 2, 1, 0] }), model({ type: 12, light: ["80.000000", "10.000000", 1, 0.5, 0.25, "2", 6, 125, 10, 3.5, 1.25, 4, 1] }),
      model({ type: 12, light: [] }), model({ type: 12, light: [1, 2] }),
    ],
  },
  fog: { ...BASE, boxes: [model({ type: 14, fog: FOG }), model({ type: 14, light: [1], fog: { ...FOG, vis: 0.1, half: 1e9, wmask: -7.9, base: -0.00000001, bot: 1 / 3 } })] },
  arena: { ...BASE, stadium: { flag: 1, x: 120, z: 100.5, sx: 14, sz: 14, modelName: "ARENA.BIN" }, backdrop: { modelNames: ["BACK.BIN", "B2.BIN"] } },
  "arena-defaults": { ...BASE, stadium: { placed: true, flag: 0, modelName: "none" }, backdrop: { type: 2, modelNames: [] } },
  courses: {
    ...BASE, course: [segment(0), segment(100, { speedLimit: 40, trackWidth: "60", types: "2,1", speeds: "12,70.5,1" }), segment(200)], courseDirection: 1,
    extendedCourses: [null, [segment(1)], [], [segment(2), segment(3)], [segment(4)]], extendedCourseDirections: [1, 1],
  },
  "one-extended": { ...BASE, extendedCourses: [[segment(1)]] },
  "crush-and-cylinders": {
    ...BASE, cylinders: { count: 1, lines: ["*********************************************", "ipos", "1,2,3"] },
    topCrush: [
      { position: [300, 30, 400], position2: [300, 34, 400], orient: [0, 0, 0], modelName: "CPCRUB2.BIN", cabModelName: "CPCRUB1.BIN" },
      { position: [1, 2, 3], position2: [4, 5, 6], orient: [0, 0, 1], modelName: "", mass: 1500, bvel: [1, 2, 3], rates: [4, 5, 6] }, { position: [1, 2, 3], position2: [4, 5, 6], orient: [0, 0, 1], mass: "9" },
    ],
  },
};

const STAR = "*********************************************";
/** A hand-written SIT with values two and six decimals cannot hold, blocks on boxes of other types, and gaps. */
const PARSED = [
  "levels\\test.lvl", "!Race Track Name", "Valpara\u00edso", "!ambient sound,track length,weather mask", "3, 12000.5 ,511", "Track Race Type", "2",
  "$racetime, raceStartTime, dragDebugTimer", "1.5,2.5,abc", "viewmode,spotd,spotp,spoth,zoom", " 0,1,2,3,4 ",
  "*** Ramps ***", "2",
  STAR, "ipos", "-10.5, 20.1234567, 30.25", "theta,phi,psi", "1,2,1.5707963", "length,width,height", "10.5,20.5,3.123", "mass", "2", "p,q,r", "0,0,0", "Mramp front,centre,rear", "150,-4x",
  STAR, "ipos", "1,2,3", "model", "models\\ramp.bin",
  "*** Boxes ***", "5",
  STAR, "ipos", "1,2,3", "!type,flags", "6,3", "length,width,height", "64,8,8", "@sound effect entries", "HIT.WAV", "null.wav", "priority", "2", "bvel", "1,2", "mass", "0.1234567",
  STAR, "ipos", "4,5,6", "!type,flags", "12", "model", "LAMP.BIN", "Llight rad,hgt,r,g,b,glow,glowRad,coneLen,coneRim,coneBase,bright,aimOff,allWx", "5000,9,0.5,x,1,2.7,6,125,10,3.5,2.13,0,1",
  STAR, "ipos", "7,8,9", "!type,flags", "14,0", "Ffog w,l,h", "100,200,-5",
  STAR, "model", "NOWHERE.BIN", "!type,flags", "0,0", "Llight", "1,2",
  STAR, "ipos", "1e22,8,9e-9", "!type,flags", "5000000000,-1",
  "*** Cylinders ***", "2", "a", "b",
  "*** Top Crush ***", "2",
  STAR, "ipos", "10,0,10", "ipos2", "-12,1,-12", "theta,phi,psi", "0,90,0", "modelName", "MODELS\\CAR.BIN", "cabModelName", "null.bin", "mass", "1500", "bvel", "0,0,0", "p,q,r", "0,0,0",
  STAR, "ipos", "20,0,20", "theta,phi,psi", "0,45,0", "modelName", "MODELS\\CAR.BIN", "modelName", "A.BIN",
  "*** Course ***", "c1Count,course_direction", "2,1",
  `${STAR} 1`, "ctype,cspeed_type", "1", "cstart", "-5,1,5", "cend", "10,2,-10", "cdec_point,cspeed,lastentry", "0.5,30,1", "&cSpeedLimit,cTrackWidth", "45",
  `${STAR} 3`, "ctype,cspeed_type", "1,2", "cstart", "1,1,1", "cend", "2,2,2",
  "@*********** Extended Course Definitions *************", "4",
  "[Course 1]", "0,0", "[Course 2]", "1,1", STAR, "cstart", "3,3,3", "cend", "4,4,4", "&cSpeedLimit,cTrackWidth", "10,20", "[Course 3]", "0,1", "[Course 4]", "1,1", STAR, "cstart", "5,5,5",
  "*** Stadium ***", "!stadiumFlag,x,z,sx,sz,stadiumModelName", "1,10,20,4,5,models\\arena.bin",
  "*** Backdrop ***", "backdropType,backdropCount", "2,2", "names", "B1.BIN", "B2.BIN",
  "*** Your Truck (Not used anymore) ***", STAR, "truckFile", "PLAYER.TRK", "ipos", "1,2,3",
  "*** Vehicles ***", "3",
  STAR, "truckFile", " RAM.TRK ", "ipos", "-1,2,-3", "theta,phi,psi", "0,0,180", "!ap.courseToFollow", "1", "bvel", "1,2,3", "p,q,r", "4,5", "@damageCode", "-1", "***Lap time***", "30.5", "*****Checkpoint times*****", "1", "2",
  STAR, "truckFile", "", "ipos", "5,5,5", "bvel", "0,0,0.5", "faxle.rtire", "0,0", "***Lap time***", "0.1",
  STAR, "truckFile", "OTHER.TRK",
];

export function synthetic(ctx) {
  const { lib } = ctx;
  const W = (name, options, run) => { const o = viaJson(options); ctx.synthetic(name, null, () => run(o), o); };
  for (const [name, sit] of Object.entries(SITS)) W(`sit--${name}`, { sit }, (o) => shown(lib.writeMtm2Sit(o.sit)));
  for (const [name, truck] of Object.entries(TRUCKS)) W(`truck-lines--${name}`, { truck }, (o) => lib.sitTruckLines(o.truck));

  const parsed = {
    full: [PARSED.join("\r\n"), "T.SIT", 8192], v6: [PARSED.join("\n"), "WORLD\\T.SI3", 16384], bare: ["", "X.SI2", 8192],
    mtm1: ["A.LVL\r\n*** Course ***\r\n", "T.SIT", 8192], cpr: ["A.LVL\r\n^currentPitStop\r\n", "T.SIT", 8192],
    "size-form": ["A.LVL\n*** Top Crush ***\n1\n********\nipos\n1,2,3\nipos2\n4,5,6\ntheta,phi,psi\n0,0,0\nlength,width,height\n1,2,3\n", "T.SI2", 8192],
  };
  for (const [name, [text, title, worldFt]] of Object.entries(parsed)) {
    const bytes = latin1(text);
    ctx.synthetic(`parsed--${name}`, bytes, () => shown(lib.writeMtm2Sit(lib.mtm2SitFromParsed(lib.parseMtmSit(bytes, title, { worldFt })))), { title, worldFt });
  }

  const vehicles = [TRUCKS.live, TRUCKS.rest];
  for (const [name, options] of Object.entries({
    basic: { text: PARSED.join("\r\n") + "\r\n\r\n\r\n", vehicles, raceTimes: [123.5, 3, 0] }, "no-clock": { text: PARSED.join("\n"), vehicles },
    none: { text: PARSED.join("\r"), vehicles: [], raceTimes: [1, 2] }, middle: { text: "a\n *** Vehicles *** \n9\nx\n*** \n***  y\n  *** Boxes ***\n0\n\xe9\u4e2d\n  $racetime\n", vehicles: [TRUCKS.slot], raceTimes: [1e21] },
    "clock-last": { text: "*** Vehicles ***\n0\n*** X\n$racetime", vehicles: [], raceTimes: [1, 2, 3] }, "no-section": { text: "a\nb", vehicles },
  })) W(`replace--${name}`, options, (o) => lib.replaceSitVehicles(o.text, o.vehicles, { raceTimes: o.raceTimes }));

  const lvl = {
    descriptionTxt: "T.TXT", rawName: "T.RAW", clrName: "T.CLR", actName: "T.ACT", texName: "T.TEX", pupName: "T.PUP", aniName: "T.ANI", tdfName: "T.TDF",
    defName: "T.DEF", navName: "T.NAV", fogName: "T.FOG", lteName: "T.LTE", sunVector: [46333, -46333, 0], waterHeight: 77,
  };
  for (const [name, more] of Object.entries({
    defaults: {}, all: { line6: "Z.RAW", skyRawName: "SKY.RAW", skyActName: "SKY.ACT", musicName: "M.WAV", shadowIntensity: 23000, sunPosition: [1, 2.5, -3], sunIntensity: 0, levelValue: 1e21, waterHeight: -0.5 },
    unencodable: { rawName: "\u0100.RAW" },
  })) W(`lvl--${name}`, { lvl: { ...lvl, ...more } }, (o) => shown(lib.writeMtm2Lvl(o.lvl)));
  for (const [name, names] of Object.entries({ none: [], two: ["GRASS.RAW", "ROAD\xe9.RAW"], unencodable: ["\u{1F600}"] })) W(`tex-list--${name}`, { names }, (o) => shown(lib.writeTexList(o.names)));
  for (const [name, entries] of Object.entries({
    none: [], some: [{ name: "GOLFGRAS.RAW", value: 608 }, { name: "A,B", value: -101.9 }, { name: "", value: 0.9 }, { name: "BIG", value: 1e21 }],
  })) W(`tty--${name}`, { entries }, (o) => shown(lib.writeTty(o.entries)));
  W("empty-list--all", {}, () => shown(lib.writeEmptyList()));
  for (const [name, o] of Object.entries({ stock: { gridSize: 256, depth: 8 }, v6: { gridSize: 512, depth: 16 }, small: { gridSize: 4, depth: 16 } })) W(`empty-grids--${name}`, o, () => lib.emptyGroundBoxGrids(o.gridSize, o.depth));

  let seed = 5;
  const random = () => ((seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0) / 4294967296);
  const heights = (n, max, step = 1) => Array.from({ length: n * n }, () => Math.floor((random() * max) / step) * step);
  for (const [name, o] of Object.entries({
    flat: { raw: heights(4, 1), sun: [46333, -46333, 0], cells: 4 }, rough: { raw: heights(16, 256), sun: [46333, -30000, 2000], cells: 16 }, west: { raw: heights(16, 20), sun: [-46333, -46333, 0], cells: 16 },
    fraction: { raw: heights(16, 90, 1 / 128), sun: [-0.3, 1, -0.7], cells: 16 }, "no-sun": { raw: heights(8, 60), sun: [0, -1, 0], cells: 8 }, one: { raw: [9], sun: [1, 1, 1], cells: 1 },
    odd: { raw: heights(6, 60), sun: [3, 0, 4], cells: 6 }, length: { raw: [1, 2, 3], sun: [1, 1, 1], cells: 2 }, large: { raw: heights(64, 40, 1 / 16), sun: [12345, -46333, 54321], cells: 64 },
  })) W(`lte--${name}`, o, (x) => lib.buildMtm2Lte(x.raw, x.sun, x.cells));
}

export function games(ctx) {
  const { lib } = ctx;
  const items = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)];
  for (const e of items(/\.SI[T23]$/i)) {
    const options = { title: (e.entry ?? e.file).replace(/^.*[\\/]/, ""), worldFt: 8192 };
    let origin = null;
    try { origin = lib.parseMtmSit(e.bytes, options.title).origin; } catch { /* the level group records it */ }
    if (origin === "MTM2" || e.game === "mtm1" || e.game === "cpr") ctx.fixture(e, "track-write-sit", () => rewrite(lib, e.bytes, options), options);
  }
  for (const e of items(/\.TTY$/i)) ctx.fixture(e, "track-write-tty", () => lib.writeTty(lib.parseTty(e.bytes)));
  for (const e of ctx.entries(/\.LVL$/i)) {
    if (e.game !== "mtm2") continue;
    const lvl = lib.parseMtmLvl(e.bytes);
    const raw = lvl && e.archive.entries.find((r) => lib.normalizePodPath(r.name) === `DATA/${lib.podPathTitle(lvl.rawName)}`);
    if (!raw || raw.length !== 65536 || !lvl.sunVector?.every(Number.isFinite)) continue;
    const bytes = lib.readPodEntry(e.podBytes, raw);
    ctx.fixture({ game: e.game, pod: e.pod, entry: raw.name, index: raw.index, bytes }, "track-write-lte", () => lib.buildMtm2Lte(bytes, lvl.sunVector), { sun: lvl.sunVector });
  }
}
