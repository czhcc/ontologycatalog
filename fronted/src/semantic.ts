import type { Plan, Table } from "./generation.ts";
export interface Summary {
  id: string;
  started: number;
  status: string;
}
export interface Job {
  id: string;
  status: string;
  state: {
    revision: number;
    stage: string;
    calls: number;
    tokens: number;
    elapsedMs: number;
    chatName: string;
    embeddingName?: string;
    schema: Table[];
    plans: Plan[];
    warnings: string[];
    failures: Record<string, string>;
    terms: Record<string, { label: string }>;
    stats: Record<
      string,
      Record<
        string,
        { rows: number; nonNull: number; distinct: number; candidate: boolean }
      >
    >;
    matches: Record<string, { name: string; score: number }[]>;
  };
}
export const statusLabel: Record<string, string> = {
  RUNNING: "编译中",
  DONE: "已完成",
  FAILED: "失败",
  INTERRUPTED: "已中断",
  PARTIAL: "部分完成",
  CANCELLED: "已取消",
};
export function progress(job: Job) {
  const s = job.state;
  return job.status === "DONE"
    ? 100
    : Math.min(
        98,
        Math.round(
          (100 *
            (Object.keys(s.terms).length + Object.keys(s.failures).length)) /
            Math.max(1, s.schema.length),
        ),
      );
}
export function compatibleSchema(current: Table[], snapshot: Table[]) {
  return snapshot.every((old) => {
    const table = current.find((t) => t.table === old.table);
    return table && JSON.stringify(table) === JSON.stringify(old);
  });
}
