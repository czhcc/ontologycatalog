import { test } from "node:test";
import assert from "node:assert/strict";
import { sourceOf, schemaOf, sourceOptions } from "../src/sources.ts";
test("same schema and table in separate databases", () => {
  const tables = ["hr.people", "payroll:hr.people", "payroll:hr.bands"];
  assert.deepEqual(tables.map(sourceOf), ["default", "payroll", "payroll"]);
  assert.deepEqual(tables.map(schemaOf), ["hr", "hr", "hr"]);
  assert.deepEqual(
    sourceOptions(tables).map((o) => o.value),
    ["default", "payroll"],
  );
  assert.deepEqual(sourceOptions([]), []);
});
