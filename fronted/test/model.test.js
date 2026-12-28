import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { normalize, rename, setMethod, columnType } from "../src/model.ts";
import { request } from "../src/api.ts";
const example = (logical = false) =>
  normalize(
    JSON.parse(
      readFileSync(new URL("../src/example.json", import.meta.url), "utf8"),
    ),
    logical,
  );

test("offline example keeps identities and cardinalities without physical mappings", () => {
  const m = example(true);
  assert.ok(
    m.objects.every(
      (o) =>
        !o.sources.length && o.properties.every((p) => !p.table && !p.column),
    ),
  );
  assert.ok(
    m.links.every(
      (l) =>
        l.method === "LOGICAL" && !l.table && !l.foreignProperty && !l.backing,
    ),
  );
  assert.equal(m.links.at(-1).cardinality, "MANY_TO_MANY");
  const entries = [
    ...m.objects,
    ...m.links,
    ...m.objects.flatMap((o) => o.properties),
  ];
  const ids = entries.map((e) => e.id);
  assert.equal(new Set(ids).size, entries.length);
  normalize(m);
  assert.deepEqual(
    entries.map((e) => e.id),
    ids,
  );
});
test("renaming definitions updates only their own dependent endpoints, titles and foreign keys", () => {
  const m = example(),
    p = m.objects[0];
  rename(m, p, "Staff");
  assert.equal(m.links[0].from, "Staff");
  assert.equal(m.links[2].to, "Staff");
  rename(m, p.properties[0], "displayName");
  assert.equal(p.title, "displayName");
  rename(m, p.properties[1], "departmentCode");
  assert.equal(m.links[0].foreignProperty, "departmentCode");
  assert.equal(m.links[3].foreignProperty, "deptId");
  rename(m, m.links[2], "jobHolder");
  assert.equal(m.links[4].sourceLink, "jobHolder");
  rename(m, m.objects[3], "Job");
  assert.equal(m.links[4].backing, "Job");
});
test("switching mapping methods clears fields specific to the previous method", () => {
  const m = example();
  for (const l of m.links) {
    setMethod(l, "LOGICAL");
    assert.equal(l.cardinality, "MANY_TO_ONE");
    for (const k of [
      "table",
      "foreignProperty",
      "backing",
      "sourceLink",
      "targetLink",
      "sourceColumn",
      "targetColumn",
    ])
      assert.ok(!(k in l));
    setMethod(l, "JOIN_TABLE");
    assert.equal(l.cardinality, "MANY_TO_MANY");
  }
  assert.deepEqual(
    ["timestamptz", "numeric", "int8", "bool", "varchar"].map(columnType),
    ["DATETIME", "DECIMAL", "INT", "BOOLEAN", "STRING"],
  );
});
test("large PostgreSQL integer keys survive response parsing for link traversal", async () => {
  const row = await request(
    'data:application/json,{"id":9223372036854775807,"value":42}',
  );
  assert.equal(row.id, "9223372036854775807");
  assert.equal(row.value, 42);
});

test("import of API definitions without UUIDs reuses existing model identities", () => {
  const m = example(),
    raw = JSON.parse(
      readFileSync(new URL("../src/example.json", import.meta.url), "utf8"),
    );
  normalize(raw, false, m);
  assert.deepEqual(raw, m);
});
