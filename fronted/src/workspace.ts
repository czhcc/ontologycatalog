import { ref, computed } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { request } from "./api";
import { normalize } from "./model";
import type { Domain, Field, Target, Model, Snapshot } from "./model";
export interface Profile {
  username: string;
  admin: boolean;
  role: string;
  domains: Record<string, number>;
}
export const currentUser = ref<Profile>({
  username: "",
  admin: false,
  role: "",
  domains: {},
});
export const isAdmin = computed(() => currentUser.value.admin);
export const domains = ref<Domain[]>([]),
  fields = ref<Field[]>([]),
  targets = ref<Target[]>([]);
export const tables = computed(() =>
  Array.from(new Set(fields.value.map((f) => f.table))),
);
export const model = ref<Model>({ domain: "", objects: [], links: [] });
export const tab = ref(0),
  selection = ref(""),
  revision = ref(0),
  busy = ref(false);
const baseline = ref(JSON.stringify(model.value));
export const dirty = computed(
  () => JSON.stringify(model.value) !== baseline.value,
);
export const live = computed(
  () => domains.value.find((d) => d.domain === model.value.domain)?.live,
);
export const base = computed(
  () => "/api/domains/" + encodeURIComponent(model.value.domain),
);
export function navigate(index: number, id = "") {
  tab.value = index;
  selection.value = id;
}
export async function confirmAction(message: string, action = "确认删除") {
  try {
    await ElMessageBox.confirm(message, "请确认", {
      confirmButtonText: action,
      cancelButtonText: "取消",
      type: "warning",
    });
    return true;
  } catch {
    return false;
  }
}
export async function discard() {
  return (
    !dirty.value ||
    (await confirmAction("放弃编辑区尚未保存的更改？", "放弃更改"))
  );
}
export async function refresh() {
  const [d, t] = await Promise.all([
    request<Domain[]>("/api/domains"),
    request<Target[]>("/api/targets"),
  ]);
  domains.value = d;
  targets.value = t;
}
export async function discover() {
  try {
    fields.value = await request<Field[]>("/api/tables");
  } catch {
    fields.value = [];
    ElMessage.warning("暂时无法读取业务表，仍可使用逻辑建模");
  }
}
export function replace(m: Model, rev?: number) {
  model.value = normalize(
    m,
    false,
    rev === undefined ? model.value : undefined,
  );
  if (rev !== undefined) {
    revision.value = rev;
    baseline.value = rev || !m.domain ? JSON.stringify(model.value) : "";
  }
  navigate(isAdmin.value || currentUser.value.domains[m.domain] === 4 ? 0 : 4);
}
export async function load(domain: string) {
  if (!domain || busy.value || !(await discard())) return;
  busy.value = true;
  try {
    const s = await request<Snapshot>(
      "/api/domains/" + encodeURIComponent(domain),
    );
    replace(s.model, s.revision);
  } finally {
    busy.value = false;
  }
}
export async function validate(m: Model) {
  await request("/api/validate", "POST", m);
}
export async function save(publish: boolean) {
  if (busy.value) return;
  busy.value = true;
  try {
    const s = await request<Snapshot>(
      base.value + "?expected=" + revision.value + "&publish=" + publish,
      "PUT",
      model.value,
    );
    model.value = normalize(s.model);
    revision.value = s.revision;
    baseline.value = JSON.stringify(model.value);
    await refresh();
    ElMessage.success(
      publish ? "已发布版本 " + revision.value : "草稿已保存，线上版本保持不变",
    );
  } finally {
    busy.value = false;
  }
}
