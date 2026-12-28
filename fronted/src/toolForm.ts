import type { Schema } from "./governance.ts";
export function example(key: string, field: Schema, domain: string) {
  const defaults: Record<string, unknown> = {
    domain,
    search_query: "在岗人员",
    object_type: "Person",
    object_id: "P1",
    relationship: "projects",
    asset_type: "table",
    asset_id: "hr.people",
    title: "在岗统计说明",
    content: "请审核在岗人员统计范围。",
    outcome: "ANSWERED",
    user_question: "在岗人数如何统计？",
  };
  return defaults[key] ?? field.default ?? (field.type === "array" ? "[]" : "");
}
export function argumentsOf(schema: Schema, data: Record<string, unknown>) {
  const args: Record<string, unknown> = {};
  for (const [key, field] of Object.entries(schema.properties)) {
    const v = data[key];
    if (v === "" || v == null) {
      if (schema.required?.includes(key)) throw Error("请填写 " + key);
      continue;
    }
    args[key] =
      field.type === "array"
        ? JSON.parse(String(v))
        : field.type === "integer"
          ? Number(v)
          : v;
  }
  return args;
}
