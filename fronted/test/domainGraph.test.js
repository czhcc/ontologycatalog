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

test("logical models, knowledge and external references need no table", () => {
  const g = buildDomainGraph(
    {
      domain: "sales",
      objects: [
        {
          id: "o",
          name: "Buyer",
          label: "客户",
          sources: [],
          properties: [{ name: "desc", label: "简述" }],
          notes: { refs: [{ category: "CHILD_OF", target: "p" }] },
        },
      ],
      links: [{ id: "l", name: "team", from: "Buyer", to: "@p" }],
    },
    [
      {
        page: {
          id: "k",
          title: "规则",
          notes: { refs: [{ category: "RELATED_ASSETS", target: "o" }] },
        },
      },
    ],
    [{ id: "p", name: "人员", domain: "hr", type: "CLASS" }],
  );
  assert.equal(g.nodes.filter((n) => n.type === "table").length, 0);
  assert.equal(g.nodes.filter((n) => n.type === "external").length, 1);
  assert.equal(g.edges.filter((e) => e.type === "semantic").length, 2);
  assert.equal(g.unavailableRelationships, 0);
});

test("ring layout, fit and inverse transforms stay finite", async () => {
  const { placeRing, fitView, clientToView } = await import(
    "../src/ucLayout.js"
  );
  const ring = placeRing([{ r: 20 }, { r: 10 }, { r: 20 }], 42);
  assert.equal(ring.angles.length, 3);
  assert.ok(ring.radius > 60);
  const v = fitView(
    { minX: -20, maxX: 20, minY: -10, maxY: 10 },
    { width: 600, height: 300 },
    { width: 0 },
  );
  const p = clientToView(
    { a: v.scale, b: 0, c: 0, d: v.scale, e: v.x, f: v.y },
    300,
    150,
  );
  assert.ok(Math.abs(p.x) < 0.01 && Math.abs(p.y) < 0.01);
});
