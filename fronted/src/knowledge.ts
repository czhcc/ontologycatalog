import { request } from "./api.ts";
export const api = "/api/knowledge";
export const kinds = {
  MARKDOWN: "Markdown 文档",
  CSV_GLOSSARY: "CSV 术语表",
  POSTGRES_METADATA: "PostgreSQL 注释",
  API: "外部 API",
};
export const types = {
  DEFAULT: "知识页面",
  CLASS: "对象类型",
  PROPERTY: "属性",
  RELATIONSHIP: "关系类型",
  SNIPPET: "知识片段",
  TABLE: "数据表",
  COLUMN: "字段",
};
export interface Source {
  dataSource?: string;
  id: string;
  name: string;
  description: string;
  kind: keyof typeof kinds;
  domain: string;
  baseUrl: string;
  enabled: boolean;
  revision: number;
  count: number;
}
export interface Item {
  externalId: string;
  title: string;
  body: string;
  synonyms: string[];
  tables: string[];
  url?: string;
  updated?: string;
  column?: string;
}
export interface Hit extends Item {
  id: string;
  type: keyof typeof types;
  description?: string;
  source?: string;
  sourceId?: string;
  domains: string[];
  parent?: string;
}
export interface Results {
  partial?: boolean;
  items: Hit[];
  total: number;
}
export interface Origin {
  created: string;
  revision: number;
  snapshot: Hit;
}
export interface Run {
  id: string;
  sourceId: string;
  source: string;
  runId: number;
  state: string;
  started: string;
  finished?: string;
  created: number;
  replaced: number;
  unchanged: number;
  stale: number;
  failed: number;
  dropped: number;
  pendingDrop: number;
  message?: string;
}
export interface Outcome {
  externalId: string;
  outcome: string;
  message: string;
}
export const states: Record<string, string> = {
  RUNNING: "同步中",
  FINISHED: "已完成",
  FAILED: "有错误",
  FAILED_SAFE: "删除保护",
  EXPIRED: "已过期",
  SUPERSEDED: "已被替代",
  CANCELLED: "已停止",
};
export const stamp = (s?: string) =>
  s ? new Date(s).toLocaleString("zh-CN", { hour12: false }) : "—";
export const sources = api + "/sources";
export function filters(obj: Record<string, string | undefined>) {
  const p = new URLSearchParams();
  for (const [k, v] of Object.entries(obj)) if (v) p.set(k, v);
  return p.toString();
}
export function paths(s: Source) {
  return sources + "/" + s.id;
}
export async function sync(
  s: Source,
  items: Item[],
  force: boolean,
  progress: (done: number) => void,
) {
  const path = paths(s) + "/runs";
  const run = await request<Run>(path + "?expected=" + s.revision, "POST", {});
  const current = path + "/" + run.runId;
  try {
    let done = 0;
    for (let i = 0; i < items.length; i += 100) {
      let batch = items.slice(i, i + 100);
      while (batch.length) {
        const results = await request<Outcome[]>(
          current + "/merge",
          "POST",
          batch,
        );
        const retry = batch.filter(
          (_, j) => results[j].outcome === "NOT_ATTEMPTED",
        );
        if (retry.length === batch.length)
          throw Error("本批未取得进展，请重新同步");
        done += batch.length - retry.length;
        progress(done);
        batch = retry;
      }
    }
  } catch (e) {
    await request(current + "/finish?abort=true", "POST", {}).catch(() => {});
    throw e;
  }
  return request<Run>(current + "/finish?force=" + force, "POST", {});
}
