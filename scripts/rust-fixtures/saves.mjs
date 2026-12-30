/*
  Saves (src/mtm/): MTM1 tournaments (.TRN), CP4 series (.trn/.trs), CP4 ghosts (.gst), the race-rules sidecar
  (.CPX), replays (.rpl), saved games (.mtm), player.pro and "MTM2 High Scores".

  Every fixture's `options.op` says what the Rust test runs:
  - "parse": read the input bytes; the result is `{ parsed, written }`, `written` the digest of the writer given
    `parsed` (`{ sha256, length }` of its bytes, a string as UTF-8, or `{ error }`), null when nothing was parsed.
  - "write": run the writer on `options.input`; the .bin is the TS writer's output and the result its digest.
  - format-specific ops: "decipher" / "encipher" (high scores), "penalties-at" (replay), "new-driver" (player.pro).

  Synthetic kinds are `<format>-<case>`; game kinds are the format names. Games: the stock TOURNEY\*.TRN, every
  .RPL (4x4 Evolution's too: they start with a "Version" pair, read once as they are and once without it),
  player.pro and any loose save file present.
*/
import { readFileSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

export const kinds = ["trn", "series", "ghost", "cpx", "replay", "saved-game", "player-pro", "high-scores"];

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const enc = (s) => Buffer.from(s, "latin1");
const toBytes = (x) => (typeof x === "string" ? Buffer.from(x, "utf8") : x);
/** The same JSON the Rust test reads, so both writers get exactly the same input. */
const viaJson = (x) => JSON.parse(JSON.stringify(x));

function makeKit(ctx) {
  const { lib, sha256 } = ctx;
  const digest = (fn) => {
    try {
      const b = toBytes(fn());
      return { sha256: sha256(b), length: b.length };
    } catch (e) {
      return { error: String(e.message) };
    }
  };
  const writers = {
    trn: (x) => lib.writeTrn(x),
    series: (x) => lib.writeSeries(x),
    ghost: (x) => lib.writeGhost({ ...x, samples: Float64Array.from(x.samples) }),
    cpx: (x) => lib.writeCpx(x),
    replay: (x) => lib.writeMtmReplay(x),
    "saved-game": (x) => lib.writeMtm2SavedGame(x),
    "player-pro": (x) => lib.writeMtmPlayerPro(x),
    "high-scores": (x) => lib.writeMtmHighScores(x),
  };
  const parsers = {
    trn: lib.parseTrn,
    series: lib.parseSeries,
    ghost: lib.parseGhost,
    cpx: lib.readCpx,
    replay: lib.parseMtmReplay,
    "saved-game": lib.parseMtm2SavedGame,
    "player-pro": lib.parseMtmPlayerPro,
    "high-scores": lib.parseMtmHighScores,
  };
  /** What the writer is given back: for a .CPX, its write input when it has a rule and boxes. */
  const back = {
    cpx: (c) => (c.rule && c.boxes ? { rule: c.rule, boxes: c.boxes, walls: c.walls ?? undefined, points: c.points ?? undefined, courses: c.courses ?? undefined } : null),
    ghost: (g) => ({ ...g, samples: Array.from(g.samples) }),
  };
  const parseResult = (format, bytes) => {
    const parsed = parsers[format](bytes);
    const input = parsed == null ? null : (back[format] ?? ((x) => x))(parsed);
    return { parsed, written: input == null ? null : digest(() => writers[format](input)) };
  };
  return {
    digest,
    parseResult,
    parse(format, name, bytes) {
      const b = typeof bytes === "string" ? enc(bytes) : bytes;
      ctx.synthetic(`${format}-${name}`, b, () => parseResult(format, b), { op: "parse" });
    },
    write(format, name, input) {
      const json = viaJson(input);
      let out = null;
      try { out = toBytes(writers[format](viaJson(json))); } catch { /* the fixture records the error */ }
      ctx.synthetic(`${format}-write-${name}`, out, () => {
        const b = toBytes(writers[format](viaJson(json)));
        return { sha256: sha256(b), length: b.length };
      }, { op: "write", input: json });
    },
  };
}

/* ---------------------------------------------------------------- TRN */
function trn(ctx, k) {
  const stock = "== Tournament Name ==\r\nMonster Truck Triathlon\r\n== Tournament Description File ==\r\ntri.txt\r\n== Has Drag Race Flag ==\r\n1\r\n== Number Of Tracks ==\r\n3\r\n== Track Entry #1 ==\r\nDRAG5.SIT,0\r\n== Track Entry #2 ==\r\nTPARK.SIT,3\r\n== Track Entry #3 ==\r\nrally1.sit\r\n";
  k.parse("trn", "stock", stock);
  k.parse("trn", "ctrlz", `${stock}\x1a== Track Entry #4 ==\r\nAFTER.SIT,2\r\n`);
  k.parse("trn", "odd-labels", [
    "  ==tournament NAME==  ", "Odd One", "== Has Drag Race Flag ==", "x", "=== Number Of Tracks ===", "7",
    "== Track Entry #1 ==", "", "== Track Entry #2 ==", "== Track Entry #3 ==", " A.SIT , 2.9 ", "==Track entry==", "b,c,-4",
    "== a == b ==", "value", "===", "not a label", "====", "four", "== Tournament Description File ==",
  ].join("\n"));
  k.parse("trn", "no-name", "== Tournament Description File ==\r\nx.txt\r\n");
  k.parse("trn", "cr-only", "== Tournament Name ==\rCR\r== Number Of Tracks ==\r1\r== Track Entry #1 ==\rONE.SIT,abc\r");
  k.parse("trn", "latin1", enc("== Tournament Name ==\r\nCopa Ñandú \x80\x9f\r\n== Track Entry #1 ==\r\nÁ.SIT,1\r\n"));
  const many = ["== Tournament Name ==", "Long", "== Number Of Tracks ==", "99999999999999999999999"];
  for (let i = 1; i <= 18; i++) many.push(`== Track Entry #${i} ==`, `T${i}.SIT,${i}`);
  k.parse("trn", "many", many.join("\r\n"));
  k.write("trn", "basic", { name: "Cup", descriptionFile: "cup.txt", hasDrag: true, events: [{ file: "DRAG5.SIT", laps: 0 }, { file: "TPARK.SIT", laps: 3.9 }, { file: "X.SIT", laps: -2 }, { file: "Y.SIT", laps: -0.5 }, { file: "Z.SIT", laps: 1e21 }] });
  k.write("trn", "empty", { name: "", descriptionFile: "", hasDrag: false, events: [] });
}

/* ---------------------------------------------------------------- Series */
function series(ctx, k) {
  const preset = [
    "MTM2 Series 1.0", "NAME=Desert Cup", "DESCR=Three rounds, sonic on", "FORMAT=0", "SCORING=1", "SONIC=1", "AISPEED=85",
    "FIELD=5", "ROUNDS=3", "R=BAJA.SIT,BAJA.POD,3,0", "R=AZTEC.SIT, AZTEC.POD ,x,-2", "R=SNAKE.SIT", "ignored line", "UNKNOWN=1",
  ].join("\r\n") + "\r\n";
  k.parse("series", "preset", preset);
  k.parse("series", "season", [
    "  MTM2 Series 1.0  ", "name = Season", "FORMAT=1", "SCORING=2", "SONIC=0", "AISPEED=fast", "FIELD=-3", "ROUNDS=1",
    "R=A.SIT,A.POD,2,3", "R=B.SIT,B.POD,2,1", "PROGRESS=1", "CURROUND=-1", "PLAYERTRUCK=BIGFOOT.TRK", "BANKED=1250", "ENTRANTS=3",
    "E=BIGFOOT.TRK,TRUCK2.POD,1,40,Juan, the, driver", "E=GRAVEDIG.TRK,,0,25,Mark", "E=SNAKE.TRK,X.POD,0,10,Ana", "E=EXTRA.TRK,,0,0,Extra",
    "RP=10/1/1", "RP=8/2/1", "RP=6/3/0", "RP=4/4", "X=00ff10", "X=abcd", "",
  ].join("\n"));
  k.parse("series", "progress-unset-entrants", "MTM2 Series 1.0\rPROGRESS=1\rE=A.TRK,A.POD,1,1,A\rE=B.TRK,B.POD,0,2,B\rRP=1/1/1\rRP=2/2/0\rRP=3/1/1\r");
  k.parse("series", "progress-no-entrants", "MTM2 Series 1.0\nPROGRESS=1\nRP=1/1/1\n");
  k.parse("series", "rounds-zero", "MTM2 Series 1.0\nROUNDS=0\nR=A.SIT\n");
  k.parse("series", "bad-magic", "MTM2 Series 2.0\nNAME=x\n");
  const lots = ["MTM2 Series 1.0"];
  for (let i = 0; i < 130; i++) lots.push(`R=T${i}.SIT,P.POD,${i % 5},${i % 3}`);
  for (let i = 0; i < 18; i++) lots.push(`E=T${i}.TRK,P.POD,0,${i},N${i}`);
  lots.push("PROGRESS=1");
  k.parse("series", "caps", lots.join("\n"));
  const s = {
    name: "Cup\r\nTwo", description: "d\ne", format: 1, scoring: 0, sonic: true, aiSpeed: 92.5, field: 3,
    rounds: [{ track: "A.SIT", pod: "A.POD", laps: 2, weather: 0 }, { track: "B\n.SIT", pod: "", laps: 1, weather: 2 }],
    progress: {
      currentRound: 1, playerTruck: "BIG\rFOOT.TRK", banked: 1500, entrants: [
        { truck: "BIGFOOT.TRK", pod: "TRUCK2.POD", player: true, points: 10.5, name: "Juan", ai: null },
        { truck: "GRAVE.TRK", pod: "", player: false, points: -2.5, name: "Mark, M", ai: "00ff" },
      ],
      results: [[{ points: 10, place: 1, contested: true }, { points: 8.5, place: 2.5, contested: false }]],
    },
  };
  k.write("series", "season", s);
  k.write("series", "preset", { ...s, aiSpeed: null, progress: null });
  k.write("series", "too-many-rounds", { ...s, rounds: Array.from({ length: 129 }, () => s.rounds[0]) });
  k.write("series", "too-many-entrants", { ...s, progress: { ...s.progress, entrants: Array.from({ length: 17 }, () => s.progress.entrants[0]) } });
}

/* ---------------------------------------------------------------- Ghost */
function ghostSamples(n, f) {
  const out = [];
  for (let i = 0; i < n; i++) for (let c = 0; c < 29; c++) out.push(f(i, c));
  return out;
}
function ghost(ctx, k) {
  const tricky = [Math.PI, 1 / 3, 1e-7, -0, 0.1 + 0.2, 1048576.125, 999999999.5 / 1000, -123456.789123, 5e-324, 2 ** -20, 9999999.99];
  const g = {
    track: "TPARK.SIT", trackName: "Thunder Park", truck: "BIGFOOT.TRK", truckName: "Bigfoot", driver: "Juan",
    lapTime: 83.27000000001, splits: [20.5, 41.123456789, 70],
    samples: ghostSamples(4, (i, c) => (c === 0 ? i * 0.04 : c >= 1 && c <= 3 ? (i + 1) * 1234.5678901 : tricky[(i * 29 + c) % tricky.length] * (c % 2 ? -1 : 1))),
  };
  k.write("ghost", "basic", g);
  k.write("ghost", "no-splits", { ...g, splits: [], samples: ghostSamples(2, (i, c) => (c === 0 ? i : 0)) });
  k.write("ghost", "one-row", { ...g, samples: ghostSamples(1, () => 0) });
  k.write("ghost", "ragged", { ...g, samples: [1, 2, 3] });
  k.write("ghost", "long-name", { ...g, driver: "x".repeat(64) });
  k.write("ghost", "newline-name", { ...g, trackName: "a\nb" });
  k.write("ghost", "many-splits", { ...g, splits: Array.from({ length: 101 }, (_, i) => i) });
  k.write("ghost", "zero-lap", { ...g, lapTime: 0 });
  k.write("ghost", "far", { ...g, samples: ghostSamples(2, (i, c) => (c === 0 ? i : c === 2 ? 2e6 : 0)) });
  k.write("ghost", "backwards", { ...g, samples: ghostSamples(2, (i, c) => (c === 0 ? 1 - i : 0)) });
  const row = (t, extra = "") => `${t} ${Array.from({ length: 28 }, (_, c) => String(c * 0.5 - 3)).join(" ")}${extra}`;
  const head = (n = 2, splits = "2 10 20") => ["MTM2GHOST 1", "track A.SIT", "trackname A Track", "truck B.TRK", "truckname B", "driver Me", "laptime 30.5", `splits ${splits}`, `samples ${n}`];
  const text = (lines) => `${lines.join("\n")}\n`;
  k.parse("ghost", "plain", text([...head(), row(0), row(0.04)]));
  k.parse("ghost", "crlf", `${[...head(), row(0), row(1)].join("\r\n")}\r\n`);
  k.parse("ghost", "number-forms", text([...head(3, " 1   0x10 "), "0 0x1F 1e3 -.5 +2. 1E-3 " + Array.from({ length: 23 }, () => "0").join(" "), row(0.5), row(0.5)]));
  k.parse("ghost", "unterminated", [...head(), row(0), row(1)].join("\n"));
  k.parse("ghost", "magic", text(["MTM2GHOST 2", ...head().slice(1), row(0), row(1)]));
  k.parse("ghost", "long-line", text([...head(), row(0, " ".repeat(1100)), row(1)]));
  k.parse("ghost", "key", text([...head().slice(0, 2), "track_name x", ...head().slice(3), row(0), row(1)]));
  k.parse("ghost", "bare-key", text(["MTM2GHOST 1", "track", "trackname", "truck", "truckname", "driver", "laptime 1", "splits 0", "samples 2", row(0), row(1)]));
  k.parse("ghost", "long-track", text(["MTM2GHOST 1", `track ${"t".repeat(64)}`, ...head().slice(2), row(0), row(1)]));
  k.parse("ghost", "laptime", text([...head().slice(0, 6), "laptime -1", ...head().slice(7), row(0), row(1)]));
  k.parse("ghost", "laptime-big", text([...head().slice(0, 6), "laptime 1000001", ...head().slice(7), row(0), row(1)]));
  k.parse("ghost", "laptime-empty", text([...head().slice(0, 6), "laptime ", ...head().slice(7), row(0), row(1)]));
  k.parse("ghost", "splits-count", text([...head(2, "3 1 2"), row(0), row(1)]));
  k.parse("ghost", "splits-value", text([...head(2, "1 Infinity"), row(0), row(1)]));
  k.parse("ghost", "samples-one", text([...head(1), row(0)]));
  k.parse("ghost", "samples-count", text([...head(3), row(0), row(1)]));
  k.parse("ghost", "short-row", text([...head(), row(0), "1 2 3"]));
  k.parse("ghost", "double-space", text([...head(), row(0), row(1).replace(" ", "  ").slice(0, -2)]));
  k.parse("ghost", "nan", text([...head(), row(0), row(1).replace(/ \S+$/, " abc")]));
  k.parse("ghost", "position", text([...head(), row(0), "1 1000001" + row(1).slice(row(1).indexOf(" ", 2))]));
  k.parse("ghost", "back", text([...head(), row(5), row(1)]));
}

/* ---------------------------------------------------------------- CPX */
function handCpx(chunks, opts = {}) {
  const headerSize = opts.headerSize ?? 32;
  const dirEnd = headerSize + 16 * chunks.length;
  const total = dirEnd + chunks.reduce((s, c) => s + c[2].length, 0);
  const b = new Uint8Array(total);
  const v = new DataView(b.buffer);
  b.set([77, 67, 80, 88]);
  v.setUint16(4, opts.major ?? 1, true); v.setUint32(8, headerSize, true); v.setUint32(12, opts.count ?? chunks.length, true);
  let at = dirEnd;
  chunks.forEach(([id, version, body, size], i) => {
    const e = headerSize + 16 * i;
    for (let k = 0; k < 4; k++) b[e + k] = id.charCodeAt(k);
    v.setUint32(e + 4, version, true); v.setUint32(e + 8, at, true); v.setUint32(e + 12, size ?? body.length, true);
    b.set(body, at);
    at += body.length;
  });
  return b;
}
function records(count, stride, recSize, fill, declared = count) {
  const b = new Uint8Array(8 + count * recSize);
  const v = new DataView(b.buffer);
  v.setUint32(0, declared, true); v.setUint16(4, stride, true);
  for (let i = 0; i < count; i++) fill(v, 8 + i * recSize, i);
  return b;
}
function cpx(ctx, k) {
  for (const f of readdirSync(join(ROOT, "test", "fixtures", "cpx")).sort()) {
    k.parse("cpx", `traxx-${f.replace(/\.CPX$/i, "").toLowerCase()}`, readFileSync(join(ROOT, "test", "fixtures", "cpx", f)));
  }
  const full = {
    rule: { mode: 2, laps: 0, timeoutMs: 120000, penaltyMs: 5000, rearmMs: 1000 },
    boxes: [
      { slot: 0, role: 1, split: 0, lane: 0, groundLine: 1, psi: 16384, x: 2560, y: 0, z: -5248 },
      { slot: 1, role: 5, split: 2, lane: 1, groundLine: 0, psi: 65535, x: -2147483648, y: 4294967295, z: -1 },
    ],
    walls: [
      { name: "Lane wall", first: 0, count: 2, side: 1, flags: 3, thickness: 128, height: 768 },
      { name: "éÿ12345678901234567890123456789", first: 2, count: 1, side: 2, flags: 0, thickness: -1, height: 0 },
    ],
    points: [
      { x: 1, z: 2, baseY: 3, bend: -4, above: 5, gap: 1 }, { x: -1, z: -2, baseY: -3, bend: 4, above: -5, gap: 0 },
      { x: 100000, z: 0, baseY: 0, bend: 0, above: 0, gap: 255 },
    ],
    courses: [{ course: 1, flags: 1, thenCourse: 2 }, { course: 2, flags: 0, thenCourse: 0 }],
  };
  k.write("cpx", "full", full);
  k.write("cpx", "minimal", { rule: { mode: 3, laps: 0, timeoutMs: 0, penaltyMs: 0, rearmMs: 0 }, boxes: [] });
  k.write("cpx", "points-without-walls", { ...full, walls: [], courses: [] });
  k.write("cpx", "courses-only", { ...full, walls: undefined, points: undefined });
  const bad = (name, patch) => k.write("cpx", name, patch(viaJson(full)));
  bad("role-big", (x) => { x.boxes[1].role = 256; return x; });
  bad("psi-fraction", (x) => { x.boxes[0].psi = 1.5; return x; });
  bad("mode-negative", (x) => { x.rule.mode = -1; return x; });
  bad("x-big", (x) => { x.boxes[0].x = 4294967296; return x; });
  bad("timeout-small", (x) => { x.rule.timeoutMs = -2147483649; return x; });
  bad("name-long", (x) => { x.walls[0].name = "n".repeat(32); return x; });
  bad("name-char", (x) => { x.walls[0].name = "Wall €"; return x; });
  bad("name-nul", (x) => { x.walls[0].name = "a\u0000b"; return x; });
  bad("first-negative", (x) => { x.walls[1].first = -1; return x; });
  bad("gap-big", (x) => { x.points[2].gap = 300; return x; });
  bad("course-big", (x) => { x.courses[0].thenCourse = 999; return x; });
  bad("too-many-courses", (x) => { x.courses = Array.from({ length: 6 }, () => x.courses[0]); return x; });
  bad("too-many-walls", (x) => { x.walls = Array.from({ length: 65 }, () => x.walls[0]); return x; });
  bad("too-many-boxes", (x) => { x.boxes = Array.from({ length: 801 }, () => x.boxes[0]); return x; });

  const base = ctx.lib.writeCpx(full);
  const mutate = (name, fn) => { const b = Uint8Array.from(base); fn(new DataView(b.buffer), b); k.parse("cpx", name, b); };
  const dirAt = (id) => { for (let i = 0; i < 5; i++) if (String.fromCharCode(...base.subarray(32 + i * 16, 36 + i * 16)) === id) return 32 + i * 16; return -1; };
  k.parse("cpx", "short", base.subarray(0, 20));
  k.parse("cpx", "magic", enc("MCPY" + "\0".repeat(40)));
  mutate("newer-major", (v) => v.setUint16(4, 2, true));
  mutate("minor", (v) => v.setUint16(6, 9, true));
  mutate("directory-count", (v) => v.setUint32(12, 1000, true));
  mutate("header-small", (v) => v.setUint32(8, 16, true));
  mutate("header-big", (v) => v.setUint32(8, 1 << 30, true));
  mutate("no-rule", (_, b) => { b[dirAt("RULE") + 3] = 0x58; });
  mutate("no-cpbx", (_, b) => { b[dirAt("CPBX") + 3] = 0x58; });
  mutate("rule-version", (v) => v.setUint32(dirAt("RULE") + 4, 2, true));
  mutate("rule-small", (v) => v.setUint32(dirAt("RULE") + 12, 31, true));
  mutate("rule-offset", (v) => v.setUint32(dirAt("RULE") + 8, 0xfffffff0, true));
  mutate("cpbx-size", (v) => v.setUint32(dirAt("CPBX") + 12, 0xffffffff, true));
  mutate("cpbx-version", (v) => v.setUint32(dirAt("CPBX") + 4, 0, true));
  mutate("boxes-over", (v) => v.setUint32(v.getUint32(dirAt("CPBX") + 8, true), 801, true));
  mutate("boxes-cut", (v) => v.setUint32(v.getUint32(dirAt("CPBX") + 8, true), 3, true));
  mutate("box-stride", (v) => v.setUint16(v.getUint32(dirAt("CPBX") + 8, true) + 4, 23, true));
  mutate("wall-no-wpnt", (_, b) => { b[dirAt("WPNT")] = 0x58; });
  mutate("wall-version", (v) => v.setUint32(dirAt("WALL") + 4, 7, true));
  mutate("walls-over", (v) => v.setUint32(v.getUint32(dirAt("WALL") + 8, true), 65, true));
  mutate("points-over", (v) => v.setUint32(v.getUint32(dirAt("WPNT") + 8, true), 8193, true));
  mutate("points-cut", (v) => v.setUint16(v.getUint32(dirAt("WPNT") + 8, true) + 4, 1, true));
  mutate("wpnt-cut", (v) => v.setUint32(dirAt("WPNT") + 12, 4, true));
  mutate("courses-over", (v) => v.setUint32(v.getUint32(dirAt("COUR") + 8, true), 6, true));
  mutate("courses-cut", (v) => v.setUint32(v.getUint32(dirAt("COUR") + 8, true), 5, true));
  mutate("cour-unknown", (_, b) => { b[dirAt("COUR")] = 0x5a; });
  mutate("cour-version", (v) => v.setUint32(dirAt("COUR") + 4, 2, true));
  mutate("name-full", (_, b) => { const w = new DataView(b.buffer).getUint32(dirAt("WALL") + 8, true) + 8; b.fill(0x41, w, w + 32); });
  const ruleBody = new Uint8Array(32); new DataView(ruleBody.buffer).setUint16(0, 1, true);
  const box = (v, o, i) => { v.setUint16(o, i, true); v.setUint8(o + 2, 1 + i); v.setInt32(o + 8, -i * 256, true); if (o + 28 <= v.byteLength) v.setUint32(o + 24, 0xdeadbeef, true); };
  k.parse("cpx", "long-records", handCpx([["RULE", 1, ruleBody], ["CPBX", 1, records(3, 28, 28, box)], ["COUR", 1, records(2, 12, 12, (v, o, i) => { v.setUint8(o, i + 1); v.setUint8(o + 1, 1); })]]));
  k.parse("cpx", "duplicates", handCpx([["JUNK", 9, new Uint8Array(5)], ["CPBX", 2, records(1, 24, 24, box)], ["RULE", 1, ruleBody], ["CPBX", 1, records(2, 24, 24, box)], ["RULE", 1, new Uint8Array(32).fill(7)]]));
  k.parse("cpx", "header-40", handCpx([["RULE", 1, ruleBody], ["CPBX", 1, records(1, 24, 24, box)]], { headerSize: 40 }));
  k.parse("cpx", "empty-walls", handCpx([["RULE", 1, ruleBody], ["CPBX", 1, records(0, 24, 24, box)], ["WALL", 1, records(0, 48, 48, () => {})], ["WPNT", 1, records(0, 24, 24, () => {})]]));
  k.parse("cpx", "wpnt-only", handCpx([["RULE", 1, ruleBody], ["CPBX", 1, records(0, 24, 24, box)], ["WPNT", 1, records(1, 24, 24, (v, o) => v.setInt32(o, -7, true))]]));
  k.parse("cpx", "directory-only", handCpx([]));
}

/* ---------------------------------------------------------------- Replay */
function replay(ctx, k) {
  const vehicle = (time, n) => ({
    type: 0, time, ipos: [100.25 + n, 12.5, -300.125], bvel: [1, 2, 60.5], angles: [0.1, -0.2, 3.14159265], rates: [0.0078125, -0.0078125, 1e-7],
    number: n, steering: [0.25, -0.25], tires: [1, 2, 3, 4], throttle: 0.75, brakeFront: 0, brakeRear: 0.5, course: 2.5, damageCode: 3221225475, gear: 5,
  });
  const r = {
    level: "TPARK.SIT", weather: 2, detailLevel: 3,
    vehicles: [{ truck: "BIGFOOT.TRK", driver: "Juan" }, { truck: "GRAVE.TRK", driver: "Computer" }],
    objects: [[1, 2, 3, 0, 0, 1.5707963], [-1.5, 0.0000005, 1e21, 0, 0, 0]],
    records: [
      vehicle(0, 0), vehicle(16384.5, 1),
      { type: 1, time: 32768, ipos: [5, 6, 7], bvel: [0, 0, 0], angles: [0, 0, 0], rates: [0, 0, 0], number: 3 },
      { type: 2, time: 32768, ipos: [8, 9, 10], bvel: [0, 0, 0], angles: [0.5, 0, 0], rates: [0, 0, 0], number: 0 },
      { type: 0, time: 49152, ipos: [0, 0, 0], bvel: [0, 0, 0], angles: [0, 0, 0], rates: [0, 0, 0], number: 0 },
    ],
    samples: [{ time: 4096.5, number: 1, ipos: [1.0005, 2.0004, -3.0005], angles: [0.12345, -0.00005, 6], steering: [0.1, 0.2], tires: [1, 2, 3, 4], throttle: 0.125, speed: 55.555 }],
    crush: [{ time: 8192, car: 0, share: 0.33335 }, { time: 9000, car: 1, share: 1 }],
    parts: [{ time: 8192.5, number: 1, off: 0, hanging: 1 }, { time: 9000, number: 1, off: 0x18001, hanging: 0xffff }],
    penalties: [{ time: 100, slot: 0, totalMs: 5000 }, { time: 200, slot: 1, totalMs: 5000 }, { time: 300, slot: 0, totalMs: 10000 }],
  };
  k.write("replay", "full", r);
  k.write("replay", "game", { ...r, samples: undefined, crush: undefined, parts: undefined, penalties: undefined });
  k.write("replay", "empty", { level: "", weather: 0, detailLevel: 0, vehicles: [], objects: [], records: [] });
  const text = ctx.lib.writeMtmReplay(viaJson(r));
  k.parse("replay", "full", text);
  k.parse("replay", "cr-lf-mixed", text.replace(/\r\n/g, (_, i) => (i % 3 ? "\n" : "\r")));
  k.parse("replay", "not", "Version\r\n1\r\ndemoLevel\r\n");
  k.parse("replay", "counted", text.replace("demoRecordCount\r\n5", "demoRecordCount\r\n2"));
  k.parse("replay", "uncounted", text.replace("demoRecordCount\r\n5", "demoRecordCount\r\nmany"));
  k.parse("replay", "huge-vehicles", text.replace(/vehicleCount\r\n\d+/, "vehicleCount\r\n99999999999"));
  k.parse("replay", "huge-objects", text.replace(/(Original object locations\r\n)\d+/, "$199999999999"));
  k.parse("replay", "short-head", "demoLevel\r\nX.SIT\r\nweather\r\n");
  k.parse("replay", "messy", [
    "  demoLevel ", "A.SIT", "weather", "abc", "vehicleCount", "1", "T.TRK", "D", "detailLevel", "2", "demoRecordPtr", "0", "demoRecordCount", "-1",
    "Original object locations", "2", "1,2", ",,3,x,4,5,6,7", "junk", "type,time", "7,12", "ipos", "1,2", "number", "", "mystery", "1",
    "type,time", "1", "eng_throttle,faxle_brake_pct,raxle_brake_pct,ap_cnumber", "0x10, 1e2 ,,", "damageCode,gear", "Infinity",
    "type,time", "2,5", "ipos", "1,2,3", "unpaired",
    "OpenMTM2 crush", "1", "4", "1,2,3", "1,2", "5,6,-0.5", "x,1,1", "OpenMTM2 parts", "1", "3", "1,0,65537,2", "1,2,3", "1,2,-1,x", "OpenMTM2 parts", "2", "1", "1,2,3,4", "OpenMTM2 samples", "2", "1", Array(16).fill(1).join(","),
    "OpenMTM2 samples", "1", "3", Array(16).fill(2).join(","), "1,2", Array(17).fill("x").join(","),
    "penalties", "9999", "1,2,3", "1,2", "a,b,c", "4,5,6",
  ].join("\r\n"));
  ctx.synthetic("replay-penalties-at", null, () => ctx.lib.replayPenaltiesAt(r.penalties, 250), { op: "penalties-at", penalties: r.penalties, time: 250 });
  ctx.synthetic("replay-penalties-at-all", null, () => ctx.lib.replayPenaltiesAt(r.penalties, 1e9), { op: "penalties-at", penalties: r.penalties, time: 1e9 });
}

/* ---------------------------------------------------------------- Saved game */
function savedGame(ctx, k) {
  const { lib } = ctx;
  const level = new TextDecoder("latin1").decode(lib.writeMtm2Sit({
    lvlName: "TEST.LVL", trackName: "Test Track", localeName: "Here", pictureBmp: "UI\\TESTS.BMP", iconBmp: "UI\\TESTL.BMP",
    descriptionTxt: "TEST.TXT", yourTruck: { position: [0, 0, 0], orient: [0, 0, 0] },
    vehicles: [{ position: [1, 0, 1], orient: [0, 0, 0] }, { position: [2, 0, 2], orient: [0, 0, 0] }],
    boxes: [{ position: [10, 20, 30], orient: [0, 0, 0.5], modelName: "ROCK.BIN", type: 0 }],
    course: [{ start: [0, 0, 0], end: [100, 0, 0] }], extendedCourses: [],
  }));
  const racing = (x) => ({
    truckFile: "BIGFOOT.TRK", position: [x, 12.5, 300.25], orient: [0.1, -0.2, 1.5], courseToFollow: 2,
    state: { bvel: [1, 2, 60.5], rates: [0.01, 0.02, 0.3], gear: 5, autopilot: 1, cnumber: 7, damageCode: 0xc0000003, segments: 9, laps: 1, finished: 0, nextCheckpoint: 3, totalRaceTime: 101.25, fastestLap: 88.5, lapTimes: [88.5], checkpointTimes: [[20, 21, 22, 25.5]] },
  });
  const sit = lib.replaceSitVehicles(level, [racing(5), racing(6)], { raceTimes: [50, 3, 0] });
  const game = {
    playerTruck: "BIGFOOT.TRK", raceIndex: 4, laps: 3.7, weather: -0.5, sit,
    trucks: [{ file: "BIGFOOT.TRK", tireCut: 1, suspension: 2, transfer: 1500 }, { file: "GRAVEDIG.TRK", tireCut: -1.5, suspension: 1, transfer: 600 }],
  };
  k.write("saved-game", "basic", game);
  k.write("saved-game", "cp4", { ...game, si3: "TEST.SI3", cpxState: [{ penaltyMs: 5000, course: 1 }, { penaltyMs: 0.9, course: -2 }], sit: "no newline" });
  k.write("saved-game", "cp4-empty", { ...game, si3: "", cpxState: [], sit: "a\rb\r\nc\n" });
  k.write("saved-game", "latin1", { ...game, playerTruck: "Ñandú €", sit: "" });
  k.write("saved-game", "unencodable", { ...game, playerTruck: "Snow ☃" });
  const bytes = lib.writeMtm2SavedGame(viaJson({ ...game, si3: "TEST.SI3", cpxState: [{ penaltyMs: 5000, course: 1 }, { penaltyMs: 250, course: 0 }] }));
  k.parse("saved-game", "cp4", bytes);
  k.parse("saved-game", "basic", lib.writeMtm2SavedGame(viaJson(game)));
  k.parse("saved-game", "bad", "MonsterTruckMadness 1.00\r\nx\r\n");
  k.parse("saved-game", "head-only", "  MonsterTruckMadness 2.00  \nT.TRK\n\nx\n999\nA\n1\n2\n3\n@si3   \n*** CPX Race State ***\n2\n1,2\nx,7,9");
  k.parse("saved-game", "lf-cr", "MonsterTruckMadness 2.00\rP.TRK\r1\r2\r1\rA.TRK\r0\r0\r600\r3\r@si3 LONG NAME.SI3 \rsit line\r  *** CPX Race State ***  \r-5\r");
}

/* ---------------------------------------------------------------- player.pro */
function playerPro(ctx, k) {
  const { lib } = ctx;
  const driver = { ...lib.newMtmDriver("Juan", "DIGGER.TRK", "Farm Road 29"), settings: [2, 0, 1500, 1], pairs: [{ text: "x", value: 3.9 }], extra: -1.5, flag: 300, numbers: [1, -0.2, 7] };
  const short = { ...lib.newMtmDriver("Ana"), texts: ["a", "b"] };
  k.write("player-pro", "two", { selected: 2, drivers: [driver, short] });
  k.write("player-pro", "default-selected", { drivers: [] });
  k.parse("player-pro", "v103", lib.writeMtmPlayerPro({ selected: 1, drivers: [driver, lib.newMtmDriver("Ana")] }));
  k.parse("player-pro", "v100", ["100", "1", "1", "Old", "5", "6", "7", "BIGFOOT.TRK", "Tpark", "0", "2", "900", "1", ""].join("\r\n"));
  k.parse("player-pro", "v101", ["101", "2", "0", "A", "2", "p1", "1", "p2", "x", "1", "2", "3", "T.TRK", "R", "1", "1", "600", "1", "B", "-3", "4", "5", "6", "U.TRK", "S"].join("\n"));
  k.parse("player-pro", "v102", ["102", "1", "3", "Name", "4294967553", "t1", "t2", "t3", "t4", "t5", "t6", "t7", "0", "9", "8", "7", "X", "Y", "1", "2", "3", "4"].join("\r"));
  k.parse("player-pro", "truncated", "103\r\n5\r\n1\r\nA\r\n1\r\n2\r\n");
  k.parse("player-pro", "pairs-cut", "103\n1\n1\nA\n0\n0\n\n\n\n\n\n\n\n100\nx\n");
  k.parse("player-pro", "newer", "104\r\n0\r\n1\r\n");
  k.parse("player-pro", "hello", "hello");
  ctx.synthetic("player-pro-new-driver", null, () => lib.newMtmDriver("Bob", "T.TRK", "Track"), { op: "new-driver", name: "Bob", truck: "T.TRK", track: "Track" });
}

/* ---------------------------------------------------------------- High scores */
function highScores(ctx, k) {
  const { lib } = ctx;
  const hall = [
    { track: "Farm Road 29", entries: [
      { date: "10/28/26", driver: "Juan", truck: "Bigfoot", time: 83.27, points: 1050, skill: 1, summit: false },
      { date: "", driver: "Mark", truck: "Grave Digger", time: 91.505, points: 70000.9, skill: -40000, summit: false },
    ] },
    { track: "Summit Rumble 1", entries: [{ date: "01/02/98", driver: "Ñandú", truck: "Snake Bite", time: 300, points: -0.5, skill: 2, summit: true }] },
  ];
  k.write("high-scores", "hall", hall);
  k.write("high-scores", "empty", []);
  k.write("high-scores", "wide", [{ track: "☃ snow 😀", entries: [] }]);
  k.parse("high-scores", "hall", lib.writeMtmHighScores(viaJson(hall)));
  k.parse("high-scores", "empty", lib.writeMtmHighScores([]));
  const seal = (text) => lib.encipherHighScores(enc(text));
  k.parse("high-scores", "forms", seal(`  2 \r\nTrack A\r\n 2\r\n01/01/98\r\nD\r\nT\r\n1.5e1\r\n+7\r\n.5\r\n1\r\n\r\n02/02/98\nE\nF\n-3.\n1e\n0\n0\nTrack B\n0\n`));
  k.parse("high-scores", "window", seal(`1\nT\n1\nd\ne\nf\n${"9".repeat(70)}\n1\n1\n1\n`));
  k.parse("high-scores", "bad-count", seal("1.5\n"));
  k.parse("high-scores", "bad-entry", seal("1\nT\n1\nd\ne\nf\nx\n1\n1\n1\n"));
  k.parse("high-scores", "ends-early", seal("1\nT\n2\nd\ne\nf\n1\n2\n3"));
  k.parse("high-scores", "nul", seal("1\nT\n0\n\0junk"));
  k.parse("high-scores", "garbage", new Uint8Array([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]));
  k.parse("high-scores", "nothing", new Uint8Array(0));
  for (const n of [0, 1, 7, 8, 9, 16, 23, 100]) {
    const plain = Uint8Array.from({ length: n }, (_, i) => 32 + ((i * 37) % 90));
    ctx.synthetic(`high-scores-encipher-${n}`, plain, () => lib.encipherHighScores(plain), { op: "encipher" });
    const sealed = lib.encipherHighScores(plain);
    ctx.synthetic(`high-scores-decipher-${n}`, sealed, () => lib.decipherHighScores(sealed), { op: "decipher" });
  }
  const odd = Uint8Array.from({ length: 21 }, (_, i) => (i * 97 + 13) & 255);
  ctx.synthetic("high-scores-decipher-odd", odd, () => lib.decipherHighScores(odd), { op: "decipher" });
}

export function synthetic(ctx) {
  const k = makeKit(ctx);
  trn(ctx, k);
  series(ctx, k);
  ghost(ctx, k);
  cpx(ctx, k);
  replay(ctx, k);
  savedGame(ctx, k);
  playerPro(ctx, k);
  highScores(ctx, k);
}

export function games(ctx) {
  const k = makeKit(ctx);
  const each = (item, format) => ctx.fixture(item, format, () => k.parseResult(format, item.bytes), { op: "parse" });
  for (const e of ctx.entries(/\.TRN$/i)) { each(e, "trn"); each(e, "series"); }
  for (const e of ctx.entries(/\.(RPL|REP)$/i)) {
    each(e, "replay");
    // 4x4 Evolution's replays open with a "Version" pair; without it they read as MTM2's.
    const text = new TextDecoder("latin1").decode(e.bytes);
    if (/^version\r?\n[^\n]*\n/i.test(text)) {
      ctx.fixture(e, "replay", () => k.parseResult("replay", dropLines(e.bytes, 2)), { op: "parse", skipLines: 2 });
    }
  }
  for (const e of ctx.entries(/\.CPX$/i)) each(e, "cpx");
  for (const e of ctx.entries(/\.GST$/i)) each(e, "ghost");
  for (const f of ctx.looseFiles(/\.(trn|trs)$/i)) { each(f, "trn"); each(f, "series"); }
  for (const f of ctx.looseFiles(/\.rpl$/i)) each(f, "replay");
  for (const f of ctx.looseFiles(/\.cpx$/i)) each(f, "cpx");
  for (const f of ctx.looseFiles(/\.gst$/i)) each(f, "ghost");
  for (const f of ctx.looseFiles(/\.mtm$/i)) each(f, "saved-game");
  for (const f of ctx.looseFiles(/(^|[\\/])player\.pro$/i)) each(f, "player-pro");
  for (const f of ctx.looseFiles(/(^|[\\/])MTM2 High Scores$/)) each(f, "high-scores");
}

/** The bytes after the first `n` "\n"-ended lines (the Rust test does the same for `skipLines`). */
function dropLines(bytes, n) {
  let at = 0;
  for (let i = 0; i < n; i++) at = bytes.indexOf(10, at) + 1;
  return bytes.subarray(at);
}
