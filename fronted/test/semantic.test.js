import test from "node:test";
import assert from "node:assert/strict";
import { compatibleSchema, progress } from "../src/semantic.ts";
import { acceptSuggestions, targetsFor } from "../src/generation.ts";
test("stale table definitions and removed tables prevent semantic plan reuse", () => {
  const t = {
    table: "a.t",
    columns: [{ column: "id", type: "text", key: true }],
  };
  assert.equal(compatibleSchema([t], [structuredClone(t)]), true);
  assert.equal(compatibleSchema([], [t]), false);
  assert.equal(compatibleSchema([t], [{ ...t, columns: [] }]), false);
});
test("compilation reserves completion until the server reconciles mappings", () => {
  const job = {
    status: "RUNNING",
    state: { schema: [{}, {}], terms: { people: {} }, failures: {} },
  };
  assert.equal(progress(job), 50);
  job.state.failures.contact = "invalid";
  assert.ok(progress(job) < 100);
  job.status = "DONE";
  assert.equal(progress(job), 100);
});
test("logical sources cannot enable physical links or act as physical targets", () => {
  const f = {
    column: "person",
    target: "a.staff",
    include: true,
    enabled: false,
  };
  const p = { role: "LOGICAL", key: "id", table: "a.people", columns: [f] };
  acceptSuggestions([p], () => ["a.staff"]);
  assert.equal(f.enabled, false);
  assert.equal(
    targetsFor(
      [p],
      [{ table: p.table, columns: [{ column: "id", key: true }] }],
      { objects: [] },
    ).size,
    0,
  );
});
