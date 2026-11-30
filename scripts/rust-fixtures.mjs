#!/usr/bin/env node
/*
  Conformance fixtures for the Rust port (rust/). The TypeScript library is canonical: this script runs the built
  library (dist/, so `npm run build` first) and writes what it decodes as JSON, which the Rust crates' tests must
  reproduce exactly.

  - rust/fixtures/synthetic/: small inputs made here with the TS writers. No game data, so they are committed.
  - rust/fixtures/games/: decoded from the player's own game files under $OPENPHOTEX_GAMES (default ~/games).
    Game data is never committed (rust/.gitignore keeps this folder out).

  Each format group is a plugin in scripts/rust-fixtures/<group>.mjs exporting `synthetic(ctx)` and/or
  `games(ctx)`; see the context below for what a plugin gets.

  Usage: node scripts/rust-fixtures.mjs [--games] [--only-game mtm2] [--group texture,pod]
*/
import { createHash } from "node:crypto";
import { mkdirSync, readdirSync, readFileSync, statSync, writeFileSync, existsSync } from "node:fs";
import { dirname, join, relative } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const OUT = join(ROOT, "rust", "fixtures");
const lib = await import(pathToFileURL(join(ROOT, "dist", "index.js")).href);
const VERSION = JSON.parse(readFileSync(join(ROOT, "package.json"), "utf8")).version;
const SOURCE = `openphotex-ts ${VERSION}`;
const GAMES = process.env.OPENPHOTEX_GAMES ?? join(process.env.HOME ?? "", "games");

const args = process.argv.slice(2);
const opt = (name) => (args.includes(name) ? args[args.indexOf(name) + 1] : null);
const onlyGame = opt("--only-game");
const groups = opt("--group")?.split(",") ?? null;

const sha256 = (bytes) => createHash("sha256").update(bytes).digest("hex");

/**
 * A JSON value for a fixture. Integer typed arrays become `{ $bytes: { type, length, sha256 } }` (the hash of
 * their little-endian bytes); float typed arrays `{ $floats: { type, length, step, values } }`, compared within a
 * tolerance (the port need not reproduce JavaScript's floating point bit for bit); Maps plain objects, Sets arrays; `undefined` fields are left out, as JSON.stringify does.
 * The Rust side (rust/crates/openphotex/tests/common) hashes its numbers the same way by `type`.
 */
const FLOAT_KEEP = 200000;
function plain(value) {
  // Float arrays keep their values (sampled past FLOAT_KEEP) so Rust can match them within a tolerance.
  if (value instanceof Float32Array || value instanceof Float64Array) {
    const step = Math.max(1, Math.ceil(value.length / FLOAT_KEEP));
    const values = [];
    for (let i = 0; i < value.length; i += step) values.push(value[i]);
    return { $floats: { type: value.constructor.name, length: value.length, step, values } };
  }
  if (ArrayBuffer.isView(value) && !(value instanceof DataView)) {
    const bytes = new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
    return { $bytes: { type: value.constructor.name, length: value.length, sha256: sha256(bytes) } };
  }
  if (value instanceof ArrayBuffer) return plain(new Uint8Array(value));
  if (value instanceof Map) return Object.fromEntries([...value].map(([k, v]) => [String(k), plain(v)]));
  if (value instanceof Set) return [...value].map(plain);
  if (Array.isArray(value)) return value.map(plain);
  if (typeof value === "bigint") return Number(value);
  if (value && typeof value === "object") {
    const out = {};
    for (const [k, v] of Object.entries(value)) if (v !== undefined && typeof v !== "function") out[k] = plain(v);
    return out;
  }
  return value;
}

function write(path, json) {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, JSON.stringify(json, null, 1) + "\n");
}

function* files(dir) {
  for (const name of readdirSync(dir).sort()) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) yield* files(path);
    else yield path;
  }
}

const safe = (s) => s.replace(/[\\/:*?"<>|]/g, "_");

/** The archives under GAMES, parsed once. */
let archiveCache = null;
function archives() {
  if (archiveCache) return archiveCache;
  archiveCache = [];
  if (!existsSync(GAMES)) return archiveCache;
  for (const game of readdirSync(GAMES).sort()) {
    if (onlyGame && game !== onlyGame) continue;
    const dir = join(GAMES, game);
    if (!statSync(dir).isDirectory()) continue;
    for (const path of files(dir)) {
      if (!/\.(pod|epd)$/i.test(path)) continue;
      try {
        const bytes = readFileSync(path);
        archiveCache.push({ game, path, rel: relative(GAMES, path), archive: lib.parsePod(bytes) });
      } catch { /* the pod group records rejected archives */ }
    }
  }
  return archiveCache;
}

/**
 * The context a plugin gets.
 *
 * - `lib`: the built TS library; `plain`, `sha256`.
 * - `synthetic(name, bytes, run, options)`: write `synthetic/<group>/<name>.bin` (when `bytes` is given) and its
 *   fixture `{ source, kind, file, sha256, options, result | error }`.
 * - `entries(regex)`: every POD entry under GAMES whose name matches, as `{ game, pod, entry, bytes, archive }`
 *   (`pod` relative to GAMES).
 * - `looseFiles(regex)`: every loose file under GAMES whose path matches, as `{ game, file, bytes }`.
 * - `fixture(item, kind, run, options)`: run `run()` and write its result (or error) for a POD entry or a
 *   loose file, under `games/<kind>/`. `options` are recorded so the Rust test passes the same ones.
 * - `count(kind)`: how many fixtures of `kind` were written so far.
 *
 * A plugin also exports `kinds`, the game fixture kinds it writes, so a run clears them first.
 * Identical inputs (by sha256, kind and options) are written once.
 */
function makeContext(group) {
  const counts = new Map();
  const written = new Set();
  const result = (run) => {
    try {
      return { result: plain(run()) };
    } catch (error) {
      return { error: String(error?.code ?? error?.name ?? error), message: String(error?.message ?? error) };
    }
  };
  const bump = (kind) => counts.set(kind, (counts.get(kind) ?? 0) + 1);
  return {
    lib, plain, sha256, GAMES,
    synthetic(name, bytes, run, options = null) {
      const dir = join(OUT, "synthetic", group);
      mkdirSync(dir, { recursive: true });
      let file = null;
      if (bytes) {
        file = `${group}/${name}.bin`;
        writeFileSync(join(OUT, "synthetic", file), bytes);
      }
      write(join(dir, `${name}.json`), { source: SOURCE, kind: name, file, sha256: bytes ? sha256(bytes) : null, options, ...result(run) });
      bump(name);
    },
    *entries(regex) {
      for (const a of archives()) {
        const matching = a.archive.entries.filter((e) => regex.test(e.name));
        if (!matching.length) continue;
        const bytes = readFileSync(a.path);
        for (const e of matching) {
          yield { game: a.game, pod: a.rel, entry: e.name, index: e.index, bytes: lib.readPodEntry(bytes, e), archive: a.archive, podBytes: bytes };
        }
      }
    },
    *looseFiles(regex) {
      if (!existsSync(GAMES)) return;
      for (const game of readdirSync(GAMES).sort()) {
        if (onlyGame && game !== onlyGame) continue;
        const dir = join(GAMES, game);
        if (!statSync(dir).isDirectory()) continue;
        for (const path of files(dir)) {
          const rel = relative(GAMES, path);
          if (regex.test(rel)) yield { game, file: rel, bytes: readFileSync(path) };
        }
      }
    },
    fixture(item, kind, run, options = null) {
      // One fixture per distinct input: the same palette or model ships in many archives.
      const digest = sha256(item.bytes);
      const once = `${kind}|${digest}|${JSON.stringify(options)}`;
      if (written.has(once)) return;
      written.add(once);
      const where = item.pod ? { pod: item.pod, entry: item.entry, index: item.index } : { file: item.file };
      const name = item.pod ? `${safe(item.pod)}/${item.index}-${safe(item.entry)}` : safe(item.file);
      const suffix = options ? `.${sha256(Buffer.from(JSON.stringify(options))).slice(0, 8)}` : "";
      write(join(OUT, "games", kind, `${name}${suffix}.json`), {
        source: SOURCE, kind, ...where, sha256: digest, options, ...result(run),
      });
      bump(kind);
    },
    count: (kind) => counts.get(kind) ?? 0,
    counts,
  };
}

const pluginDir = join(ROOT, "scripts", "rust-fixtures");
const { rmSync } = await import("node:fs");
for (const file of readdirSync(pluginDir).filter((f) => f.endsWith(".mjs")).sort()) {
  const group = file.replace(/\.mjs$/, "");
  if (groups && !groups.includes(group)) continue;
  const plugin = await import(pathToFileURL(join(pluginDir, file)).href);
  const ctx = makeContext(group);
  // A group's game fixtures are rewritten whole, so none from an older run linger.
  if (args.includes("--games") && plugin.kinds) for (const k of plugin.kinds) rmSync(join(OUT, "games", k), { recursive: true, force: true });
  plugin.synthetic?.(ctx);
  if (args.includes("--games")) plugin.games?.(ctx);
  console.log(`${group}: ${[...ctx.counts].map(([k, n]) => `${k} ${n}`).join(", ") || "nothing"}`);
}
