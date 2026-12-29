import { ref, computed } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { request } from "./api";
import { normalize, displayDomain } from "./model";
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
export const currentDomainName = computed(() => displayDomain(model.value));
const domainNames = computed(
  () => new Map(domains.value.map((d) => [d.domain, displayDomain(d)])),
);
export function domainName(code: string) {
  return domainNames.value.get(code) || code;
}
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
function domainPath(code: string) {
  return "/api/domains/" + encodeURIComponent(code);
}
export const base = computed(() => domainPath(model.value.domain));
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
export function withDomainNames(list: Target[]) {
  return list.map((target) => ({
    ...target,
    domainName: domainName(target.domain),
  }));
}
export async function refresh() {
  const [d, t] = await Promise.all([
    request<Domain[]>("/api/domains"),
    request<Target[]>("/api/targets"),
  ]);
  domains.value = d;
  targets.value = withDomainNames(t);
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
    const s = await request<Snapshot>(domainPath(domain));
    replace(s.model, s.revision);
  } finally {
    busy.value = false;
  }
}
function checkDomainName(m: Model) {
  // Pre-existing domains without a display name can still be edited.
  if (
    !m.subtitle?.trim() &&
    (!revision.value ||
      domains.value.some((d) => d.domain === m.domain && d.subtitle?.trim()))
  )
    throw Error("请在领域设置中填写领域名称");
}
export async function validate(m: Model) {
  checkDomainName(m);
  await request("/api/validate", "POST", m);
}
function writeModel(m: Model, expected: number, publish: boolean) {
  return request<Snapshot>(
    domainPath(m.domain) + "?expected=" + expected + "&publish=" + publish,
    "PUT",
    m,
  );
}
export async function createDraft(m: Model) {
  // Keep the current editor intact until the server confirms a new revision.
  const saved = await writeModel(m, 0, false);
  const { domain, subtitle, tagKey } = saved.model;
  domains.value.push({
    domain,
    subtitle,
    tag_key: tagKey ?? domain,
    revision: saved.revision,
  });
  replace(saved.model, saved.revision);
}
export async function save(publish: boolean) {
  if (busy.value) return;
  checkDomainName(model.value);
  busy.value = true;
  try {
    const s = await writeModel(model.value, revision.value, publish);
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
