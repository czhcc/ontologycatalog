import { request } from "./api";
export const root = "/api/governance";
export const roles: Record<string, string> = {
  ADMIN: "系统管理员",
  DOMAIN_MANAGER: "领域管理员",
  CURATOR: "知识审核员",
  EDITOR: "知识编辑员",
  VIEWER: "普通用户",
  AGENT: "智能体账号",
};
export interface User {
  username: string;
  display_name: string;
  role: string;
  enabled: boolean;
  last_login?: string;
}
export const users = () => request<User[]>(root + "/users");
export const labels: Record<string, string> = {
  ontology_list_domains: "列出可见领域",
  ontology_search: "检索本体与知识",
  ontology_get_asset_info: "读取资产详情",
  ontology_create_page: "创建知识草稿",
  ontology_submit_feedback: "提交检索反馈",
  ontology_get_object_type: "读取对象类型",
  ontology_query_objects: "按条件查询对象",
  ontology_get_object: "读取单个对象",
  ontology_get_related_objects: "查询关联对象",
};
export type Schema = {
  type: string;
  description?: string;
  default?: string | number;
  enum?: string[];
  properties: Record<string, Schema>;
  required?: string[];
};
export interface Tool {
  name: string;
  description: string;
  inputSchema: Schema;
}
export const endpoint = "/api/mcp/ontology";
export async function rpc(method: string, params: object = {}, identity = "") {
  const res = await fetch(endpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-OC-Request": "1",
      ...(identity ? { "X-OC-As": identity } : {}),
    },
    body: JSON.stringify({ jsonrpc: "2.0", id: 1, method, params }),
  });
  const data = await res.json();
  if (!res.ok || data.error)
    throw Error(data.error?.message || data.message || "无法调用工具");
  return data.result;
}
export { argumentsOf, example } from "./toolForm.ts";
