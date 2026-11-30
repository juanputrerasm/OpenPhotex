/*
  POD archives (src/pod/). Synthetic: archives made with the TS writers. Games: every archive's directory and the
  sha256 of every payload. Written as synthetic/pod/<name>.pod + .json and games/pod/<path>.json,
  that rust/crates/openphotex/tests/pod_fixtures.rs reads.
*/
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const OUT = join(dirname(fileURLToPath(import.meta.url)), "..", "..", "rust", "fixtures");
const SOURCE = () => `openphotex-ts ${JSON.parse(readFileSync(join(OUT, "..", "..", "package.json"), "utf8")).version}`;

function podFixture(ctx, bytes, file) {
  const archive = ctx.lib.parsePod(bytes);
  return {
    source: SOURCE(), kind: "pod", file, sha256: ctx.sha256(bytes),
    archive: ctx.plain(archive),
    payloads: archive.entries.map((e) => ctx.sha256(ctx.lib.readPodEntry(bytes, e))),
  };
}

function write(path, json) {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, JSON.stringify(json, null, 1) + "\n");
}

export const kinds = ["pod"];

export function synthetic(ctx) {
  const text = (s) => new TextEncoder().encode(s);
  const cases = {
    "pod1-basic": ctx.lib.writePod1("Synthetic POD1", [
      { name: "DATA\\HELLO.TXT", data: text("hello") },
      { name: "ART\\EMPTY.RAW", data: new Uint8Array(0) },
      { name: "data\\lower.ini", data: text("[a]\r\nb=1\r\n") },
    ]),
    "pod2-basic": ctx.lib.writePod2("Synthetic POD2", [
      { name: "DATA\\HELLO.TXT", data: text("hello"), timestamp: 0x12345678 },
      { name: "MODELS\\X.BIN", data: new Uint8Array([0, 1, 2, 3, 255]) },
    ]),
  };
  for (const [name, bytes] of Object.entries(cases)) {
    mkdirSync(join(OUT, "synthetic", "pod"), { recursive: true });
    writeFileSync(join(OUT, "synthetic", "pod", `${name}.pod`), bytes);
    write(join(OUT, "synthetic", "pod", `${name}.json`), podFixture(ctx, bytes, `${name}.pod`));
    ctx.counts.set("pod", (ctx.counts.get("pod") ?? 0) + 1);
  }
}

export function games(ctx) {
  // Every archive under GAMES, through the same walk the context uses for entries().
  const seen = new Set();
  for (const item of ctx.entries(/./)) {
    if (seen.has(item.pod)) continue;
    seen.add(item.pod);
    write(join(OUT, "games", "pod", `${item.pod}.json`), podFixture(ctx, item.podBytes, item.pod));
    ctx.counts.set("pod", (ctx.counts.get("pod") ?? 0) + 1);
  }
}
