import { readFileSync } from "node:fs";
import { test } from "node:test";
import assert from "node:assert/strict";
import { buildDomainGraph, neighborhood } from "../src/domainGraph.js";

const model = JSON.parse(
  readFileSync(new URL("../src/example.json", import.meta.url), "utf8"),
);
const graph = buildDomainGraph(model);
const focus = (name) =>
  neighborhood(
    graph,
    graph.nodes.find((n) => n.id === "class:" + name),
  );

test("table membership includes join tables and deduplicates mapped columns", () => {
  assert.equal(graph.nodes.filter((n) => n.type === "table").length, 6);
  assert.equal(graph.edges.filter((e) => e.type === "membership").length, 6);
  assert.deepEqual(focus("Person").sources, model.objects[0].sources);
  assert.deepEqual(focus("Person").properties, model.objects[0].properties);
});

test("parallel links between the same classes retain separate rules", () => {
  const links = focus("Person").neighbors.filter(
    (n) => n.peer.ref === "Department",
  );
  assert.deepEqual(
    links.map((n) => n.link.method),
    ["FOREIGN_KEY", "OBJECT_BACKED"],
  );
  assert.equal(focus("Project").neighbors[0].reverse, true);
  assert.equal(focus("Project").neighbors[0].link.inverse, "members");
});

test("self links are displayed once and missing endpoints never produce dangling edges", () => {
  const self = { name: "reportsTo", from: "Person", to: "Person" };
  const g = buildDomainGraph({
    ...model,
    links: [self, self, { ...self, name: "missing", to: "Unknown" }],
  });
  assert.equal(g.unavailableRelationships, 1);
  const person = g.nodes.find((n) => n.id === "class:Person");
  const { neighbors } = neighborhood(g, person);
  assert.equal(neighbors.length, 1);
  assert.equal(neighbors[0].peer, person);
});
