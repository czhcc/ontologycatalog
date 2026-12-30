// Adapted from agent-graph's model profile API. Credentials only exist on the write path.
import { request } from "./api.ts";
export const modelTypes = { CHAT: "对话模型", EMBEDDING: "向量模型" } as const;
export type ModelType = keyof typeof modelTypes;
export interface ModelProfile {
  modelType: ModelType;
  dimensions?: number | null;
  id: string;
  name: string;
  modelName: string;
  baseUrl: string;
  enabled: boolean;
  preferred: boolean;
  version: number;
}
export function chatModels(items: ModelProfile[]) {
  return items.filter((m) => m.enabled && m.modelType === "CHAT");
}
export function draft(item?: ModelProfile, type: ModelType = "CHAT") {
  return {
    modelType: item?.modelType ?? type,
    dimensions: item?.dimensions ?? undefined,
    name: item?.name ?? "",
    modelName: item?.modelName ?? "",
    baseUrl: item?.baseUrl ?? "",
    apiKey: "",
    enabled: item?.enabled ?? true,
    preferred: item?.preferred ?? false,
    expectedVersion: item?.version,
  };
}
const path = "/api/models";
export const listModels = () => request<ModelProfile[]>(path);
export const saveModel = (data: ReturnType<typeof draft>, id?: string) =>
  request<ModelProfile>(path + (id ? "/" + id : ""), "POST", data);
export const testModel = (id: string) =>
  request<{ elapsedMs: number; dimensions?: number }>(
    path + "/" + id + "/test",
    "POST",
  );
export const deleteModel = (item: ModelProfile) =>
  request(path + "/" + item.id + "/delete", "POST", {
    expectedVersion: item.version,
  });
