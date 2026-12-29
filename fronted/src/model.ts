export type Kind = "CLASS" | "PROPERTY" | "RELATIONSHIP" | "DEFAULT";
export interface Reference {
  category: string;
  target?: string;
  url?: string;
  table?: string;
}
export interface Notes {
  description?: string;
  body?: string;
  owner?: string;
  synonyms?: string[];
  refs?: Reference[];
  axioms?: string;
}
export interface Entry {
  id?: string;
  name: string;
  label: string;
  notes?: Notes;
}
export interface Source {
  table: string;
  column: string;
}
export interface Property extends Entry, Partial<Source> {
  type: string;
}
export interface ObjectType extends Entry {
  key: string;
  title: string;
  sources: Source[];
  properties: Property[];
}
export const methods = {
  LOGICAL: "逻辑关系",
  FOREIGN_KEY: "对象外键",
  JOIN_TABLE: "中间表",
  OBJECT_BACKED: "关系对象",
};
export type Method = keyof typeof methods;
export interface Link extends Entry {
  inverse: string;
  from: string;
  to: string;
  method: Method;
  cardinality: string;
  foreignProperty?: string;
  table?: string;
  sourceColumn?: string;
  targetColumn?: string;
  backing?: string;
  sourceLink?: string;
  targetLink?: string;
}
export interface Model {
  domain: string;
  subtitle?: string;
  tagKey?: string;
  description?: string;
  iconName?: string;
  iconColor?: string;
  objects: ObjectType[];
  links: Link[];
}
export interface Domain {
  domain: string;
  subtitle?: string;
  tag_key: string;
  revision: number;
  live?: number;
}
export interface Snapshot {
  model: Model;
  revision: number;
}
export interface Version {
  revision: number;
  published: boolean;
  created_at: string;
}
export interface Field extends Source {
  key: boolean;
  type: string;
  comment?: string;
}
// Keep wire keys stable. Only captions and selector labels use these helpers.
export function displayDomain(d: Pick<Model, "domain" | "subtitle">) {
  return d.subtitle?.trim() || d.domain;
}
export function caption(label: string | undefined, code: string) {
  const name = label?.trim();
  return name && name !== code ? name + " · " + code : code;
}
export function entryOption(item: Pick<Entry, "name" | "label">) {
  return { value: item.name, label: caption(item.label, item.name) };
}
export function directionName(link: Link, reverse = false) {
  return reverse ? link.label + "（反向）" : link.label;
}
export function domainError(name: string, code: string, existing: Domain[]) {
  if (!name.trim()) return "请填写领域名称";
  if (name.trim().length > 280) return "领域名称不能超过 280 个字符";
  if (!/^[a-z][a-z0-9_-]{0,62}$/.test(code))
    return "领域编码须以小写英文字母开头，只能包含小写字母、数字、短横线和下划线，最长 63 位";
  if (existing.some((d) => d.domain === code)) return "领域编码已存在";
  return "";
}
export interface Target {
  domainName?: string;
  id: string;
  domain: string;
  name: string;
  type: Kind;
  parent?: string;
}
export interface Article {
  id: string;
  title: string;
  notes: Notes;
}
export interface Edition {
  revision: number;
  published: boolean;
  page: Article;
}
export interface Tag {
  asset: string;
  key: string;
  value: string;
}
export interface Asset {
  table: string;
  fields: Field[];
  domains: string[];
  tags: Tag[];
}
export const kinds = {
  CLASS: "对象",
  PROPERTY: "属性",
  RELATIONSHIP: "关系",
  DEFAULT: "知识页",
};
export const categories: Record<string, string> = {
  SOURCE: "来源",
  RELATED_ASSETS: "相关资产",
  CHILD_OF: "继承自",
  EQUIVALENT_TO: "等价类",
  REPLACES: "替代",
  CHILD_RELATIONSHIP_OF: "子关系",
  EQUIVALENT_RELATIONSHIP: "等价关系",
};
export function targetLabel(t: Target, list: Target[]) {
  const parent = list.find((p) => p.id === t.parent);
  return [
    t.domainName || t.domain,
    kinds[t.type],
    (parent ? parent.name + " · " : "") + t.name,
  ].join(" / ");
}
export function referenceLabel(r: Reference, list: Target[]) {
  const t = list.find((t) => t.id === r.target);
  return r.url || r.table || (t ? targetLabel(t, list) : r.target);
}
export function normalize(m: Model, logical = false, previous?: Model) {
  for (const o of m.objects) {
    o.key ??= "id";
    o.title ??= o.key;
    o.sources = logical ? [] : (o.sources ?? []);
    o.properties ??= [];
    if (logical)
      for (const p of o.properties) {
        delete p.table;
        delete p.column;
      }
    const existing = previous?.objects.find((old) => old.name === o.name);
    o.id ??= existing?.id ?? crypto.randomUUID();
    for (const p of o.properties)
      p.id ??=
        existing?.properties.find((old) => old.name === p.name)?.id ??
        crypto.randomUUID();
  }
  for (const l of m.links) {
    l.id ??=
      previous?.links.find((old) => old.name === l.name)?.id ??
      crypto.randomUUID();
    if (logical) setMethod(l, "LOGICAL", l.cardinality);
    l.method ??= "LOGICAL";
  }
  return m;
}
export function setMethod(l: Link, method: Method, cardinality?: string) {
  for (const k of [
    "foreignProperty",
    "table",
    "sourceColumn",
    "targetColumn",
    "backing",
    "sourceLink",
    "targetLink",
  ] as const)
    delete l[k];
  l.method = method;
  l.cardinality =
    cardinality ??
    (method === "FOREIGN_KEY" || method === "LOGICAL"
      ? "MANY_TO_ONE"
      : "MANY_TO_MANY");
}
export function rename(m: Model, item: Entry, name: string) {
  const prev = item.name;
  if (prev) {
    const owner = m.objects.find((o) =>
      o.properties.includes(item as Property),
    );
    if (owner?.title === prev) owner.title = name;
    for (const l of m.links) {
      if (m.objects.includes(item as ObjectType))
        for (const k of ["from", "to", "backing"] as const) {
          if (l[k] === prev) l[k] = name;
        }
      if (owner && l.from === owner.name && l.foreignProperty === prev)
        l.foreignProperty = name;
      if (m.links.includes(item as Link))
        for (const k of ["sourceLink", "targetLink"] as const) {
          if (l[k] === prev) l[k] = name;
        }
    }
  }
  item.name = name;
}
export function columnType(type?: string) {
  const types: Record<string, string> = {
    int2: "INT",
    int4: "INT",
    int8: "INT",
    numeric: "DECIMAL",
    bool: "BOOLEAN",
    date: "DATE",
    timestamp: "DATETIME",
    timestamptz: "DATETIME",
    float4: "FLOAT",
    float8: "FLOAT",
  };
  return types[type ?? ""] || "STRING";
}
