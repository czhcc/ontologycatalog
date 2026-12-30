import type { Model } from "./model";
export interface Column {
  column: string;
  key: boolean;
  type: string;
  logical: string | null;
  comment?: string;
}
export interface Table {
  table: string;
  comment?: string;
  columns: Column[];
  indexes: {
    name: string;
    primaryKey: boolean;
    uniqueKey: boolean;
    partial: boolean;
    columns: string[];
  }[];
  foreignKeys: {
    name: string;
    columns: string[];
    target: string;
    targetColumns: string[];
  }[];
}
export interface Names {
  name: string;
  inverse: string;
  label: string;
}
interface Suggestion {
  confidence: "HIGH" | "MEDIUM" | "LOW";
  reason: string;
  link: Names;
}
export interface FieldPlan extends Suggestion {
  column: string;
  name: string;
  label: string;
  include: boolean;
  target?: string;
  enabled: boolean;
}
export const roles = {
  OBJECT: "独立对象",
  LOGICAL: "仅逻辑对象",
  MERGE: "合并来源",
  JOIN: "中间表",
  EDGE: "关系对象",
  SKIP: "跳过",
  EXISTING: "沿用对象",
};
export interface Plan extends Suggestion {
  details?: {
    titleColumn: string;
    description: string;
    descriptions: Record<string, string>;
  };
  table: string;
  name: string;
  label: string;
  key: string;
  role: keyof typeof roles;
  mergeInto: string;
  left: string;
  right: string;
  connect: boolean;
  columns: FieldPlan[];
}
export interface Result {
  token: string;
  preview: {
    model: Model;
    changes: { kind: string; name: string; source: string }[];
    warnings: string[];
  };
}
export const confidence = { HIGH: "高", MEDIUM: "中", LOW: "低" };
export const roleOptions = Object.entries(roles)
  .filter(([k]) => k !== "EXISTING")
  .map(([value, label]) => ({ value, label }));
export function targetsFor(plans: Plan[], tables: Table[], base: Model) {
  const keys = new Map<string, string>();
  for (const o of base.objects)
    for (const s of o.sources) keys.set(s.table, s.column);
  for (const p of plans)
    if (["OBJECT", "EDGE", "EXISTING"].includes(p.role) && p.key)
      keys.set(p.table, p.key);
  const types = new Map<string, string>();
  for (const t of tables) {
    const k = keys.get(t.table);
    const c = t.columns.find((c) => c.key && c.column === k);
    if (c) types.set(t.table, c.type);
  }
  return types;
}
export function field(p: Plan, col: string) {
  return p.columns.find((f) => f.column === col);
}
export const isObject = (p: Plan) => p.role !== "SKIP" && p.role !== "JOIN";
export const associative = (p: Plan) =>
  p.role === "EDGE" ||
  p.role === "JOIN" ||
  (p.role === "EXISTING" && !!p.left && !!p.right);
export function acceptSuggestions(
  plans: Plan[],
  compatible: (p: Plan, f: FieldPlan) => string[],
) {
  for (const p of plans) {
    if (isObject(p) && p.role !== "LOGICAL")
      for (const f of p.columns)
        if (
          f.column !== p.key &&
          f.include &&
          f.target &&
          compatible(p, f).includes(f.target)
        )
          f.enabled = true;
    if (
      associative(p) &&
      [p.left, p.right].every((col) => {
        const f = field(p, col);
        return (
          f?.target &&
          compatible(p, f).includes(f.target) &&
          (p.role === "JOIN" || f.enabled)
        );
      })
    )
      p.connect = true;
  }
}
