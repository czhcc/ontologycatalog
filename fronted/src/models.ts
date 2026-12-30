// Adapted from agent-graph's model profile API. Credentials only exist on the write path.
import { request } from "./api.ts";
export interface ModelProfile {
  id: string;
  name: string;
  modelName: string;
  baseUrl: string;
  enabled: boolean;
  preferred: boolean;
  version: number;
}
export function draft(item?: ModelProfile) {
  return {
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
  request<{ elapsedMs: number }>(path + "/" + id + "/test", "POST");
export const deleteModel = (item: ModelProfile) =>
  request(path + "/" + item.id + "/delete", "POST", {
    expectedVersion: item.version,
  });
