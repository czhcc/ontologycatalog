import { test } from "node:test";
import assert from "node:assert/strict";
import { argumentsOf, example } from "../src/toolForm.ts";
const schema = {
  properties: {
    domain: { type: "string" },
    filters: { type: "array" },
    offset: { type: "integer" },
  },
  required: ["domain"],
};
test("MCP form only submits declared fields and parses arrays and offsets", () => {
  assert.deepEqual(
    argumentsOf(schema, {
      domain: "hr",
      filters: "[]",
      offset: "0",
      secret: "ignore",
    }),
    { domain: "hr", filters: [], offset: 0 },
  );
});
test("MCP form rejects missing required values and malformed array input", () => {
  assert.throws(() => argumentsOf(schema, {}));
  assert.throws(() =>
    argumentsOf(schema, { domain: "hr", filters: "invalid" }),
  );
});
test("MCP defaults respect active domain and schema values", () => {
  assert.equal(
    example("domain", schema.properties.domain, "finance"),
    "finance",
  );
  assert.equal(
    example("max_results", { type: "integer", default: 5 }, "hr"),
    5,
  );
});
