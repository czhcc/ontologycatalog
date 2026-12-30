import { test } from "node:test";
import assert from "node:assert/strict";
import {
  chatModels,
  draft,
  saveModel,
  deleteModel,
  testModel,
} from "../src/models.ts";

const profile = {
  id: "123",
  modelType: "CHAT",
  modelName: "test-chat",
  name: "建模助手",
  enabled: true,
  preferred: true,
  version: 0,
  baseUrl: "https://example.invalid/v1",
};

test("model editor retains version zero and never copies opaque credentials", () => {
  const edit = draft({ ...profile, apiKey: "private", encryptedKey: "opaque" });
  assert.equal(edit.expectedVersion, 0);
  assert.equal(edit.apiKey, "");
  assert.equal(edit.preferred, true);
  assert.ok(!("encryptedKey" in edit));
  assert.equal(draft().enabled, true);
  assert.equal(draft().expectedVersion, undefined);
});

test("edit and delete send expected version, connection test sends no credentials", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (path, options) => {
    calls.push([path, options.method, options.body]);
    return new Response("{}");
  });
  const edit = draft(profile);
  await saveModel(edit, profile.id);
  await testModel(profile.id);
  await deleteModel(profile);
  assert.deepEqual(calls, [
    ["/api/models/123", "POST", JSON.stringify(edit)],
    ["/api/models/123/test", "POST", undefined],
    ["/api/models/123/delete", "POST", JSON.stringify({ expectedVersion: 0 })],
  ]);
});

test("embedding profiles preserve dimensions and cannot enter the chat selector", () => {
  const vector = {
    ...profile,
    id: "456",
    modelType: "EMBEDDING",
    dimensions: 512,
  };
  assert.equal(draft().modelType, "CHAT");
  assert.equal(draft(undefined, "EMBEDDING").modelType, "EMBEDDING");
  assert.equal(draft(vector).dimensions, 512);
  assert.equal(draft(vector).modelType, "EMBEDDING");
  assert.deepEqual(
    chatModels([vector, { ...profile, enabled: false }, profile]),
    [profile],
  );
});
