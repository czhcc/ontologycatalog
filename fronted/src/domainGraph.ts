// Adapted from Unity Catalog ui-new/web/src/lib/domainGraph.ts (Apache-2.0).
// The published snapshot replaces protobuf pages. Keep each relationship as a
// directed edge even when its endpoint pair is shared with another relationship.
import { displayDomain } from "./model.ts";
import type {
  Model,
  Edition,
  Target,
  Asset,
  Link,
  ObjectType,
  Property,
  Notes,
  Source,
} from "./model.ts";
export type NodeType =
  | "domain"
  | "class"
  | "table"
  | "property"
  | "external"
  | "article"
  | "snippet"
  | "relationship"
  | "url";
export interface NodeData extends Partial<ObjectType>, Partial<Link> {
  description?: string;
  notes?: Notes;
}
export interface GraphNode {
  id: string;
  ref: string;
  name: string;
  type: NodeType;
  degree: number;
  data: NodeData;
}
export interface Edge {
  from: string;
  to: string;
  type: string;
  id?: string;
  label?: string;
  relationship?: Link;
}
export interface GraphData {
  nodes: GraphNode[];
  edges: Edge[];
  unavailableRelationships: number;
}
export function endpointName(graph: GraphData | undefined, code?: string) {
  if (!code) return "";
  const id = code.startsWith("@")
    ? "external:" + code.slice(1)
    : "class:" + code;
  return graph?.nodes.find((n) => n.id === id)?.name ?? code;
}
export function buildDomainGraph(
  model: Model,
  pages: Edition[] = [],
  targets: Target[] = [],
  assets: Asset[] = [],
): GraphData {
  const nodes: GraphNode[] = [],
    edges: Edge[] = [];
  const domainNodeId = "domain:" + model.domain;
  const classes = new Map<string, string>(),
    tableIds = new Map<string, string>(),
    seen = new Set();
  const addNode = (
    type: NodeType,
    ref: string,
    name: string,
    data: NodeData = {},
  ) => {
    const id = type + ":" + ref;
    nodes.push({ id, type, ref, name, data, degree: 0 });
    return id;
  };
  addNode("domain", model.domain, displayDomain(model), model);
  const addTypedEdge = (
    type: string,
    from: string,
    to: string,
    label?: string,
  ) => {
    if (!from || !to) return;
    const id = JSON.stringify([type, from, to, label]);
    if (seen.has(id)) return;
    seen.add(id);
    edges.push({ type, from, to, id, label });
  };
  function table(name: string) {
    if (!tableIds.has(name)) {
      const target = addNode("table", name, name);
      tableIds.set(name, target);
      addTypedEdge("membership", domainNodeId, target, "");
    }
    return tableIds.get(name)!;
  }
  for (const o of model.objects) {
    const id = addNode("class", o.name, o.label, o);
    classes.set(o.name, id);
    for (const s of o.sources)
      addTypedEdge("mapping", id, table(s.table), s.column);
    for (const p of o.properties) {
      const pid = addNode("property", o.name + "." + p.name, p.label, p);
      addTypedEdge("property", pid, id, "property of");
      if (p.table) addTypedEdge("mapping", pid, table(p.table), p.column);
    }
  }
  for (const target of targets) {
    const ref = "@" + target.id;
    if (
      target.type === "CLASS" &&
      model.links.some((l) => l.from === ref || l.to === ref)
    ) {
      classes.set(
        ref,
        addNode(
          "external",
          target.id,
          (target.domainName || target.domain) + " / " + target.name,
          target,
        ),
      );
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
    if (link.method === "JOIN_TABLE") {
      const join = table(link.table!);
      addTypedEdge("mapping", from, join, link.sourceColumn);
      addTypedEdge("mapping", to, join, link.targetColumn);
    }
    edges.push({ type: "relationship", from, to, relationship: link });
  }
  for (const a of assets) if (a.domains.includes(model.domain)) table(a.table);
  for (const { page } of pages) addNode("article", page.id, page.title, page);
  const byUuid = new Map(
    nodes.filter((n) => n.data?.id).map((n) => [n.data.id, n.id]),
  );
  const definitions: { id: string; data: NodeData }[] = nodes.filter(
    (n) => n.data?.notes,
  );
  for (const link of model.links) {
    if (!link.id) continue;
    const id = "relationship:" + link.id;
    byUuid.set(link.id, id);
    definitions.push({ id, data: link });
  }
  function ensure(id: string) {
    if (!id || nodes.some((n) => n.id === id)) return;
    const link = model.links.find((l) => id === "relationship:" + l.id);
    if (link) {
      addNode("relationship", link.id!, link.label, link);
      addTypedEdge("endpoint", classes.get(link.from)!, id, "源");
      addTypedEdge("endpoint", id, classes.get(link.to)!, "目标");
    }
  }
  for (const n of definitions)
    for (const ref of n.data.notes?.refs || []) {
      ensure(n.id);
      let target = byUuid.get(ref.target);
      if (ref.table) target = table(ref.table);
      else if (ref.url) {
        target = "url:" + ref.url;
        if (!nodes.some((n) => n.id === target))
          addNode("url", ref.url, new URL(ref.url).hostname);
      } else if (!target) {
        const t = targets.find((t) => t.id === ref.target);
        if (!t) continue;
        target = addNode(
          "external",
          t.id,
          (t.domainName || t.domain) + " / " + t.name,
          t,
        );
        byUuid.set(t.id, target);
      }
      ensure(target);
      addTypedEdge("semantic", n.id, target, ref.category);
    }
  for (const n of nodes)
    if (["class", "article"].includes(n.type))
      addTypedEdge("contains", domainNodeId, n.id, "");
  const degree = new Map();
  for (const edge of edges) {
    degree.set(edge.from, (degree.get(edge.from) ?? 0) + 1);
    degree.set(edge.to, (degree.get(edge.to) ?? 0) + 1);
  }
  for (const node of nodes) node.degree = degree.get(node.id) ?? 0;
  return { nodes, edges, unavailableRelationships };
}

export function neighborhood(graph: GraphData, focus: GraphNode) {
  const nodes = new Map(graph.nodes.map((n) => [n.id, n]));
  const neighbors = [];
  const properties: Property[] = [],
    sources: Source[] = [];
  for (const edge of graph.edges) {
    if (edge.type === "property" && edge.to === focus.id)
      properties.push(nodes.get(edge.from)!.data as Property);
    if (
      edge.type === "mapping" &&
      edge.from === focus.id &&
      focus.data.sources?.some(
        (s) => s.table === nodes.get(edge.to)!.ref && s.column === edge.label,
      )
    )
      sources.push({ table: nodes.get(edge.to)!.ref, column: edge.label! });
    if (
      edge.type !== "relationship" ||
      (edge.from !== focus.id && edge.to !== focus.id)
    )
      continue;
    const reverse = edge.from !== focus.id;
    neighbors.push({
      reverse,
      link: edge.relationship!,
      peer: nodes.get(reverse ? edge.from : edge.to)!,
    });
  }
  return { neighbors, properties, sources };
}
