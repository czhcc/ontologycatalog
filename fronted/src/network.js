// SVG rendering for the Unity Catalog ring layout. Each edge keeps its own
// identity so parallel relationships and self-references remain selectable.
import {
  fitView,
  clientToView,
  placeRing,
  nodeRadius,
  fitLabel,
} from "./ucLayout.js";
import { categories } from "./knowledge.js";
const labels = {
  class: "对象",
  domain: "领域",
  table: "业务表",
  property: "属性",
  article: "知识页",
  external: "跨域引用",
  url: "网址",
  relationship: "关系",
};
const colors = {
  class: "#167c72",
  domain: "#192e47",
  table: "#4071b4",
  property: "#74859b",
  article: "#b77419",
  external: "#8956bd",
  url: "#936438",
  relationship: "#7053ae",
};
function svg(tag, attributes, text) {
  const el = document.createElementNS("http://www.w3.org/2000/svg", tag);
  for (const [k, v] of Object.entries(attributes)) el.setAttribute(k, v);
  if (text != null) el.textContent = text;
  return el;
}

export function layout(nodes) {
  const positions = new Map();
  const center = nodes.find((n) => n.type === "domain");
  if (center) positions.set(center.id, { x: 0, y: 0 });
  const core = nodes.filter((n) => n.type === "class");
  const satellites = nodes.filter(
    (n) => !["class", "domain", "property"].includes(n.type),
  );
  const props = nodes.filter((n) => n.type === "property");
  let inner = center ? 36 : 0;
  for (const group of [core, satellites, props]) {
    if (!group.length) continue;
    const ring = placeRing(
      group.map((n) => ({ r: 54 + nodeRadius(n.degree) * 0.35 })),
      inner,
    );
    const radius = Math.max(ring.radius, group === core ? 159 : inner + 78);
    group.forEach((n, i) => {
      const angle = ring.angles[i] + (group === core ? 0.18 : 0);
      positions.set(n.id, {
        x: Math.cos(angle) * radius * 1.56,
        y: Math.sin(angle) * radius,
      });
    });
    inner = radius + 48;
  }
  return positions;
}
export function drawNetwork(host, graph, edit) {
  host.innerHTML = `<div class="row map-tools"><label><input type="checkbox" checked id="showTables"> 业务表</label>
 <label><input type="checkbox" id="showProperties"> 属性</label>
 <label><input type="checkbox" id="showDomain"> 领域归属</label>
 <label><input type="checkbox" checked id="showKnowledge"> 知识与引用</label>
 <div class="push row"><button id="zoomOut" aria-label="缩小">−</button><span id="scale"></span><button id="zoomIn" aria-label="放大">＋</button><button id="fit">适应画布</button></div></div>
 <div class="netShell"><div class="mapStage"><svg id="scene" tabindex="0" role="group" aria-label="领域全图，方向键平移，加减号缩放，0 复位"></svg><div class="mapLegend"></div></div><div class="inspector"></div></div>`;
  const find = (s) => host.querySelector(s),
    scene = find("#scene"),
    panel = find(".inspector");
  const viewport = { width: 940, height: 600 };
  scene.setAttribute("viewBox", "0 0 940 600");
  const g = svg("g", {});
  const marker = svg("marker", {
    id: "arrow",
    viewBox: "0 0 10 10",
    refX: 9,
    refY: 5,
    markerWidth: 6,
    markerHeight: 6,
    orient: "auto-start-reverse",
  });
  marker.append(svg("path", { d: "M0,0 L10,5 L0,10Z", fill: "#558b9a" }));
  scene.append(marker, g);
  const byId = new Map(graph.nodes.map((n) => [n.id, n]));
  let view, bounds, drag;
  const center = { x: 470, y: 300 };
  function paint() {
    g.setAttribute(
      "transform",
      `translate(${view.x} ${view.y}) scale(${view.scale})`,
    );
    find("#scale").textContent = Math.round(view.scale * 100) + "%";
  }
  function fit() {
    view = fitView(bounds, viewport, { width: 0 });
    paint();
  }
  function zoom(factor, point = center) {
    const scale = Math.min(7, Math.max(0.025, view.scale * factor));
    for (const axis of ["x", "y"])
      view[axis] =
        point[axis] - ((point[axis] - view[axis]) * scale) / view.scale;
    view.scale = scale;
    paint();
  }
  function at(e) {
    return clientToView(scene.getScreenCTM(), e.clientX, e.clientY);
  }
  scene.onwheel = (e) => {
    e.preventDefault();
    zoom(e.deltaY < 0 ? 1.15 : 1 / 1.15, at(e));
  };
  scene.onpointerdown = (e) => {
    if (e.target.closest("[data-interactive]")) return;
    drag = at(e);
    scene.setPointerCapture(e.pointerId);
  };
  scene.onpointermove = (e) => {
    if (!drag) return;
    const p = at(e);
    view.x += p.x - drag.x;
    view.y += p.y - drag.y;
    drag = p;
    paint();
  };
  scene.onlostpointercapture =
    scene.onpointercancel =
    scene.onpointerup =
      () => (drag = null);
  scene.onkeydown = (e) => {
    if (e.key === "0") fit();
    else if ("+-=".includes(e.key)) zoom(e.key === "-" ? 0.8 : 1.25);
    else if (e.key.startsWith("Arrow")) {
      view.x += { ArrowLeft: 30, ArrowRight: -30 }[e.key] || 0;
      view.y += { ArrowUp: 30, ArrowDown: -30 }[e.key] || 0;
      paint();
    } else return;
    e.preventDefault();
  };
  find("#zoomIn").onclick = () => zoom(1.25);
  find("#zoomOut").onclick = () => zoom(0.8);
  find("#fit").onclick = fit;
  function element(tag, text, css) {
    const el = document.createElement(tag);
    el.textContent = text;
    el.className = css || "";
    panel.append(el);
    return el;
  }
  const edgeText = (e) =>
    e.relationship?.label || categories[e.label] || e.label || "归属";
  function details(n) {
    panel.replaceChildren();
    const data = n.data || {};
    element("span", labels[n.type], "badge");
    element("h2", n.name);
    element("code", data.name || n.ref);
    if (data.notes?.description || data.description)
      element("p", data.notes?.description || data.description);
    if (data.notes?.synonyms?.length)
      element("small", data.notes.synonyms.join(" · "));
    if (data.notes?.body) element("p", data.notes.body);
    if (data.id) element("small", data.id, "identity");
    if (n.type === "relationship") {
      element("p", data.from + " → " + data.to);
      element(
        "small",
        [
          data.cardinality,
          data.method,
          data.table || data.foreignProperty || data.backing,
        ]
          .filter(Boolean)
          .join(" · "),
      );
    }
    if (n.type === "class") {
      element("h3", "属性与来源");
      for (const s of data.sources)
        element("small", data.key + " ← " + s.table + "." + s.column);
      for (const p of data.properties)
        element(
          "small",
          p.label + " · " + (p.table ? p.table + "." + p.column : p.type),
        );
    }
    if (
      ["class", "property", "relationship", "table", "article"].includes(n.type)
    ) {
      const button = element(
        "button",
        n.type === "table"
          ? "查看资产"
          : n.type === "article"
            ? "查看知识页"
            : "编辑" + labels[n.type],
        "primary",
      );
      button.onclick = () => edit(n);
    }
    const incident = graph.edges.filter(
      (e) =>
        (e.from === n.id || e.to === n.id) &&
        !["property", "membership", "contains", "mapping"].includes(e.type),
    );
    if (incident.length) element("h3", "关联");
    for (const e of incident) {
      const other = byId.get(e.from === n.id ? e.to : e.from);
      if (!other) continue;
      element(
        "button",
        edgeText(e) + (e.from === n.id ? " → " : " ← ") + other.name,
        "inspect-link",
      ).onclick = () =>
        e.relationship
          ? details({
              type: "relationship",
              data: e.relationship,
              name: e.relationship.label,
            })
          : details(other);
    }
  }
  function interactive(el, n) {
    el.setAttribute("data-interactive", "");
    el.setAttribute("tabindex", "0");
    el.setAttribute("role", "button");
    el.setAttribute("aria-label", labels[n.type] + " " + n.name);
    el.onclick = () => {
      g.querySelector(".chosen")?.classList.remove("chosen");
      el.classList.add("chosen");
      details(n);
    };
    el.onkeydown = (e) => {
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        el.onclick();
      }
    };
  }
  function draw() {
    const nodes = graph.nodes.filter(
      (n) =>
        ({
          table: find("#showTables").checked,
          property: find("#showProperties").checked,
          domain: find("#showDomain").checked,
          class: true,
        })[n.type] ?? find("#showKnowledge").checked,
    );
    if (!nodes.length) nodes.push(graph.nodes[0]);
    const pos = layout(nodes);
    g.replaceChildren();
    const xs = Array.from(pos.values(), (p) => p.x),
      ys = Array.from(pos.values(), (p) => p.y);
    bounds = {
      minX: Math.min(...xs) - 85,
      maxX: Math.max(...xs) + 85,
      minY: Math.min(...ys) - 52,
      maxY: Math.max(...ys) + 64,
    };
    const pairs = new Map();
    for (const e of graph.edges) {
      if (!pos.has(e.from) || !pos.has(e.to)) continue;
      const key = JSON.stringify([e.from, e.to].sort());
      if (!pairs.has(key)) pairs.set(key, []);
      pairs.get(key).push(e);
    }
    const captions = [];
    const boxes = [...pos.values()].map((p) => ({ ...p, w: 144, h: 56 }));
    const available = (p, w) =>
      boxes.every(
        (b) =>
          Math.abs(p.x - b.x) > (w + b.w) / 2 + 3 ||
          Math.abs(p.y - b.y) > (26 + b.h) / 2 + 3,
      );
    for (const group of pairs.values())
      group.forEach((e, i) => {
        const a = pos.get(e.from),
          b = pos.get(e.to),
          len = Math.hypot(a.x - b.x, a.y - b.y);
        const dx = (b.x - a.x) / (len || 1),
          dy = (b.y - a.y) / (len || 1);
        const offset =
          (i - (group.length - 1) / 2) * 88 * (e.from < e.to ? 1 : -1);
        const cx = (a.x + b.x) / 2 - dy * offset,
          cy = (a.y + b.y) / 2 + dx * offset;
        const end = (p, x, y) => {
          const t = Math.max(Math.abs(x) / 72, Math.abs(y) / 28, 0.01);
          return [p.x + x / t, p.y + y / t].join(" ");
        };
        const d = len
          ? `M${end(a, cx - a.x, cy - a.y)} Q${cx} ${cy} ${end(b, cx - b.x, cy - b.y)}`
          : `M${a.x - 26} ${a.y - 28} c -80 ${-90 - 50 * i} 132 ${-90 - 50 * i} 52 0`;
        if (!len) bounds.minY = Math.min(bounds.minY, a.y - 125 - i * 45);
        const typed = e.type === "relationship" || e.type === "semantic";
        const path = svg("path", {
          d,
          fill: "none",
          stroke: typed ? "#558b9a" : "#9cb3cb",
          "stroke-width": typed ? 2.3 : 1.6,
          "stroke-dasharray": typed ? "none" : "6 4",
          "marker-end": typed ? "url(#arrow)" : "none",
        });
        g.append(path);
        if (typed) {
          const txt = fitLabel(edgeText(e)),
            w = Math.max(58, Math.min(168, txt.length * 14 + 22));
          const point = [0.5, 0.33, 0.67, 0.22, 0.78, 0.42, 0.58, 0.12, 0.88]
            .map((t) => path.getPointAtLength(path.getTotalLength() * t))
            .find((p) => available(p, w));
          if (!point) {
            path.append(svg("title", {}, txt));
            return;
          }
          boxes.push({ x: point.x, y: point.y, w, h: 26 });
          const caption = svg("g", {
            transform: `translate(${point.x} ${point.y})`,
          });
          caption.append(
            svg("rect", {
              x: -w / 2,
              y: -13,
              width: w,
              height: 26,
              rx: 12,
              fill: "#fff",
              stroke: "#c2dcd9",
            }),
            svg(
              "text",
              {
                y: 5,
                "text-anchor": "middle",
                fill: "#16675f",
                "font-size": 14,
              },
              txt.length > 10 ? txt.slice(0, 9) + "…" : txt,
            ),
          );
          if (e.relationship)
            interactive(caption, {
              type: "relationship",
              data: e.relationship,
              name: e.relationship.label,
            });
          captions.push(caption);
        }
      });
    g.append(...captions);
    for (const n of nodes) {
      const { x, y } = pos.get(n.id),
        color = colors[n.type];
      const el = svg("g", { transform: `translate(${x} ${y})` });
      const title = fitLabel(n.name, n.type);
      el.append(
        svg("title", {}, n.name),
        svg("rect", {
          x: -72,
          y: -28,
          width: 144,
          height: 56,
          rx: 10,
          stroke: color,
          fill: n.type === "class" ? color : "#fff",
          "stroke-width": 1.7,
        }),
        svg(
          "text",
          {
            y: -3,
            "text-anchor": "middle",
            fill: n.type === "class" ? "white" : color,
            "font-weight": 650,
            "font-size": 16,
          },
          title.length > 12 ? title.slice(0, 11) + "…" : title,
        ),
        svg(
          "text",
          {
            y: 16,
            "text-anchor": "middle",
            fill: n.type === "class" ? "#cbf4ec" : "#657c91",
            "font-size": 12,
          },
          (n.type === "class" ? n.ref : labels[n.type]).slice(0, 19),
        ),
      );
      interactive(el, n);
      g.append(el);
    }
    const legend = find(".mapLegend");
    legend.replaceChildren();
    for (const type of new Set(nodes.map((n) => n.type))) {
      const tag = document.createElement("span");
      tag.style.color = colors[type];
      tag.textContent = "● " + labels[type];
      legend.append(tag);
    }
    fit();
    details(nodes.find((n) => n.type === "class") || nodes[0]);
  }
  host.querySelectorAll("input").forEach((i) => (i.onchange = draw));
  draw();
}
