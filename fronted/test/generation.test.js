import assert from "node:assert/strict";
import test from "node:test";
import { acceptSuggestions, targetsFor } from "../src/generation.ts";

test("a merge or skipped table does not offer a separate target", () => {
  const names = ["primary", "detail", "skip", "existing"];
  const tables = names.map((table) => ({
    table,
    columns: [{ column: "id", key: true, type: "text" }],
  }));
  const plans = ["OBJECT", "MERGE", "SKIP"].map((role, i) => ({
    role,
    table: names[i],
    key: "id",
  }));
  const base = {
    objects: [{ sources: [{ table: "existing", column: "id" }] }],
  };
  assert.deepEqual(
    [...targetsFor(plans, tables, base)].sort(),
    [
      ["existing", "text"],
      ["primary", "text"],
    ],
  );
});
test("accept only compatible suggestions and require both ends of a backed link", () => {
  const cols = ["person", "project"].map((column) => ({
    column,
    include: true,
    enabled: false,
    target: column,
  }));
  const edge = {
    role: "EDGE",
    columns: cols,
    left: "person",
    right: "project",
    key: "id",
    connect: false,
  };
  acceptSuggestions([edge], () => ["person"]);
  assert.equal(cols[0].enabled, true);
  assert.equal(cols[1].enabled, false);
  assert.equal(edge.connect, false);
  cols[1].include = false;
  acceptSuggestions([edge], () => ["person", "project"]);
  assert.equal(edge.connect, false);
  cols[1].include = true;
  acceptSuggestions([edge], () => ["person", "project"]);
  assert.equal(edge.connect, true);
});
