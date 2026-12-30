/*
  The TV family's side files that the "tv" group leaves out: tunnels (.TNL tv/tnl, .TDF tv/tdf), powerups (.PUP tv/pup),
  Hellbender's quakes (.QKE tv/hb-qke), briefings (.TXT tv/hb-briefing) and cavern (.RA2/.RA3/.CL1
  terrain/hb-underground), the name tables (tv/tables), and the CPR track and road functions on records no .TRK of the
  "cpr-track" group holds (short sections, missing walls, open ends).

  Synthetic kinds are named "<handler>--<case>". Game kinds are read from the tv, tf and hb folders only; an entry's
  origin and grid size follow its game.
*/
export const kinds = ["tv-tnl", "tv-tdf", "tv-pup", "hb-qke", "hb-briefing", "hb-cavern"];

const latin1 = (s) => Buffer.from(s, "latin1");
const text = (lines, eol = "\r\n") => lines.join(eol) + eol;

/* The parsed tunnel, and the geometry of its first, middle and last segments. */
function tnlRun(lib, bytes) {
  const tunnel = lib.parseTvTunnel(bytes);
  const n = tunnel?.segments.length ?? 0;
  const at = [...new Set([0, n >> 1, n - 1])].filter((i) => i >= 0 && i < n);
  return { tunnel, geometry: at.map((i) => ({ i, of: lib.tunnelSegmentGeometry(tunnel.segments[i]) })) };
}

/* ---- synthetic inputs */

const segment = (sides, { open = 0, type = 0, head = null, ringA = ["0,65536,0", "3200,1024"], ringB = ["0,65536", "3200,1024"] } = {}) => [
  head ?? `8192,4096,8448,4096,${sides}`, ...ringA, ...ringB, "65535", "1", String(open), String(type), "1",
  ...Array.from({ length: Math.max(0, Math.min(sides, 70)) }, (_, k) => String(k + 2)), "0", "65535", "32768",
];
const tnl = (segments, count = segments.length) => text([String(count), ...segments.flat()]);

const tunnelRecord = (o = {}) => [
  o.name ?? "alien-t1.lvl", o.entrance ?? "1048576,32768,2097152", o.exit ?? "-1048576,65536,0", o.logic ?? "1", "ground1.raw", "door1.raw",
  o.exitLogic ?? "3", "ground2.raw", "door2.raw", o.chamber ?? "1",
];
const tdf = (records, count = records.length) => text([String(count), ...records.flat()]);

const ground = (n, o = {}) => [
  `------- Ground Quake Entry ${n}-------`, o.mode ?? "3", o.limits ?? "1280,0", o.cells ?? "4,5,6,7,2", "1,2,3,4", o.times ?? "0,65536,131072,65536,0",
  o.end ?? "1,0,1,2", ...(o.sounds ?? ["up.wav", "NULL", "null", "Top.Wav", "NULL"]), o.infoLabel ?? "!--Additional quake info--", o.info ?? "5",
];
const box = (n, o = {}) => [
  `-------- Box Quake Entry ${n} --------`, "1", "-17920,-25344", o.cell ?? "10,88,2", "86,0,0,0", "1,196608,0,65536,196608", o.end ?? "0,1,0,1,4",
  "3-0UDOOR.WAV", "1-0DDOOR.WAV", "NULL", "NULL", "NULL", "!--Additional quake info--", "0",
  o.switchLabel ?? "@--Box quake switch info--", o.flag ?? "1", ...(o.textures ?? ["MESWTCH1.RAW", "null"]),
];
const GROUND = "-------- Ground Quake Count -------", BOX = "-------- Box Quake Count --------";
const qke = (grounds, boxes, groundCount = grounds.length, boxCount = boxes.length) =>
  text([GROUND, String(groundCount), ...grounds.flat(), BOX, String(boxCount), ...boxes.flat()]);

/* A CPR record with what the road functions read; the rest is empty. */
const surface = (o) => ({
  curveFlag: 0, anchor: [], segmentTypes: [], points: [], textureIndexes: [], textureCoordinates: [], wallTypes: [], wallTextures: [],
  normal: [0, 0, 0], pointOffsets: [], altitude: 0, grade: 0, interpolatedGrade: 0, width: 0, interpolatedWidth: 0, heightOffsets: [], ...o,
});

/** One .TRK record with `points` cross section points, `edit` applied to its lines. */
function trkRecord(along, points, { segments = points - 1, walls = {}, edit = (l) => l } = {}) {
  const list = (n, f) => Array.from({ length: n }, (_, i) => String(f(i)));
  return edit([
    "pointCount", String(points), "segmentCount", String(segments), "curveFlag", "1", "p", `0,5,${along}`,
    "type", ...list(segments, (i) => i % 3), "plist", ...list(points, (i) => `${i * 10},5,${along}`),
    "!texture", ...list(segments, (i) => `${i | 0x2000},262144,16384000,262144,16384000`), "wallType", ...list(points, (i) => walls[i] ?? 0),
    "wallTexture", ...list(points, () => "7,4103,4103,4103"), "h", "0,1,0", "pointOffset", ...list(points, (i) => (i === 1 ? 0 : i * 10)),
    "!altitude", "5", "grade", "0.5", "%interpGrade", "0.25", "w", "30,32", "^heightOffset", ...list(points, () => 0),
  ]);
}
const swap = (from, to) => (lines) => lines.map((l) => (l === from ? to : l));

function roadRun(lib, s, textureCount) {
  return {
    closed: lib.cprTrackIsClosed(s), pairs: lib.cprSegmentPairs(s), visible: s.map((x) => lib.cprVisibleSlots(x)),
    degenerate: s.map((x) => Array.from({ length: 21 }, (_, lane) => lib.isDegenerateSlot(x, lane))),
    road: textureCount === null ? lib.buildCprRoad(s) : lib.buildCprRoad(s, textureCount), centreline: lib.cprCentreline(s),
  };
}

export function synthetic(ctx) {
  const { lib } = ctx;
  const S = (name, s, run, options = null) => { const b = latin1(s); ctx.synthetic(name, b, () => run(b), options); };
  const W = (name, options, run) => ctx.synthetic(name, null, run, options);

  // ---- TNL
  const good = segment(6);
  const without = (lines, i) => lines.filter((_, k) => k !== i);
  const changed = (lines, i, v) => lines.map((l, k) => (k === i ? v : l));
  for (const [name, s] of Object.entries({
    good: tnl([good, segment(4, { open: 1, type: 2 }), segment(8, { ringA: ["-5461,70000,9", "100,200"], ringB: ["30000,-30001", "-5,0"] })]),
    lf: tnl([good]).replaceAll("\r\n", "\n"), cr: tnl([good]).replaceAll("\r\n", "\r"),
    "blank-lines": tnl([good]).replaceAll("\r\n", "\r\n \r\n\r\n") + "\x1a", spaces: tnl([changed(good, 0, " 1 , 2,\t3,4 , 6 ")]),
    empty: "", blank: "\r\n\r\n", "count-0": "0\r\n", "count-90": tnl([good], 90), "count-91": tnl([good], 91), "count-neg": "-1\r\n", "count-junk": "x\r\n",
    "count-list": "1,2\r\n" + text(good), "count-list-junk": "1,x\r\n" + text(good), "count-trail": "1abc\r\n" + text(good),
    "short-file": tnl([good], 2), extra: tnl([good, good], 1), "cut-tail": tnl([good.slice(0, -1)]), "cut-textures": tnl([good.slice(0, 12)]),
    "head-4": tnl([changed(good, 0, "1,2,3,4")]), "head-6": tnl([changed(good, 0, "1,2,3,4,6,9")]), "head-junk": tnl([changed(good, 0, "1,2,3,4,6,x")]),
    "angle-1": tnl([changed(good, 1, "5")]), "radius-1": tnl([good, changed(good, 2, "5")]), "single-junk": tnl([changed(good, 6, "x")]),
    "single-list": tnl([changed(good, 7, "2,3")]), "texture-junk": tnl([changed(good, 12, "x")]), "tail-junk": tnl([changed(good, 17, "?")]),
    "line-gone": tnl([without(good, 3)]),
    "sides-0": tnl([segment(0)]), "sides-1": tnl([segment(1)]), "sides-64": tnl([segment(64)]), "sides-65": tnl([segment(65)]), "sides-neg": tnl([segment(-1)]),
    "open-all": tnl([segment(4, { open: 4 })]), "open-over": tnl([segment(4, { open: 9 })]), "open-neg": tnl([segment(4, { open: -3 })]),
    huge: tnl([changed(good, 2, "99999999999999999999,-99999999999999999999")]), infinite: tnl([changed(good, 2, "9".repeat(400) + ",1")]),
  })) S(`tnl--${name}`, s, (b) => tnlRun(lib, b));
  W("tnl--constants", null, () => [lib.TUNNEL_MAX_SEGMENTS, lib.TUNNEL_SEGMENT_LENGTH, lib.TUNNEL_UNIT]);

  // ---- TDF
  for (const [name, [s, grid, origin]] of Object.entries({
    tv: [tdf([tunnelRecord(), tunnelRecord({ name: " B.LVL ", logic: "0", exitLogic: "2", chamber: "0" })]), 256, "TV/F3"],
    hb: [tdf([tunnelRecord({ entrance: "524288,-65536,1048576" })]), 128, "HB"], "grid-0": [tdf([tunnelRecord()]), 0, "HB"],
    "origin-other": [tdf([tunnelRecord()]), 100, "hb"], "logic-odd": [tdf([tunnelRecord({ logic: "4", exitLogic: "-1", chamber: "-0" }), tunnelRecord({ logic: "x", exitLogic: "", chamber: "2" })]), 256, "TV/F3"],
    "count-over": [tdf([tunnelRecord()], 3), 256, "TV/F3"], "count-under": [tdf([tunnelRecord(), tunnelRecord()], 1), 256, "TV/F3"],
    "count-1024": [tdf([tunnelRecord()], 1024), 256, "TV/F3"], "count-1025": [tdf([tunnelRecord()], 1025), 256, "TV/F3"], "count-neg": ["-1\r\n", 256, "TV/F3"], "count-junk": ["x\r\n", 256, "TV/F3"],
    "not-lvl": [tdf([tunnelRecord(), tunnelRecord({ name: "x.tnl" })]), 256, "TV/F3"], "entrance-bad": [tdf([tunnelRecord({ entrance: "1,2" })]), 256, "TV/F3"], "exit-bad": [tdf([tunnelRecord({ exit: "1,,3" })]), 256, "TV/F3"],
    truncated: ["1\r\na.lvl\r\n1,2,3\r\n4,5,6", 256, "TV/F3"], "truncated-half": ["1\r\na.lvl\r\n1,2,3\r\n4,5,6\r\n2\r\ng.raw\r\n", 256, "TV/F3"],
    leading: ["\r\n \r\n" + tdf([tunnelRecord()]) + "0\r\n0\r\n\x1a", 256, "TV/F3"], empty: ["", 256, "TV/F3"], blank: ["\r\n\x1a", 256, "TV/F3"],
  })) S(`tdf--${name}`, s, (b) => lib.parseTunnelDefs(b, grid, origin), { gridSize: grid, origin });

  // ---- PUP
  const drops = ["1048576,32768,2097152,0", " -1 , -2 , -3 , 11 ", "0,0,0,12", "0,0,0,30,99", "524288,-65536,5,31", "1,2,3,-1", "1,2,3,13"];
  const pup = (lines, count = lines.length) => text([String(count), ...lines]);
  for (const [name, [s, grid, origin]] of Object.entries({
    tv: [pup(drops), 256, "TV/F3"], hb: [pup(drops), 128, "HB"], "grid-0": [pup(drops), 0, "HB"], "origin-other": [pup(drops), 100, ""],
    "types-tv": [pup(Array.from({ length: 13 }, (_, i) => `0,0,0,${i}`)), 256, "TV/F3"], "types-hb": [pup(Array.from({ length: 32 }, (_, i) => `0,0,0,${i}`)), 128, "HB"],
    "three-fields": [pup(["1,2,3,4", "1,2,3", "1,2,3,5"]), 256, "TV/F3"], "field-junk": [pup(["1,2,3,4", "1,x,3,4"]), 256, "TV/F3"], "field-trail": [pup(["1a,2b,3.9,4 5"]), 256, "TV/F3"],
    "field-infinite": [pup(["1,2,3,4", `${"9".repeat(400)},1,1,1`]), 256, "TV/F3"], "field-huge": [pup(["99999999999999999999,99999999999999999999,1,99999999999999999999"]), 256, "TV/F3"],
    "blank-inside": [pup(["1,2,3,4", "", "1,2,3,5"]), 256, "TV/F3"], "count-over": [pup(["1,2,3,4"], 9), 256, "TV/F3"], "count-under": [pup(["1,2,3,4", "1,2,3,5"], 1), 256, "TV/F3"],
    "count-8192": [pup(["1,2,3,4"], 8192), 256, "TV/F3"], "count-8193": [pup(["1,2,3,4"], 8193), 256, "TV/F3"], "count-neg": ["-2\r\n1,2,3,4", 256, "TV/F3"], "count-junk": ["z", 256, "TV/F3"],
    "count-only": ["1", 256, "TV/F3"], leading: ["\r\n\x1a\r\n" + pup(["1,2,3,4"]), 256, "TV/F3"], empty: ["", 256, "TV/F3"], blank: ["\r\n", 256, "TV/F3"],
  })) S(`pup--${name}`, s, (b) => lib.parsePowerups(b, grid, origin), { gridSize: grid, origin });

  // ---- QKE
  for (const [name, s] of Object.entries({
    full: qke([ground(1), ground(2, { limits: "-100,33", end: "2,0,0,0,7,8" })], [box(1), box(2, { flag: "0", textures: ["NULL", "NULL"] })]),
    "ground-only": text([GROUND, "1", ...ground(1)]), "ground-only-extra": text([GROUND, "1", ...ground(1), "9"]), "box-only": qke([], [box(1)]),
    "zero-zero": qke([], []), "labels-case": qke([ground(1)], [box(1)]).replace(/^(.*-.*Q.*)$/gm, (l) => l.toUpperCase()), "blank-lines": qke([ground(1)], [box(1)]).replaceAll("\r\n", "\r\n\r\n") + "\x1a",
    "no-entry-labels": qke([ground(1).slice(1)], [box(1).slice(1)]), "no-count": "0\r\n", "tv-table": "1\r\n5,6\r\n", "count-junk": text([GROUND, "x"]), "count-neg": text([GROUND, "-1"]), "count-missing": GROUND,
    "count-label": text([GROUND, BOX, "0"]), "ground-over": qke([ground(1)], [box(1)], 2), "ground-under": qke([ground(1), ground(2)], [box(1)], 1), "box-over": qke([], [box(1)], 0, 3), "box-under": qke([], [box(1), box(2)], 0, 1),
    "box-count-missing": text([GROUND, "0", BOX]), "box-count-junk": text([GROUND, "0", BOX, "x"]), "box-count-neg": text([GROUND, "0", BOX, "-4"]),
    "ground-limits-1": qke([ground(1), ground(2, { limits: "5" })], [box(1)]), "ground-cells-4": qke([ground(1, { cells: "1,2,3,4" })], []), "ground-end-3": qke([ground(1, { end: "1,2,3" })], []),
    "ground-junk": qke([ground(1, { times: "1,2,x,4,5" })], []), "ground-sounds-4": qke([ground(1, { sounds: ["A", "B", "C", "D"] })], []), "ground-no-info": qke([ground(1, { infoLabel: "!--info--" })], []), "ground-info-junk": qke([ground(1, { info: "none" })], []),
    "box-cell-2": qke([], [box(1), box(2, { cell: "1,2" })]), "box-end-4": qke([], [box(1, { end: "1,2,3,4" })]), "box-no-switch": qke([], [box(1, { switchLabel: "switch" })]), "box-flag-junk": qke([], [box(1, { flag: "x" })]), "box-textures-1": qke([], [box(1, { textures: ["A.RAW"] })]),
    "extra-values": qke([ground(1, { mode: "3,4", limits: "1,2,3", cells: "1,2,3,4,5,6", info: "7,8" })], []), empty: "", blank: "\r\n \r\n",
  })) S(`qke--${name}`, s, (b) => lib.parseHbQuakes(b));
  W("qke--constants", null, () => lib.HB_QUAKE_HEIGHT_UNIT);

  // ---- briefing
  for (const [name, s] of Object.entries({
    good: "globe.bin\r\nroidg1.raw\r\nPLANET: Snow City\r\nMISSION: Freedom\r\nText\r\n.\r\n", lf: "a\nb\nAREA : X: Y \nOBJECTIVE:Z\n", "three-lines": "a\r\nb\r\nPLANET: X", "four-lines": "a\r\nb\r\nPLANET: X\r\n",
    "heading-only": "a\r\nb\r\nPLANET: X\r\nnothing\r\n", "mission-only": "a\r\nb\r\n:X\r\nM: Y\r\n", "no-values": "a\r\nb\r\nPLANET:\r\nMISSION:  \r\n", "no-labels": "a\r\nb\r\n : x\r\nplain\r\n",
    accents: "a\r\nb\r\nPLAN\xc8TE:\xa0\xc9t\xe9\x85\r\nM\x1a: Y\x1a\r\n", empty: "", blank: "\r\n\r\n\r\n\r\n",
  })) S(`briefing--${name}`, s, (b) => lib.parseHbBriefing(b));

  // ---- cavern: the input is .RA2, .RA3 and .CL1 joined, cut by `lengths` (null for a missing file)
  const grid = (n, f) => Uint8Array.from({ length: n }, (_, i) => f(i));
  const flat = grid(16, () => 10);
  const one = grid(16, (i) => (i === 0 ? 12 : i === 5 ? 30 : 10));
  const caverns = {
    one: [flat, one, grid(64, (i) => i * 3), 4], narrow: [flat, one, grid(32, (i) => i * 5), 4], "narrow-long": [flat, one, grid(63, (i) => i * 5), 4],
    "wide-long": [flat, one, grid(70, (i) => i * 3), 4], "colours-short": [flat, one, grid(31, () => 9), 4], "no-colours": [flat, one, null, 4], corners: [grid(16, (i) => i), grid(16, (i) => (i === 0 || i === 15 ? 200 : i)), null, 4],
    solid: [flat, flat, null, 4], "gap-2": [flat, grid(16, () => 12), null, 4], "gap-3": [flat, grid(16, () => 13), null, 4], inverted: [one, flat, null, 4], unsigned: [grid(16, () => 100), grid(16, () => 200), null, 4],
    "no-floor": [null, one, null, 4], "no-ceiling": [flat, null, null, 4], "floor-short": [flat.subarray(0, 15), one, null, 4], "ceiling-short": [flat, one.subarray(0, 15), null, 4], long: [grid(20, () => 10), grid(18, () => 90), null, 4],
    "grid-3": [flat, one, grid(64, (i) => i), 3], "grid-1": [grid(1, () => 0), grid(1, () => 9), grid(4, (i) => i + 1), 1], "grid-0": [flat, one, null, 0], empty: [new Uint8Array(0), new Uint8Array(0), new Uint8Array(0), 4],
  };
  for (const [name, [a, b, c, n]] of Object.entries(caverns)) {
    ctx.synthetic(`cavern--${name}`, Uint8Array.from([...(a ?? []), ...(b ?? []), ...(c ?? [])]), () => lib.decodeHbUnderground(a, b, c, n),
      { gridSize: n, lengths: [a, b, c].map((x) => x?.length ?? null) });
  }
  W("cavern--bias", null, () => lib.HB_UNDERGROUND_BIAS);

  // ---- tables, asked at and around every index
  const at = [-1, -0, ...Array.from({ length: 45 }, (_, i) => i), 0.5, NaN, Infinity];
  W("tables--names", { at: at.map(String) }, () => ({
    tvPowerups: lib.TV_POWERUPS, hbPowerups: lib.HB_POWERUPS, logic: lib.TV_LOGIC_NAMES, weapons: lib.TV_WEAPON_NAMES, tunnelLogic: lib.TUNNEL_LOGIC_NAMES,
    tvPowerup: at.map((i) => lib.tvPowerup(i)), hbPowerup: at.map((i) => lib.hbPowerup(i)), tvLogicName: at.map((i) => lib.tvLogicName(i)), tvWeaponName: at.map((i) => lib.tvWeaponName(i)),
  }));
  W("cpr-tables--all", null, () => ({
    points: lib.CPR_POINT_NAMES, slots: lib.CPR_SLOT_NAMES, slotValues: [lib.CPR_SLOT_OFF_TRACK, lib.CPR_SLOT_CURB, lib.CPR_SLOT_ROAD], midpoint: lib.CPR_CROSS_SECTION_MIDPOINT,
    surfaces: lib.CPR_SURFACE_TYPES, walls: lib.CPR_WALL_TYPE_NAMES, indexMask: lib.CPR_TEXTURE_INDEX_MASK, slices: lib.CPR_TEXTURE_SLICE_COUNT, treeWall: lib.CPR_TREE_WALL,
    layers: Object.fromEntries(Object.entries(lib.CPR_WALL_LAYERS).map(([k, l]) => [k, l.map((x) => ({ part: x.part ?? null, fence: !!x.fence, units: x.units }))])),
    fences: lib.CPR_CATCH_FENCE_NAMES, courses: lib.CPR_COURSE_PURPOSES, roles: lib.CPR_CHECKPOINT_ROLES, panelFt: lib.CPR_WALL_PART_HEIGHT_FT,
  }));
  W("roles--all", null, () => [2, 3, 4, 7].map((count) => [-1, 0, 1, 2, 3, 4, 6].map((i) => { const role = lib.cprCheckpointRole(i, count); return [role, lib.isCprPitCheckpoint(role)]; })));

  // ---- .TRK and .TTX text the "cpr-track" group does not have
  const header = (n) => ["CRaceTrack.trackCount", String(n), "CRaceTrack.trackBackground", "test.raw", "CRaceTrack.scale", "0.999987", "CRaceTrack.length", "120.5"];
  const trk = (records, count = records.length) => text([...header(count), ...records.flat()]);
  const labels = ["pointCount", "segmentCount", "curveFlag", "p", "type", "plist", "!texture", "wallType", "wallTexture", "h", "pointOffset", "!altitude", "grade", "%interpGrade", "w", "^heightOffset"];
  for (const [name, s] of Object.entries({
    "three-points": trk([trkRecord(0, 3), trkRecord(40, 3)]), "tree-walls": trk([trkRecord(0, 20, { walls: { 0: 4, 2: 2, 17: 7 } }), trkRecord(40, 20, { walls: { 0: 4, 2: 7, 17: 1 } })]),
    ...Object.fromEntries(labels.map((l) => [`label-${l.replace(/\W/g, "")}`, trk([trkRecord(0, 4), trkRecord(40, 4, { edit: swap(l, "other") }), trkRecord(80, 4)])])),
    "one-width": trk([trkRecord(0, 3, { edit: swap("30,32", "30") })]), "count-over": trk([trkRecord(0, 3)], 9), "count-junk": trk([trkRecord(0, 3)], "x"), "count-0": trk([trkRecord(0, 3)], 0),
    "points-0": trk([trkRecord(0, 3, { edit: (l) => ["pointCount", "0", ...l.slice(2)] })]), "segments-more": trk([trkRecord(0, 3, { segments: 5 })]), "segments-over": trk([trkRecord(0, 3, { edit: (l) => [...l.slice(0, 3), "99999", ...l.slice(4)] })]),
    "segments-huge": trk([trkRecord(0, 3, { edit: (l) => [...l.slice(0, 3), "10000000000", ...l.slice(4)] })]), "points-over": trk([trkRecord(0, 3, { edit: (l) => ["pointCount", "99999", ...l.slice(2)] })]), "points-huge": trk([trkRecord(0, 3, { edit: (l) => ["pointCount", "10000000000", ...l.slice(2)] })]),
    truncated: text(trk([trkRecord(0, 3)]).split("\r\n").slice(0, -4)), "junk-values": trk([trkRecord(0, 3, { edit: (l) => l.map((x) => (/^\d+,5,0$/.test(x) ? "x, 1e2 " : x === "0,1,0" ? "1,2,3,4" : x)) })]),
    "no-count": "pointCount\r\n3\r\n", "count-last": "CRaceTrack.trackCount", "header-late": text([...header(1).slice(0, 2), ...trkRecord(0, 3), "CRaceTrack.scale", "2"]), "header-junk": text(["CRaceTrack.trackCount", "0", "CRaceTrack.scale", "x", "CRaceTrack.length", "-.5e1ft"]), empty: "",
  })) S(`trk--${name}`, s, (b) => lib.parseCprTrk(b));
  for (const [name, s] of Object.entries({
    plain: "3\r\nlagsand3.raw,3\r\nart\\tored.raw,0\r\nplain.raw\r\n", over: "9\r\na.raw,1,2\r\n", under: "1\na\nb\n", junk: "x\r\na.raw\r\n", neg: "-1\r\na\r\n", blank: "2\r\n\r\n \r\na.raw, 4x\r\nb.raw,\r\n",
  })) S(`ttx--${name}`, s, (b) => lib.parseCprTtx(b));

  // ---- the road functions on hand-made records
  const wide = (along, o = {}) => surface({
    points: Array.from({ length: 20 }, (_, i) => [i * 10 - 95, i, along]), pointOffsets: Array.from({ length: 20 }, (_, i) => i * 10 - 95), segmentTypes: Array(19).fill(2), textureIndexes: Array(19).fill(3), ...o,
  });
  const ringAt = (i, n) => { const a = (i / n) * Math.PI * 2; return [Math.cos(a) * 100, 0, Math.sin(a) * 100]; };
  const ring = Array.from({ length: 12 }, (_, i) => surface({ points: Array.from({ length: 20 }, () => ringAt(i, 12)) }));
  const lagunaOffs = [-51, -51, -51, -41, -20, -20, -10, 0, 0, 0, 0, 0, 0, 10, 20, 20, 35, 45, 45, 40];
  const lagunaTypes = [0, 0, 0, 0, 1, 2, 2, 1, 0, 0, 0, 1, 2, 2, 1, 0, 0, 0, 0];
  const laguna = (z, offs) => surface({ points: offs.map((o) => [o, 10, z]), pointOffsets: offs, segmentTypes: lagunaTypes });
  const walls = (at) => Array.from({ length: 20 }, (_, i) => at[i] ?? 0);
  for (const [name, [s, count = null]] of Object.entries({
    none: [[]], one: [[wide(0)]], two: [[wide(0), wide(300)]], ring: [ring], "ring-open": [ring.slice(0, 6)], "ring-ends-meet": [[...ring, ring[0]]],
    "back-too-far": [[wide(0), wide(10), wide(20), wide(30)]], "gap-behind": [[wide(0), wide(50), wide(20)]], "no-points": [[surface({}), wide(0), wide(10)]], "no-points-ring": [[...ring.slice(0, 11), surface({})]],
    laguna: [[laguna(0, lagunaOffs), laguna(30, lagunaOffs.map((o) => o + 5))]],
    "uneven-points": [[wide(0), wide(40, { points: wide(40).points.slice(0, 7) }), surface({ points: [[0, 0, 80]] }), wide(120)]],
    "short-points": [[surface({ points: [[1], [2, 3], [], [4, 5, 6]] }), surface({ points: [[1], [2, 3], [], [7, 8, 9]] })]], "same-points": [[surface({ points: [[1, 2, 3], [1, 2, 3], [1, 2], [1, 2]] }), surface({ points: [[1, 2, 9], [1, 2, 9], [1, 2], [1, 2]] })]],
    "texture-coordinates": [[wide(0, { textureCoordinates: [[5000, 65536, 131072, 196608, 262144], [7], [], [-1, 0, 0, 0, 0], [6, 1, 2]] }), wide(500)]], "texture-count": [[wide(0, { textureIndexes: [0, 1, 2, 3, 4098, 20000] }), wide(10)], 3], "texture-count-0": [[wide(0), wide(10)], 0],
    walls: [[wide(0, { wallTypes: walls({ 3: 1, 5: 2, 6: 3, 7: 4, 9: 5, 10: 6, 16: 3, 17: 7, 18: 99 }), wallTextures: Array.from({ length: 20 }, (_, i) => (i === 5 ? [] : i === 7 ? [4097] : [i, 4096 + i, 8192 + i, 12288 + i])) }), wide(10)], 12],
    "walls-left-only": [[wide(0, { wallTypes: walls({ 9: 1 }) }), wide(10)]], "walls-right-only": [[wide(0, { wallTypes: walls({ 10: 1 }) }), wide(10)]], "walls-short": [[wide(0, { wallTypes: [0, 2] }), wide(10)]],
    "walls-odd": [[wide(0, { wallTypes: walls({ 0: -1, 1: 8, 4: 0 }) }), wide(10)]],
    "centre-none": [[wide(0, { pointOffsets: Array.from({ length: 20 }, (_, i) => i + 1) }), wide(10, { pointOffsets: [] }), wide(20, { pointOffsets: [0] })]],
    "centre-types": [[wide(0, { segmentTypes: [] }), wide(10, { segmentTypes: Array(19).fill(0) }), wide(20, { segmentTypes: [0, 0, 0, 0, 0, 0, 0, 1, 2, 2, 2, 0, 2] }), wide(30, { segmentTypes: Array(9).fill(2) })]],
    "centre-first": [[wide(0, { pointOffsets: Array.from({ length: 20 }, (_, i) => i * 10) }), wide(10, { pointOffsets: Array.from({ length: 20 }, (_, i) => (i - 19) * 10) }), wide(20, { pointOffsets: [0, 0, 0, 5, -5, 9] })]],
  })) W(`road--${name}`, { surfaces: s, textureCount: count }, () => roadRun(lib, s, count));
}

export function games(ctx) {
  const { lib } = ctx;
  const items = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)].filter((e) => ["tv", "tf", "hb"].includes(e.game));
  const scale = (e) => (e.game === "hb" ? { gridSize: 128, origin: "HB" } : { gridSize: 256, origin: "TV/F3" });
  for (const e of items(/\.TNL$/i)) ctx.fixture(e, "tv-tnl", () => tnlRun(lib, e.bytes));
  for (const e of items(/\.TDF$/i)) { const o = scale(e); ctx.fixture(e, "tv-tdf", () => lib.parseTunnelDefs(e.bytes, o.gridSize, o.origin), o); }
  for (const e of items(/\.PUP$/i)) { const o = scale(e); ctx.fixture(e, "tv-pup", () => lib.parsePowerups(e.bytes, o.gridSize, o.origin), o); }
  // Terminal Velocity's and Fury3's .QKE is another format: it must read as null.
  for (const e of items(/\.QKE$/i)) ctx.fixture(e, "hb-qke", () => lib.parseHbQuakes(e.bytes));
  for (const e of items(/\.TXT$/i)) if (e.game === "hb") ctx.fixture(e, "hb-briefing", () => lib.parseHbBriefing(e.bytes));
  for (const e of ctx.entries(/\.RA2$/i)) {
    if (e.game !== "hb") continue;
    // The companions are named in the options: the port reads them from the same archive.
    const beside = (ext) => e.archive.entries.find((x) => x.name.toUpperCase() === e.entry.toUpperCase().replace(/RA2$/, ext));
    const ceiling = beside("RA3"), colours = beside("CL1");
    const read = (x) => (x ? lib.readPodEntry(e.podBytes, x) : null);
    ctx.fixture(e, "hb-cavern", () => lib.decodeHbUnderground(e.bytes, read(ceiling), read(colours), 128), { ceiling: ceiling?.index ?? null, colours: colours?.index ?? null, gridSize: 128 });
  }
}
