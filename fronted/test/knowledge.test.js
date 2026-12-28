import test from "node:test";
import assert from "node:assert/strict";
import { filters, sync } from "../src/knowledge.ts";

test("knowledge filters retain Unicode, spaces and identifiers without empty fields", () => {
  const params = new URLSearchParams(
    filters({
      q: "人员 & 关系",
      table: "hr.people",
      domain: "",
      source: undefined,
    }),
  );
  assert.deepEqual(Object.fromEntries(params), {
    q: "人员 & 关系",
    table: "hr.people",
  });
});
test("sync uses the created run, requeues only deferred items and finishes once", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url, init) => {
    assert.equal(init.headers["X-OC-Request"], "1");
    const data = JSON.parse(init.body);
    calls.push([url, data]);
    return Response.json(
      [
        { runId: 4 },
        [{ outcome: "CREATED" }, { outcome: "NOT_ATTEMPTED" }],
        [{ outcome: "UNCHANGED" }],
        { state: "FINISHED" },
      ][calls.length - 1],
    );
  });
  const progress = [];
  const result = await sync(
    { id: "demo", revision: 3 },
    [{ title: "one" }, { title: "two" }],
    false,
    (n) => progress.push(n),
  );
  assert.deepEqual(progress, [1, 2]);
  assert.equal(result.state, "FINISHED");
  assert.deepEqual(calls[2], [
    "/api/knowledge/sources/demo/runs/4/merge",
    [{ title: "two" }],
  ]);
  assert.equal(
    calls[3][0],
    "/api/knowledge/sources/demo/runs/4/finish?force=false",
  );
});
test("failed merge aborts without force or reconciliation", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url) => {
    calls.push(url);
    if (calls.length === 2) throw Error("offline");
    return Response.json({ runId: 7 });
  });
  await assert.rejects(
    sync({ id: "test", revision: 1 }, [{}], true, () => {}),
    /offline/,
  );
  assert.equal(
    calls.at(-1),
    "/api/knowledge/sources/test/runs/7/finish?abort=true",
  );
});
