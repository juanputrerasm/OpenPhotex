/*
  Counts in damaged text files: a list ends with its file whatever the count says, and a negative
  one is empty. Each of these used to read on until memory ran out, or never end.
*/
import test from "node:test";
import assert from "node:assert/strict";
import { parseCockpitLayout, parseEvoScript, parseEvoSit, parseHbNavPoints, parseNavPoints } from "../src/index.ts";

const bytes = (text: string) => new TextEncoder().encode(text);

test("navigation points: a target list ends with the file", () => {
  const [point] = parseNavPoints(bytes("1\r\n0\r\n0,0,0\r\nT\r\n99999999999\r\n4\r\n9"), 256);
  assert.deepEqual(point.targets, [4, 9]);
});

test("Hellbender navigation points: a target list ends with its entry", () => {
  const entry = ["0", "0,0,0", "!priority,time", "1,2", "@completion sound", "null", "null: line ignored", "; proximity sound", "null", "T", "99999999999", "4", "9", "---"];
  const [point] = parseHbNavPoints(bytes(["1", ...entry].join("\r\n")), 256);
  assert.deepEqual(point?.targets, [4, 9]);
});

test("a cockpit whose mirrors run past the end is null", () => {
  assert.equal(parseCockpitLayout("; bg\nM\n; w\n" + "1\n".repeat(16) + "99999999999\n"), null);
});

test("an Evo 2 .SIT with a negative box type count reads on", () => {
  for (const count of [-1, -2, -9]) {
    const sit = ["version", "7", "X.LVL", "*** Boxes ***", "// boxTypeList", `${count}`, "// Box data list", "{ 1 CCollide", "1,2,3 // wPos", "} CCollide"].join("\n");
    assert.equal(parseEvoSit(bytes(sit), "X.SIT").boxes.length, 1, `${count}`);
  }
});

test("an arrow inside a quoted argument does not split an Evo script's rule", () => {
  const { rules, warnings } = parseEvoScript(bytes('Message("a -> b")\nseen -> Message("c -> d")'), "X.SC");
  assert.deepEqual(warnings, []);
  assert.deepEqual(rules.map((r) => [r.conditions.length, r.actions[0].args[0]]), [[0, "a -> b"], [1, "c -> d"]]);
});
