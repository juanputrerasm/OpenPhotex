/*
  TV family level files: the .LVL header (tv/lvl), .DEF definitions and placements (tv/def), .NAV navigation points
  for Terminal Velocity / Fury3 (tv/nav) and Hellbender (tv/hb-nav), and the coordinate scales they share
  (tv/coords).

  Synthetic kinds are named "<handler>--<case>"; the Rust test (tests/tv_fixtures.rs) dispatches on the part before
  "--". Game kinds are "tvlvl", "tvdef" and "tvnav", run over every .LVL, .DEF and .NAV under the games folder (any
  game: the readers never throw, so other games' files are coverage too).
*/
export const kinds = ["tvlvl", "tvdef", "tvnav"];

const latin1 = (s) => Buffer.from(s, "latin1");

const LVL_NAMES = [
  "briefingName", "rawOrTnlName", "clrName", "actName", "texName", "pupName", "aniName", "tdfName", "skyName",
  "skyActName", "defName", "navName", "lteName",
];

/* The parsed header, isNullAssetName of each name slot, and the fallback name for the entry. */
function lvlRun(lib, bytes, entry) {
  const lvl = lib.parseTvLvl(bytes);
  return {
    lvl,
    nulls: LVL_NAMES.map((k) => lib.isNullAssetName(lvl[k])),
    fallback: entry === null ? null : lib.tvLvlFallbackName(entry),
  };
}

/* The parsed .DEF, and defPlacementToEditor of every placement against its definition (null when the index names
   none) on both scales. */
function defRun(lib, bytes, scales = [[256, "TV/F3"], [128, "HB"]]) {
  const def = lib.parseDef(bytes);
  if (!def) return { def, editor: null };
  const editor = scales.map(([grid, origin]) => ({
    grid, origin,
    at: def.placements.map((pl) => {
      const d = def.definitions[pl.defIndex];
      return d ? lib.defPlacementToEditor(pl, d, grid, origin) : null;
    }),
  }));
  return { def, editor };
}

/* Both .NAV readers at the grid sizes the game uses (and 0, the default), and findStartPoint's pick. */
function navRun(lib, bytes) {
  const tv = lib.parseNavPoints(bytes, 256);
  const start = lib.findStartPoint(tv);
  return {
    tv, tv0: lib.parseNavPoints(bytes, 0), tv100: lib.parseNavPoints(bytes, 100),
    hb: lib.parseHbNavPoints(bytes, 128), hb0: lib.parseHbNavPoints(bytes, 0),
    start: start ? start.index : null,
  };
}

/* ---- synthetic inputs */

const TV_LVL = [
  "1", "null.txt", "alien-t1.tnl", "null.raw", "alien-t1.act", "alien-t1.tex", "alien-t1.qke", "alien-t1.pup",
  "alien-t1.ani", "alien-t1.tdf", "null.map", "null.act", "alien-t1.def", "null.nav", "alien.mod", "alien-t1.fog",
  "alien-t1.lte", "-46333,-46333,0", "32768", "-46333,-46333,0", "32768", "255", ";New story stuff", "null",
];

function lvlText(lines, eol = "\r\n") {
  return lines.join(eol) + eol;
}

const TV_DEF_RECORD = (header, desc) => [
  header, "1200000,128000,32768,8192,6", "1,1,5,11", "2,82,94,0,0,0,0,0,0", ";NewHit", "0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0",
  "!NewAtakRet", "40,24,0,0", desc, "#New2ndweapon", "0,0,0,2400000", "%SFX", "null", "null",
];
const HB_TAIL = ["null", ": Path to follow", "0", "= cannonDamage, laserDamage, missileDamage", "65536", "32768", "65536", "@ Friendly flag", "0", "{ Escape and destroy sound files", "null"];
const SHORT_RECORD = (header) => [header, "1,2,3", "4,5", "6", "7,8", "Data not available"];

const defText = (defs, placements, eol = "\r\n") =>
  [String(defs.length), ...defs.flat(), String(placements.length), ...placements].join(eol) + eol;

const navEntry = (type, xyz, desc, payload = []) => [String(type), xyz, desc, ...payload];
const navText = (entries, count = entries.length) => [String(count), ...entries.flat()].join("\r\n") + "\r\n";

const hbEntry = (type, xyz, desc, payload = [], o = {}) => [
  String(type), xyz, o.priLabel ?? "!priority,time", o.pri ?? "1,0", o.compLabel ?? "@Completion sound & completion text (39 chars max)",
  o.comp ?? "null", o.ignored ?? "null: line ignored", o.proxLabel ?? "; Proximity Sound file", o.prox ?? "null", desc, ...payload,
  ...(o.noTerm ? [] : ["-------------------------------------------------"]),
];
const hbText = (entries, count = entries.length) => [String(count), ...entries.flat()].join("\r\n") + "\r\n";

export function synthetic(ctx) {
  const { lib } = ctx;
  const S = (name, bytes, run, options = null) => ctx.synthetic(name, bytes, run, options);
  const W = (name, options, run) => ctx.synthetic(name, null, run, options);

  // ---- coords: numbers as strings so NaN and the infinities survive JSON.
  const xs = [0, 1, -1, 1048576, -1048576, 2 ** 28 - 1, -(2 ** 28), 35127296, -2105071345, 2147483647, -2147483648, 12345.5, NaN, Infinity];
  const ys = [0, -1, 32768, 8388608, -65536, 98304.5, NaN];
  const grids = [256, 128, 0, -5, 100, 3.5, NaN];
  const cases = [];
  for (let k = 0; k < 60; k++) cases.push([xs[k % xs.length], ys[(k * 3) % ys.length], xs[(k * 5 + 2) % xs.length], grids[(k * 7) % grids.length]]);
  const str = (a) => a.map(String);
  W("coords--scales", { cases: cases.map(str) }, () => ({
    unitsPerCell: lib.TV_UNITS_PER_CELL, unitsPerStep: lib.TV_UNITS_PER_HEIGHT_STEP,
    tv: cases.map(([x, y, z, g]) => lib.tvPlacementToEditor(x, y, z, g)),
    hb: cases.map(([x, y, z, g]) => lib.hbPlacementToEditor(x, y, z, g)),
    any: cases.map(([x, y, z, g], i) => lib.placementToEditor(x, y, z, g, ["HB", "TV/F3", "hb", ""][i % 4])),
    altitude: ys.map((y) => lib.tvHeightToAltitude(y)),
  }));
  const triples = ["1,2,3", " -4 , 5 ,6 ", "1,2", "1,2,3,4", "a,2,3", "1,,3", "7x,8y,9z", "", "+1,-0,  12", "1.9,2.5,-3.5", "\xa01,2,3", "99999999999999999999,1,1"];
  W("coords--triples", { lines: [...triples, null] }, () => [...triples, null].map((l) => lib.parseIntTriple(l)));
  W("coords--angle", null, () => lib.TR_ANGLE_TO_RAD);

  // ---- lvl
  const hbLvl = [...TV_LVL.slice(0, 22), "Hellbender Test Level", "!New ground additions", "1"];
  const lvlCases = {
    tv: lvlText(TV_LVL),
    "tv-lf": lvlText(TV_LVL, "\n"),
    "tv-cr": lvlText(TV_LVL, "\r"),
    hb: lvlText(hbLvl),
    "hb-spaced": lvlText([...TV_LVL, "  !New ground additions\t"]),
    "named": lvlText([...TV_LVL.slice(0, 22), "  Mission Two  "]),
    "name-null": lvlText([...TV_LVL.slice(0, 22), "NULL"]),
    "name-label": lvlText([...TV_LVL.slice(0, 22), "!label"]),
    "name-comment": lvlText([...TV_LVL.slice(0, 22), "; note"]),
    "name-blank": lvlText([...TV_LVL.slice(0, 22), "   "]),
    "name-last": TV_LVL.slice(0, 22).join("\r\n") + "\r\nLast",
    "exactly-21": TV_LVL.slice(0, 21).join("\r\n") + "\r\n",
    "exactly-22": TV_LVL.slice(0, 22).join("\r\n"),
    short: "1\r\nnull.txt\r\nmap.raw\r\n",
    empty: "",
    one: "x",
    paths: lvlText(["1", " art\\Sub\\Brief.TXT ", "maps/a.raw", "NULL.CLR", "null.act", "x.tex", "", "\\", "a\\b\\", ...TV_LVL.slice(9)]),
    "sun-junk": lvlText([...TV_LVL.slice(0, 17), "a,b,c", "x", "1,2", "  -7 apples", "0x10", "Name"]),
    "sun-partial": lvlText([...TV_LVL.slice(0, 17), "1,,3", "-0", "4,5,6,7", "99999999999999999999", "+12", "N"]),
    accents: lvlText([...TV_LVL.slice(0, 22), "\xe9t\xe9 \x80\x9f"]),
    eof: lvlText([...TV_LVL.slice(0, 22), "Name\x1a"]),
  };
  for (const [name, s] of Object.entries(lvlCases)) {
    const b = latin1(s);
    S(`lvl--${name}`, b, () => lvlRun(lib, b, null));
  }
  const nulls = ["NULL.RAW", "null.raw", "", "NULL", "NULL.", "A.RAW", " NULL.RAW", null];
  W("lvl--nulls", { names: nulls }, () => nulls.map((n) => lib.isNullAssetName(n)));
  const entries = ["LEVELS\\ALIEN.LVL", "levels/alien.lvl", "ALIEN", "A.LVL.LVL", "a\\b\\", "  x.lvl  ", "X.LVLX", ""];
  W("lvl--fallback", { entries }, () => entries.map((e) => lib.tvLvlFallbackName(e)));
  const detect = [["a", "!New ground additions"], ["!new ground additions"], [" \t!New ground additions \r"], []];
  W("lvl--detect", { lines: detect }, () => detect.map((l) => lib.detectTvLvlOrigin(l)));

  // ---- def
  const h1 = "7,0,263047,0,0,0,gull1.bin,cube.bin";
  const h2 = "10,0,400721,0,98304,51,navgun.bin,cube.bin";
  const pls = ["0,100,35127296,65536,13107200,0,0,54613", "1,50,-1048576,-32768,-2105071345,1,2,3"];
  const defCases = {
    tv: defText([TV_DEF_RECORD(h1, "CRAFT: GrayGull-1."), TV_DEF_RECORD(h2, "ARTILLERY: Flak.")], pls),
    hb: defText([[...TV_DEF_RECORD(h1, "Cryogenic Container."), ...HB_TAIL], [...TV_DEF_RECORD(h2, "Gun."), ...HB_TAIL]], pls),
    short: defText([SHORT_RECORD("1,2,3,4,5,6,a.txt,b.bin"), TV_DEF_RECORD(h2, "After short")], pls),
    "short-last": defText([TV_DEF_RECORD(h1, "First"), SHORT_RECORD("1,2,3,4,5,6,a.bin,b.bin")], pls),
    "short-only-numbers": defText([[h1, "1,2", "3", "null", "x.wav", "y.RAW", "%SFX"]], pls),
    "prefix-5": defText([TV_DEF_RECORD("1,2,3,4,5,A.BIN,B.BIN", "Five")], pls),
    "prefix-junk": defText([TV_DEF_RECORD("x,2,3,4,51,200,6,A.TXT,B.BIN", "Junk")], pls),
    "prefix-none": defText([TV_DEF_RECORD("A.TXT,B.BIN", "None")], pls),
    "complex-txt": defText([TV_DEF_RECORD("1,2,3,4,5,6,ROAD.TXT,Simple.Bin", "Txt")], pls),
    "lf": defText([TV_DEF_RECORD(h1, "LF")], pls, "\n"),
    "cr": defText([TV_DEF_RECORD(h1, "CR")], pls, "\r"),
    "no-defs": defText([], pls),
    "no-placements": defText([TV_DEF_RECORD(h1, "D")], []),
    "zero-at-end": defText([TV_DEF_RECORD(h1, "D")], []).trimEnd(),
    "placements-junk": defText([TV_DEF_RECORD(h1, "D")], ["0,1,2,3,4,5,6", "a,1,2,3,4,5,6,7", "0,1,2,3,4,5,6,7,8,9", " 1 , 2 , 3 , 4 , 5 , 6 , 7 , 8 ", "x.bin,1,2,3,4,5,6,7", "0,1,2x,3,4,5,6,7"]),
    "placements-blank": "1\r\n" + TV_DEF_RECORD(h1, "D").join("\r\n") + "\r\n3\r\n\r\n0,1,2,3,4,5,6,7\r\n\r\n\r\n1,1,1,1,1,1,1,1\r\n",
    "placements-short": defText([TV_DEF_RECORD(h1, "D")], pls).replace(/\r\n2\r\n/, "\r\n9\r\n"),
    "count-bad": "x\r\n" + TV_DEF_RECORD(h1, "D").join("\r\n"),
    "count-neg": "-1\r\n",
    "count-over": defText([TV_DEF_RECORD(h1, "D")], pls).replace(/^1/, "3"),
    "count-blank": "\r\n  \r\n" + defText([TV_DEF_RECORD(h1, "D")], pls),
    "no-header": "2\r\n1,2,3\r\nnothing here\r\n",
    empty: "",
    blank: "\r\n \r\n",
    "pl-count-bad": "1\r\n" + TV_DEF_RECORD(h1, "D").join("\r\n") + "\r\nzz\r\n",
    "pl-count-missing": "1\r\n" + TV_DEF_RECORD(h1, "D").join("\r\n"),
    "body-rows": defText([[h1, "1,2,3,4,77", "1,1,-5,7", ...TV_DEF_RECORD(h1, "x").slice(3)], [h2, "1,2,3,4", "1 , 1 , 50 , -1", ...TV_DEF_RECORD(h2, "y").slice(3)], [h2, "1,2,3,4,5,6", "a,1,2,3", ...TV_DEF_RECORD(h2, "z").slice(3)]], pls),
    "huge-numbers": defText([TV_DEF_RECORD("1,2,3,4,99999999999999999999,6,A.BIN,B.BIN", "Big")], ["0,1,99999999999999999999,-0,4,5,6,7"]),
    "big-count": "1\r\n" + TV_DEF_RECORD(h1, "D").join("\r\n") + "\r\n600000\r\n0,1,2,3,4,5,6,7\r\n",
    "eof-marker": defText([TV_DEF_RECORD(h1, "D")], pls) + "\x1a",
    "desc-accent": defText([TV_DEF_RECORD(h1, "  \xe9t\xe9 \x93quoted\x94  ")], pls),
  };
  const scales = [[256, "TV/F3"], [128, "HB"], [0, "TV/F3"], [0, "HB"], [100, "tv"], [3.5, "HB"]];
  for (const [name, s] of Object.entries(defCases)) {
    const b = latin1(s);
    S(`def--${name}`, b, () => defRun(lib, b, scales));
  }

  // ---- nav (TV/F3)
  const navCases = {
    all: navText([
      navEntry(0, "1048576,32768,2097152", "Put descr here", ["3", "0", "1", "x"]),
      navEntry(1, "-1048576,0,0", "Tunnel", ["alien-t1.lvl", ";place1"]),
      navEntry(2, "0,0,0", "Check"),
      navEntry(3, "5,6,7", "Jump"),
      navEntry(4, "8,9,10", "Exit", [";place1", ";place2"]),
      navEntry(5, "11,12,13", "Boss", ["7", "boss.mod", ";place4", "!NewH", "2", "4", "5"]),
      navEntry(6, "35127296,0,13107200", "put DESCR here", ["0,0,54613"]),
      navEntry(9, "1,1,1", "Unknown"),
      navEntry(6, "1,2,3", "Start 2", ["junk"]),
    ]),
    "count-over": navText([navEntry(2, "0,0,0", "Only")], 5),
    "count-under": navText([navEntry(2, "0,0,0", "A"), navEntry(2, "1,1,1", "B")], 1),
    "count-bad": "x\r\n2\r\n0,0,0\r\nA\r\n",
    "count-neg": "-1\r\n",
    "count-4096": navText([navEntry(2, "0,0,0", "A")], 4096),
    "count-4097": navText([navEntry(2, "0,0,0", "A")], 4097),
    "type-bad": navText([navEntry(2, "0,0,0", "A"), navEntry("z", "0,0,0", "B")]),
    "xyz-bad": navText([navEntry(2, "0,0,0", "A"), navEntry(2, "0,0", "B")]),
    "target-truncated": "1\r\n0\r\n0,0,0\r\nT\r\n4\r\n1\r\n",
    "target-huge": "1\r\n0\r\n0,0,0\r\nT\r\n99999999999\r\n1\r\n",
    "boss-huge": "1\r\n5\r\n0,0,0\r\nB\r\n7\r\nm.mod\r\n;place4\r\n!NewH\r\n4000000000\r\n4\r\n",
    "target-junk": navText([navEntry(0, "0,0,0", "T", ["2", "a", "-0"]), navEntry(2, "0,0,0", "Next")]),
    "boss-truncated": "1\r\n5\r\n0,0,0\r\nB\r\nq\r\n",
    "negative-type": navText([navEntry(-0, "0,0,0", "Neg zero"), navEntry(-3, "0,0,0", "Neg"), navEntry(7.5, "0,0,0", "Frac")]),
    "eof-marker": navText([navEntry(2, "0,0,0", "A")]) + "\x1a\r\n",
    blank: "\r\n\r\n",
    empty: "",
    leading: "\r\n\r\n1\r\n6\r\n1,2,3\r\n\r\n0,0,9\r\n",
    "no-start": navText([navEntry(2, "0,0,0", "A")]),
    hbshaped: hbText([hbEntry(6, "0,0,0", "Start", ["0,0,16384"]), hbEntry(9, "0,0,0", "End of Navs")]),
  };
  for (const [name, s] of Object.entries(navCases)) {
    const b = latin1(s);
    S(`nav--${name}`, b, () => navRun(lib, b));
  }
  W("nav--names", null, () => ({ tv: lib.NAV_TYPE_NAMES, hb: lib.HBNAV_TYPE_NAMES }));

  // ---- hb-nav
  const hbCases = {
    all: hbText([
      hbEntry(0, "524288,65536,1048576", "Destroy", ["3", "1", "2", "zz"]),
      hbEntry(1, "0,-131072,0", "Tunnel", ["x.lvl", ";place1"], { comp: "done.wav", prox: "Near.WAV", pri: " 3 , 120 " }),
      hbEntry(5, "1,2,3", "Boss", ["9", "null", ";place4", "!NewH", "2", "4", "5"]),
      hbEntry(0, "0,0,0", "Huge", ["99999999999", "1", "2"]),
      hbEntry(5, "0,0,0", "Huge boss", ["9", "null", ";place4", "!NewH", "4000000000", "4"]),
      hbEntry(5, "1,2,3", "Boss 2", ["9", "music.mod", ";place4", "!NewH", "3", "4"]),
      hbEntry(6, "1,2,3", "Start", ["0,0,16384"]),
      hbEntry(7, "0,100,0", "Sync point: AUTO added"),
      hbEntry(7, "0,100,0", "Sync Point"),
      hbEntry(12, "-2105071345,0,2", "Escort", ["17"]),
      hbEntry(13, "1,2,3", "Retrieve", ["x"]),
      hbEntry(14, "1,2,1073741825", "Pursue", ["4"]),
      hbEntry(14, "1073741824,2,-1073741824", "Pursue edge", []),
      hbEntry(20, "1,2,3", "Unknown", ["a", "b"]),
      hbEntry(9, "0,0,0", "End of Navs"),
    ]),
    "pri-one": hbText([hbEntry(2, "0,0,0", "One", [], { pri: "5" }), hbEntry(2, "0,0,0", "Empty", [], { pri: "" })]),
    "label-priority": hbText([hbEntry(2, "0,0,0", "A"), hbEntry(2, "0,0,0", "B", [], { priLabel: "priority" })]),
    "label-completion": hbText([hbEntry(2, "0,0,0", "A"), hbEntry(2, "0,0,0", "B", [], { compLabel: "completion" })]),
    "label-ignored": hbText([hbEntry(2, "0,0,0", "A"), hbEntry(2, "0,0,0", "B", [], { ignored: "null" })]),
    "label-proximity": hbText([hbEntry(2, "0,0,0", "A"), hbEntry(2, "0,0,0", "B", [], { proxLabel: "; prox" })]),
    "labels-case": hbText([hbEntry(2, "0,0,0", "A", [], { priLabel: "!PRIORITY,TIME", compLabel: "@COMPLETION SOUNDS", ignored: "NULL: Line Ignored", proxLabel: "; PROXIMITY SOUND" })]),
    "no-terminator": hbText([hbEntry(2, "0,0,0", "A"), hbEntry(0, "0,0,0", "B", ["1", "2"], { noTerm: true })]),
    "count-over": hbText([hbEntry(2, "0,0,0", "A")], 3),
    "count-bad": "?\r\n",
    "xyz-bad": hbText([hbEntry(2, "0,0", "A")]),
    "tv-shaped": navText([navEntry(2, "0,0,0", "A"), navEntry(6, "0,0,0", "S", ["0,0,1"])]),
    "short-dash": hbText([hbEntry(2, "0,0,0", "A")]).replace(/-{49}/, "--"),
    "eof-marker": hbText([hbEntry(2, "0,0,0", "A")]) + "\x1a",
    "target-short": hbText([hbEntry(0, "0,0,0", "T", ["4", "1"])]),
    empty: "",
  };
  for (const [name, s] of Object.entries(hbCases)) {
    const b = latin1(s);
    S(`nav--hb-${name}`, b, () => navRun(lib, b));
  }
}

export function games(ctx) {
  const { lib } = ctx;
  const items = (regex) => [...ctx.entries(regex), ...ctx.looseFiles(regex)];
  for (const e of items(/\.LVL$/i)) ctx.fixture(e, "tvlvl", () => lvlRun(lib, e.bytes, e.pod ? e.entry : e.file));
  for (const e of items(/\.DEF$/i)) ctx.fixture(e, "tvdef", () => defRun(lib, e.bytes));
  for (const e of items(/\.NAV$/i)) ctx.fixture(e, "tvnav", () => navRun(lib, e.bytes));
}
