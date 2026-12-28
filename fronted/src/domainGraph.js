// Adapted from Unity Catalog ui-new/web/src/lib/domainGraph.ts (Apache-2.0).
// The published snapshot replaces protobuf pages. Keep each relationship as a
// directed edge even when its endpoint pair is shared with another relationship.
export function buildDomainGraph(model) {
  const nodes = [],
    edges = [];
  const domainNodeId = "domain:" + model.domain;
  const classes = new Map(),
    tableIds = new Map(),
    seen = new Set();
  const addNode = (type, ref, name, data) => {
    const id = type + ":" + ref;
    nodes.push({ id, type, ref, name, data, degree: 0 });
    return id;
  };
  addNode("domain", model.domain, model.domain, model);
  const addTypedEdge = (type, from, to, label) => {
    const id = JSON.stringify([type, from, to, label]);
    if (seen.has(id)) return;
    seen.add(id);
    edges.push({ type, from, to, id, label });
  };
  function table(name) {
    if (!tableIds.has(name)) {
      const target = addNode("table", name, name);
      tableIds.set(name, target);
      addTypedEdge("membership", domainNodeId, target, "");
    }
    return tableIds.get(name);
  }
  for (const o of model.objects) {
    const id = addNode("class", o.name, o.label, o);
    classes.set(o.name, id);
    for (const s of o.sources)
      addTypedEdge("mapping", id, table(s.table), s.column);
    for (const p of o.properties) {
      const pid = addNode("property", o.name + "." + p.name, p.label, p);
      addTypedEdge("property", pid, id, "property of");
      addTypedEdge("mapping", pid, table(p.table), p.column);
    }
  }
  const relationships = new Set();
  let unavailableRelationships = 0;
  for (const link of model.links) {
    const from = classes.get(link.from),
      to = classes.get(link.to);
    if (!from || !to) {
      unavailableRelationships++;
      continue;
    }
    if (relationships.has(link.name)) continue;
    relationships.add(link.name);
    if (link.method === "JOIN_TABLE") table(link.table);
    edges.push({ type: "relationship", from, to, relationship: link });
  }
  const degree = new Map();
  for (const edge of edges) {
    degree.set(edge.from, (degree.get(edge.from) ?? 0) + 1);
    degree.set(edge.to, (degree.get(edge.to) ?? 0) + 1);
  }
  for (const node of nodes) node.degree = degree.get(node.id) ?? 0;
  return { nodes, edges, unavailableRelationships };
}

export function neighborhood(graph, focus) {
  const nodes = new Map(graph.nodes.map((n) => [n.id, n]));
  const neighbors = [];
  const properties = [],
    sources = [];
  for (const edge of graph.edges) {
    if (edge.type === "property" && edge.to === focus.id)
      properties.push(nodes.get(edge.from).data);
    if (edge.type === "mapping" && edge.from === focus.id)
      sources.push({ table: nodes.get(edge.to).ref, column: edge.label });
    if (
      edge.type !== "relationship" ||
      (edge.from !== focus.id && edge.to !== focus.id)
    )
      continue;
    const reverse = edge.from !== focus.id;
    neighbors.push({
      reverse,
      link: edge.relationship,
      peer: nodes.get(reverse ? edge.from : edge.to),
    });
  }
  return { neighbors, properties, sources };
}
