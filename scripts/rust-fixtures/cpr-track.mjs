/*
  CART Precision Racing's track layer and car models: the .TRK road records and .TTX texture list (cpr/track), the
  road layer built from them with the track's centreline (cpr/road), and the .CMD high-detail car models (cpr/cmd),
  with the triangulation and wing packages their consumers use.

  Games: every .TRK, .TTX and .CMD in the cpr folder (archive entries and loose files). Synthetic kinds are
  "<handler>--<case>"; the Rust test (tests/cpr_track_fixtures.rs) dispatches on the part before "--".
*/
export const kinds = ["cpr-trk", "cpr-ttx", "cpr-cmd"];

const latin1 = (s) => Buffer.from(s, "latin1");

export function runners(lib) {
  return {
    trk: (b) => {
      const trk = lib.parseCprTrk(b);
      if (!trk) return { trk: null };
      const s = trk.surfaces;
      return {
        trk,
        closed: lib.cprTrackIsClosed(s),
        pairs: lib.cprSegmentPairs(s),
        visible: s.map((x) => lib.cprVisibleSlots(x)),
        degenerate: s.map((x) => Array.from({ length: 19 }, (_, lane) => lib.isDegenerateSlot(x, lane))),
        road: lib.buildCprRoad(s),
        roadCapped: lib.buildCprRoad(s, 5),
        centreline: lib.cprCentreline(s),
      };
    },
    ttx: (b) => lib.parseCprTtx(b),
    cmd: (b, name) => {
      const model = lib.parseCprCmd(b, name);
      const triangles = model.parts.map((part) => part.faces.map((face) => lib.cmdFaceTriangles(face.corners.map((c) => ({
        x: part.vertices[c.vertexIndex * 3], y: part.vertices[c.vertexIndex * 3 + 1], z: part.vertices[c.vertexIndex * 3 + 2],
      })))));
      return { model, triangles, wings: lib.cmdWingPackages(model.parts.map((p) => p.name)) };
    },
  };
}

/** A synthetic .TRK record: `points` 20 [x, alt, along] points, the rest filled in. */
function record({ along, walls = {}, offsets = null, types = null, texture = null }) {
  const pts = Array.from({ length: 20 }, (_, i) => [i * 12 - 114 + (i === 1 ? 0 : 0), 100 + i * 0.1, along]);
  // Points 0 and 1 collapsed, as Laguna's unused slots are.
  pts[1] = [...pts[0]];
  const offs = offsets ?? pts.map((p) => p[0]);
  const lines = ["pointCount", "20", "segmentCount", "19", "curveFlag", "1", "p", `${along},0,${along}`, "type"];
  for (let i = 0; i < 19; i++) lines.push(String(types?.[i] ?? (i >= 5 && i <= 7 ? 2 : i === 4 ? 1 : 0)));
  lines.push("plist", ...pts.map((p) => p.join(",")));
  lines.push("!texture");
  for (let i = 0; i < 19; i++) lines.push(texture?.[i] ?? `${(i * 4099) % 9000},262144,16384000,262144,16384000`);
  lines.push("wallType");
  for (let i = 0; i < 20; i++) lines.push(String(walls[i] ?? 0));
  lines.push("wallTexture");
  for (let i = 0; i < 20; i++) lines.push(`${4103 + i},${8199 + i},${12295},${3}`);
  lines.push("h", "0,1,0", "pointOffset", ...offs.map(String));
  lines.push("!altitude", "100", "grade", "0.01", "x", "%interpGrade", "0.02", "w", "48,50", "^heightOffset", ...pts.map(() => "0.5"));
  return lines;
}

export function synthetic(ctx) {
  const { lib } = ctx;
  const R = runners(lib);
  const S = (handler, name, text, file = null) => ctx.synthetic(`${handler}--${name}`, latin1(text), () => R[handler](latin1(text), file ?? name), file ? { name: file } : null);

  // A closed loop of six records (a hexagon), walls of every type, one record with a broken label at the end.
  const ring = [];
  for (let k = 0; k < 6; k++) {
    const angle = (k / 6) * Math.PI * 2;
    ring.push(record({ along: Math.round(Math.cos(angle) * 400 * 100) / 100, walls: { 2: k === 0 ? 7 : 3, 3: 1 + (k % 6), 16: 2, 17: 7, 19: 5 } }));
  }
  // A straight run: along grows, so the gap back is too long to close.
  const line = [0, 40, 80, 120].map((along) => record({ along, walls: { 4: 4, 15: 6 } }));
  const header = (n) => ["CRaceTrack.trackCount", String(n), "CRaceTrack.trackBackground", "LAGUNA.RAW", "CRaceTrack.scale", "1.5", "CRaceTrack.length", "11816.64"];
  S("trk", "ring", [...header(6), ...ring.flat()].join("\r\n"));
  S("trk", "line", [...header(5), ...line.flat(), "pointCount", "20", "segmentCount", "19", "curveFlag", "0", "p", "0", "nottype"].join("\n"));
  S("trk", "offsets", [...header(2), ...record({ along: 0, offsets: [-48, -48, -48, -36, -24, -24, -12, 0, 0, 0, 12, 24, 24, 36, 48, 48, 60, 60, 72, 72] }), ...record({ along: 50, offsets: [-30, -30, -20, -10, -10, -5, 0, 5, 10, 10, 20, 30, 30, 30, 30, 30, 30, 30, 30, 30], types: Array(19).fill(1) })].join("\n"));
  S("trk", "none", "hello\nworld\n");
  S("trk", "header-only", ["CRaceTrack.trackCount", "3", "CRaceTrack.length", "x"].join("\n"));

  S("ttx", "full", ["4", "art\\rd4a.raw,0", "ART/RD4B.RAW, 1 ", ",2", "art\\grass.raw", "art\\extra.raw,4"].join("\r\n"));
  S("ttx", "empty", "");

  const cmd = [
    "name", "Car", "lowDetailName", "car.bin", "lowDetailCenterZ", "-12", "material", "CAR.RAW",
    "partName", "BODY", "vertexCount", "5", "faceCount", "3", "center", "0,0,0", "angle", "0,0,0",
    "vertexList", "0,0,0", "256,0,0", "256,256,0", "0,256,10", "128,512,0",
    "normalList", "0,65536,0", "0,65536,0", "0,65536,0", "0,65536,0", "0,65536,0",
    "faceList", "41,4", "0,0,1,0", "0,0,0", "1,16711680,0", "2,16711680,16711680", "3,0,16711680",
    "41,3", "0,0,1,0", "0,0,0", "1,1,1", "4,2,2",
    "17,5", "0,0,1,0", "0,0,0", "1,0,0", "2,0,0", "4,0,0", "3,0,0",
    "partName", "LFWING", "vertexCount", "0", "faceCount", "0", "center", "1,2,3", "angle", "0,0.5,0", "vertexList", "normalList", "faceList",
    "partName", "LFWING1", "vertexCount", "0", "faceCount", "0", "center", "0,0,0", "angle", "0,0,0", "vertexList", "normalList", "faceList",
    "partName", "SPDFIN", "vertexCount", "0", "faceCount", "0", "center", "0,0,0", "angle", "0,0,0", "vertexList", "normalList", "faceList",
  ].join("\r\n") + "\x1a";
  S("cmd", "full", cmd, "CAR.CMD");
  const bad = (name, text) => S("cmd", `bad-${name}`, text, `${name}.CMD`);
  bad("label", "nome\nCar");
  bad("missing", "name");
  bad("count", ["name", "a", "lowDetailName", "b", "lowDetailCenterZ", "0", "material", "m", "partName", "P", "vertexCount", "1.5"].join("\n"));
  bad("corner", ["name", "a", "lowDetailName", "b", "lowDetailCenterZ", "0", "material", "m", "partName", "P", "vertexCount", "0", "faceCount", "1", "center", "0,0,0", "angle", "0,0,0", "vertexList", "normalList", "faceList", "41,2", "0,0,0,0"].join("\n"));
  bad("index", ["name", "a", "lowDetailName", "b", "lowDetailCenterZ", "0", "material", "m", "partName", "P", "vertexCount", "0", "faceCount", "1", "center", "0,0,0", "angle", "0,0,0", "vertexList", "normalList", "faceList", "41,3", "0,0,0,0", "0,0,0"].join("\n"));
  bad("tuple", ["name", "a", "lowDetailName", "b", "lowDetailCenterZ", "z"].join("\n"));

  const squares = [
    [{ x: 0, y: 0, z: 0 }, { x: 1, y: 0, z: 0 }, { x: 1, y: 1, z: 0 }, { x: 0, y: 1, z: 0 }],
    [{ x: 0, y: 0, z: 0 }, { x: 1, y: 0, z: 0 }, { x: 1, y: 1, z: 1 }, { x: 0, y: 1, z: 0 }],
    [{ x: 0, y: 0, z: 0 }, { x: 0, y: 0, z: 0 }, { x: 1, y: 1, z: 0 }, { x: 0, y: 1, z: 0 }],
    [{ x: 0, y: 0, z: 0 }, { x: 1, y: 0, z: 0 }, { x: 2, y: 1, z: 0 }, { x: 1, y: 2, z: 0 }, { x: 0, y: 1, z: 0 }],
  ];
  ctx.synthetic("faces--cases", null, () => squares.map((p) => lib.cmdFaceTriangles(p)), { input: squares });
  const wingNames = [["LFWING", "LFWING1", "RWING", "RWING1", "SPDFIN"], ["LFWING1"], ["RFWING", "RFWING1"], []];
  ctx.synthetic("wings--cases", null, () => wingNames.map((n) => lib.cmdWingPackages(n)), { input: wingNames });
  ctx.synthetic("roles--cases", null, () => [[0, 7], [3, 7], [5, 7], [0, 3]].map(([s, c]) => [lib.cprCheckpointRole(s, c), lib.isCprPitCheckpoint(lib.cprCheckpointRole(s, c))]), {});
  ctx.synthetic("texref--cases", null, () => [0, 4103, 12295, -1, 65535, 1.9e10].map((v) => [lib.cprTextureIndex(v), lib.cprTextureSlice(v), lib.cprTextureU(v)]), {});
}

export function games(ctx) {
  const { lib } = ctx;
  const R = runners(lib);
  const cpr = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)].filter((e) => e.game === "cpr");
  const title = (e) => (e.entry ?? e.file).split(/[\\/]/).pop();
  for (const e of cpr(/\.TRK$/i)) ctx.fixture(e, "cpr-trk", () => R.trk(e.bytes));
  for (const e of cpr(/\.TTX$/i)) ctx.fixture(e, "cpr-ttx", () => R.ttx(e.bytes));
  for (const e of cpr(/\.CMD$/i)) ctx.fixture(e, "cpr-cmd", () => R.cmd(e.bytes, title(e)), { name: title(e) });
}
