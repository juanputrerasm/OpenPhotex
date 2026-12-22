/*
  4x4 Evolution and CPR text formats: the Evo 2 parts list (evo/parts), Evo TRK manifests (evo/trk), the manifest
  dialect detection (truck/manifest) and CPR car setups (cpr/garage).

  Games: every PARTS.TXT, every .TRK and .CAR in every archive and loose under GAMES (through parseEvoTrk, which
  refuses the MTM and CPR ones, and parseTruckManifest), and every loose .GAR.

  Synthetic kinds are named "<handler>--<case>"; the Rust test (tests/evo_fixtures.rs) dispatches on the part before
  "--". A case with `options.text` passes that text instead of bytes (the TS readers take either). Game kinds are the
  handler names themselves.
*/
export const kinds = ["evo-parts", "evo-trk", "truck-manifest", "cpr-garage"];

const latin1 = (s) => Buffer.from(s, "latin1");

function partsRun(lib, input) {
  return lib.parseEvoParts(input);
}

function trkRun(lib, bytes, name) {
  return { isEvo: lib.isEvoTrk(bytes), trk: lib.parseEvoTrk(bytes, name) };
}

function manifestRun(lib, input, name) {
  const lines = lib.truckManifestLines(input);
  return { detected: lib.detectTruckManifest(lines), manifest: name === undefined ? lib.parseTruckManifest(input) : lib.parseTruckManifest(input, name) };
}

function garageRun(lib, input) {
  const setup = lib.parseCprGarage(input);
  const written = setup ? lib.writeCprGarage(setup) : null;
  return { setup, written, reparsed: written ? lib.parseCprGarage(written) : null };
}

export function synthetic(ctx) {
  const { lib } = ctx;
  const S = (name, bytes, run, options = null) => ctx.synthetic(name, bytes, run, options);
  const T = (name, text, run) => ctx.synthetic(name, null, () => run(text), { text });

  // ---- PARTS.TXT
  const parts = [
    "partCount\r\n2\r\n--- Part 1 ---\r\nName\r\n Big Tires \r\nCode\r\nBT1\r\nType\r\nTires\r\nCost\r\n1500\r\nAero Mod\r\n-0.5\r\n",
    "Brake Mod\r\n.25\r\nCG Mod\r\n1e2\r\nTire CF Mod\r\n0x10\r\nTorque Mod\r\nabc\r\nWeight Mod\r\n-0.1\r\nModels\r\nbt1.smf\r\n",
    "Notes\r\nTr\xe8s \x85 bien\r\n--- Part 2 ---\r\nName\r\nSecond\r\nCost\r\n\r\nType\r\n--- Part x ---\r\n",
    "--- Part 3 --- \r\nName\r\nnot a separator above\r\n--- Part 03 ---\r\nCost\r\nInfinity\r\n__proto__\r\nx\r\nName\r\nlast\r\nsignature: 1234 // x\r\nName\r\nafter\r\n",
  ].join("");
  S("parts--edge", latin1(parts), () => partsRun(lib, latin1(parts)));
  S("parts--none", latin1("partCount\n0\n"), () => partsRun(lib, latin1("partCount\n0\n")));
  S("parts--empty", latin1(""), () => partsRun(lib, latin1("")));
  S("parts--odd", latin1("--- Part 1 ---\nName"), () => partsRun(lib, latin1("--- Part 1 ---\nName")));
  S("parts--blank-label", latin1("--- Part 1 ---\nName\nA\n\nCost\n5\n--- Part 2 ---\nCode\nC2"), () => partsRun(lib, latin1("--- Part 1 ---\nName\nA\n\nCost\n5\n--- Part 2 ---\nCode\nC2")));
  T("parts--text-separators", "intro --- Part 1 --- Name\nNameValue\nCost\n7 --- Part 2 ---\nName\nB\n", (t) => partsRun(lib, t));

  // ---- Evo TRK
  const trk = [
    "version", "7", "truckName", "Test Truck", "truckModelBaseName", "body", "tireModelBaseName", "tire",
    "axleModelName", "NULL.BIN", "shockTextureName", "shock", "barTextureName", "NULL.RAW",
    "axlebarOffset", "1,2", "driveshaftPos", "x,1e1,.5", "faxle.rtire.static_bpos", "+2.385,-0.700,+5.360",
    "raxle.ltire.static_bpos", "1, 2 ,3,4", "sc[].pt", "1,2,3", "-1,-2,-3", "1,2,x", "Instrument Cluster", "NULL",
    "Number of Lights", "-0", "Light 2 type", "3x", "Light 2 body axis pos", "1,2,3", "Light 0 heading, pitch", "10,20",
    "Light 0 cone: len", "1,2,3, tex ", "Light 1 source: bmp", " LIGHT.RAW ", "Light 1 ms on, off", "100,x",
    "Light 1 unknown", "1", "xm.maxGear", "3", "xm.gear_ratio[] //rev,1,2,3", "-3.5", "4.1", "2.2",
    "xm.gearInertia[]", "1", "2", "3", "eng.torqueTableCount", "2.9", "eng.torqueTable[]", "100", "abc",
    "numStockParts", "-4", "stockPartList[]", "numColors", "2", "colorList[]", "0.5,0.6,0.7,255,128.5,0, NULL ", "1,2",
    "truckMake", "1999", "truckClass", "  ", "tuple", "1,2.5,-3e2", "mixed", "1,a", "scalar", " +5. ",
    "Wave File", "ENG.WAV", "B.wav", "C.WaV", "D.wavx", "toString", "valueOf", "__proto__", "1",
    "constructor", "hasOwnProperty", "list[]", "x", "signature: C89BC44E D3A8FB4D // WARNING", "trailing",
  ].join("\r\n");
  S("trk--edge", latin1(trk), () => trkRun(lib, latin1(trk), "EDGE.TRK"), { name: "EDGE.TRK" });
  const lights = [
    "version", "7", "Number of Lights", " 3.9", "Light 2 type", "3x", "Light 2 body axis pos", "1,2,3", "Light 0 heading, pitch", "10,20",
    "Light 0 cone: len", "1,2,3, tex ", "Light 1 source: bmp", " LIGHT.RAW ", "Light 1 ms on, off", "100,x", "Light 1 unknown", "1",
    "Light 007 type", "1", "Light 4 body axis pos", "1,2,3,4,5", "Light x type", "2", "Light 5type", "9", "Light 3 ms on", "",
  ].join("\n");
  S("trk--lights", latin1(lights), () => trkRun(lib, latin1(lights), "LIGHTS.TRK"), { name: "LIGHTS.TRK" });
  const trkCounts = ["version", "6", "numColors", "1e9", "colorList[]", "1,2,3", "xm.maxGear", "[2]", "xm.gear_ratio[]", "1", "2", "3", "xm.maxGear", "1,2", "xm.gearInertia[]", "9", "numStockParts", "Infinity", "stockPartList[]", " a ", "b"].join("\n");
  S("trk--counts", latin1(trkCounts), () => trkRun(lib, latin1(trkCounts), "COUNTS.TRK"), { name: "COUNTS.TRK" });
  // A count read from a one-element tuple and from a list: Number([2]) is 2, Number([1, 2]) NaN.
  const trkArr = ["version", "7", "xm.maxGear", "2", "xm.gear_ratio[]", "1", "2", "xm.maxGear", "xm.gearInertia[]", "5"].join("\n");
  S("trk--array-count", latin1(trkArr), () => trkRun(lib, latin1(trkArr), "ARR.TRK"), { name: "ARR.TRK" });
  for (const [name, text] of [["v8", "version\n8\n"], ["mtm", "MTM2 truckName\nX\n"], ["empty", ""], ["header-only", "VERSION \n 07x\n"], ["light-last", "version\n6\nLight 0 type"]]) {
    S(`trk--${name}`, latin1(text), () => trkRun(lib, latin1(text), `${name}.TRK`), { name: `${name}.TRK` });
  }

  // ---- Manifest detection
  const manifests = {
    evo: "version\n6\ntruckName\nEvo\n",
    car: "truckName\nCar\nHelmet name\nh.bin\n",
    "car-g": "gtruckName\nCar\npaceCarFlag\n1\n",
    mtm1: "truckName\nOld\ntruckModelName\nold.bin\n",
    mtm2: "MTM2 truckName\nBig\n",
    other: "hello\nworld\n",
    empty: "",
  };
  for (const [name, text] of Object.entries(manifests)) {
    S(`manifest--${name}`, latin1(text), () => manifestRun(lib, latin1(text), `${name}.TRK`), { name: `${name}.TRK` });
  }
  // MTM2.2's extension decides (truck/tr2.ts): parts under .TR2 only, and another header refused there.
  const tr2 = "MTM2.2 truckName\nBig\ntruckModelBaseName\nframe\ntruckPartModelBaseName\nhood\npartZones\n3,4\n";
  for (const [name, text, file] of [["tr2", tr2, "BIG.TR2"], ["tr2-as-trk", tr2, "BIG.TRK"], ["tr2-bad-header", manifests.mtm2, "big.tr2"], ["tr2-evo-lines", manifests.evo, "EVO.TR2"]]) {
    S(`manifest--${name}`, latin1(text), () => manifestRun(lib, latin1(text), file), { name: file });
  }
  S("manifest--default-name", latin1(manifests.evo), () => manifestRun(lib, latin1(manifests.evo)), {});
  T("manifest--text", "version\r\n7\r\ntruckName\r\nText ☃\r\n", (t) => manifestRun(lib, t, "TEXT.TRK"));

  // ---- CPR garage
  const garage = [
    "tireCompound", "1.6,2.4,-0.5,3", "tirePressure", "30, ,x,31,32,33", "brakeProportioning", "", "springRate", "1e4",
    "camber", "-0.05,-0.05,-0.03,-0.03", "steeringLock", "0.25,9", "wingType", "2.5,-2.5", "fuelAmount", "Infinity",
    "differentialType", "0x2", "pitLapMin,pitLapMax,pitFuelAmount,pitStopType", "10.4,20.6,15.123456789,1",
    "pitLapMin,pitLapMax,pitFuelAmount,pitStopType", "3", "leftMirrorAngle,rightMirrorAngle", "5", "gearRatio", "",
    "unknown", "1", "finalDriveRatio",
  ].join("\r");
  S("garage--edge", latin1(garage), () => garageRun(lib, latin1(garage)));
  S("garage--none", latin1("hello\r\nworld"), () => garageRun(lib, latin1("hello\r\nworld")));
  S("garage--mirrors-only", latin1("leftMirrorAngle,rightMirrorAngle\n1,2\n"), () => garageRun(lib, latin1("leftMirrorAngle,rightMirrorAngle\n1,2\n")));
  T("garage--text", "  fuelAmount \n\n12.5\nfuelAmount\n7", (t) => garageRun(lib, t));
  const setups = {
    stock: lib.cloneCprSetup(),
    odd: {
      ...lib.cloneCprSetup(), tireCompound: [-0.5, 0.5, 1.5, -2.5], brakeProportioning: -0.0000001, steeringLock: 1e21,
      fuelAmount: 123456789.1234565, gearRatio: [1e-7, -0, 2.0000005, 99.9999995, 1 / 3, 0.1 + 0.2],
      pitStops: [{ lapMin: 2.5, lapMax: -3.5, fuel: 0.0000005, type: 1e21 }], mirrorAngles: [-0, 1e-10],
    },
  };
  for (const [name, setup] of Object.entries(setups)) ctx.synthetic(`garage-write--${name}`, null, () => lib.writeCprGarage(setup), { setup });
}

export function games(ctx) {
  const { lib } = ctx;
  const sources = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)];
  for (const e of sources(/(^|[\\/])PARTS\.TXT$/i)) ctx.fixture(e, "evo-parts", () => partsRun(lib, e.bytes));
  for (const e of sources(/\.(TRK|CAR)$/i)) {
    const name = e.entry ?? e.file;
    ctx.fixture(e, "evo-trk", () => trkRun(lib, e.bytes, name), { name });
    ctx.fixture(e, "truck-manifest", () => manifestRun(lib, e.bytes, name), { name });
  }
  for (const e of ctx.looseFiles(/\.GAR$/i)) ctx.fixture(e, "cpr-garage", () => garageRun(lib, e.bytes));
}
