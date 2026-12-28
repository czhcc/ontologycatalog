// Adapted from Unity Catalog ui-new domainGraph.ts and typedPages.ts
// (Apache-2.0). Port the deterministic ring seed and viewport math to the DOM.
export const PROPERTY_DATATYPES = [
  "STRING",
  "INT",
  "DECIMAL",
  "FLOAT",
  "BOOLEAN",
  "DATE",
  "DATETIME",
  "URI",
];

export const RELATIONSHIP_CARDINALITIES = [
  "MANY_TO_ONE",
  "ONE_TO_ONE",
  "ONE_TO_MANY",
  "MANY_TO_MANY",
];

// The asset-link categories between CLASS pages, and between RELATIONSHIP
// pages. Each targets ASSET_TYPE_ACCOUNT_PAGE.
export const CLASS_RELATION_CATEGORIES = [
  "CHILD_OF",
  "EQUIVALENT_TO",
  "REPLACES",
];
export const RELATIONSHIP_RELATION_CATEGORIES = [
  "CHILD_RELATIONSHIP_OF",
  "EQUIVALENT_RELATIONSHIP",
];
// A CLASS page's grounding to a table.

export function fitView(
  bounds: { minX: number; minY: number; maxX: number; maxY: number },
  viewport: { width: number; height: number },
  leftReserved: { width: number },
  rightReserved = { width: 0 },
) {
  const pad = 12;
  const left = leftReserved.width + pad;
  const right = rightReserved.width + pad;
  const availW = Math.max(1, viewport.width - left - right);
  const availH = Math.max(1, viewport.height - 2 * pad);
  const w = Math.max(1, bounds.maxX - bounds.minX);
  const h = Math.max(1, bounds.maxY - bounds.minY);
  const scale = Math.min(availW / w, availH / h, 1.6);
  return {
    scale,
    x: left + (availW - w * scale) / 2 - bounds.minX * scale,
    y: pad + (availH - h * scale) / 2 - bounds.minY * scale,
  };
}

const MAX_RADIUS = 28;
// Clearance between neighbouring circles and between the rings.
const GAP = 10;
// Canvas padding around everything that is drawn.
const MARGIN = 24;
// The full name stays in the title when the visible label is shortened.
export const LABEL_CHARS = 28;

// Nodes grow with their degree, capped so hubs stay drawable.
export function nodeRadius(degree: number) {
  return Math.min(10 + 4 * Math.sqrt(degree), MAX_RADIUS);
}

// fitLabel cuts a display name for the canvas: at most LABEL_CHARS characters
// with an ellipsis.
export function fitLabel(name: string, type = "page") {
  const limit = type === "table" ? 32 : LABEL_CHARS;
  return name.length > limit ? `${name.slice(0, limit - 1)}…` : name;
}

export function placeRing(ring: { r: number }[], innerClearance: number) {
  const n = ring.length;
  if (n === 0) return { radius: 0, angles: [] };
  const arcs = ring.map(({ r }) => 2 * r + GAP);
  const total = arcs.reduce((sum, arc) => sum + arc, 0);
  // (a) The chord between neighbours k,k+1 is
  // 2R sin(pi (a_k + a_{k+1}) / (2 total)) and must fit both circles; sizing
  // by the worst pair, not the average, keeps unequal neighbours apart.
  let radius = 0;
  for (let k = 0; k < n; k++) {
    const next = (k + 1) % n;
    const halfAngle = (Math.PI * (arcs[k] + arcs[next])) / (2 * total);
    radius = Math.max(
      radius,
      n > 1 ? (ring[k].r + ring[next].r + GAP) / (2 * Math.sin(halfAngle)) : 0,
    );
  }
  // (b) The arcs must fit the circumference, and the ring must clear what is
  // inside it by its largest radius plus the gap.
  radius = Math.max(
    radius,
    total / (2 * Math.PI),
    innerClearance + Math.max(...ring.map(({ r }) => r)) + GAP,
  );
  const angles = ring.map((_, k) => {
    const before = arcs.slice(0, k).reduce((sum, arc) => sum + arc, 0);
    return -Math.PI / 2 + (2 * Math.PI * (before + arcs[k] / 2)) / total;
  });
  return { radius, angles };
}

export function clientToView(
  m: DOMMatrixReadOnly | null,
  x: number,
  y: number,
) {
  if (!m) return { x: 0, y: 0 };
  const det = m.a * m.d - m.b * m.c;
  if (!det) return { x: 0, y: 0 };
  const ia = m.d / det;
  const ib = -m.b / det;
  const ic = -m.c / det;
  const id = m.a / det;
  const ie = (m.c * m.f - m.d * m.e) / det;
  const iff = (m.b * m.e - m.a * m.f) / det;
  return { x: ia * x + ic * y + ie, y: ib * x + id * y + iff };
}

// ctmScale is the viewBox-to-screen zoom factor of a screen CTM; a pan delta
// in screen pixels divides by it to move the right distance in viewBox units.
export function ctmScale(m: DOMMatrixReadOnly | null) {
  if (!m) return 1;
  const det = Math.abs(m.a * m.d - m.b * m.c);
  return det ? Math.sqrt(det) : 1;
}
