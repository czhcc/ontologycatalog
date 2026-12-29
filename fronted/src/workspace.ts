import { ref, computed, watch, onUnmounted } from "vue";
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
export const manager = computed(
  () => isAdmin.value || currentUser.value.domains[model.value.domain] === 4,
);
const serialized = computed(() => JSON.stringify(model.value));
const baseline = ref(serialized.value);
const saving = ref(false);
export const draftError = ref("");
export const dirty = computed(
  () => saving.value || serialized.value !== baseline.value,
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
    draftError.value = "";
    revision.value = rev;
    baseline.value = rev || !m.domain ? JSON.stringify(model.value) : "";
  }
  navigate(manager.value ? 0 : 4);
}
export async function load(domain: string) {
  if (!domain || busy.value || !(await prepareLeave(true))) return;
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
// A draft PUT must not lock the editor or replace inputs typed during the request.
let pending: Promise<void> | undefined;
let timer: ReturnType<typeof setTimeout> | undefined;

async function writeDraft() {
  const sent = serialized.value;
  const snapshot: Model = JSON.parse(sent);
  saving.value = true;
  draftError.value = "";
  try {
    checkDomainName(snapshot);
    const saved = await writeModel(snapshot, revision.value, false);
    revision.value = saved.revision;
    baseline.value = sent;
    const row = domains.value.find((d) => d.domain === snapshot.domain);
    if (row) {
      row.revision = saved.revision;
      if (!row.live) {
        row.subtitle = saved.model.subtitle;
        row.tag_key = saved.model.tagKey ?? row.tag_key;
      }
    }
  } catch (error) {
    draftError.value = error instanceof Error ? error.message : "请检查连接";
    throw error;
  } finally {
    saving.value = false;
  }
}

function saveDraft() {
  if (!pending)
    pending = writeDraft().finally(() => {
      pending = undefined;
    });
  return pending;
}

function scheduleDraft() {
  clearTimeout(timer);
  if (!dirty.value) draftError.value = "";
  if (!manager.value || !revision.value || !dirty.value || busy.value) return;
  timer = setTimeout(() => {
    if (!busy.value && !pending && dirty.value)
      saveDraft().catch(() => ElMessage.error("草稿保存失败：" + draftError.value));
  }, 1000);
}

export function useDraftAutosave() {
  // Acknowledging an older snapshot may make a subsequent undo dirty again.
  watch([serialized, baseline], scheduleDraft);
  // Resume after a failed publication or another blocking workspace operation.
  watch(busy, (locked) => {
    if (!locked && dirty.value && !draftError.value) scheduleDraft();
  });
  onUnmounted(() => clearTimeout(timer));
  return computed(() => {
    if (!manager.value) return "";
    if (saving.value) return "正在保存";
    if (draftError.value) return "保存失败";
    if (dirty.value) return "等待保存";
    return revision.value === live.value ? "" : "草稿已保存";
  });
}

// Drain the current request first so the next PUT uses the acknowledged revision.
async function flushDraft() {
  clearTimeout(timer);
  if (pending) await pending;
  if (dirty.value) await saveDraft();
}

export async function prepareLeave(allowDiscard = false) {
  if (busy.value) return false;
  if (!dirty.value) return true;
  busy.value = true;
  try {
    await flushDraft();
    return true;
  } catch (error) {
    if (!allowDiscard) throw error;
    return await confirmAction(
      "草稿保存失败：" + draftError.value + "。放弃未保存的更改并继续？",
      "放弃更改",
    );
  } finally {
    busy.value = false;
  }
}

export async function save(publish: boolean) {
  if (busy.value) return;
  busy.value = true;
  try {
    if (!publish) {
      await flushDraft();
      ElMessage.success("草稿已保存，线上版本保持不变");
      return;
    }
    clearTimeout(timer);
    if (pending) await pending;
    checkDomainName(model.value);
    const s = await writeModel(model.value, revision.value, true);
    model.value = normalize(s.model);
    revision.value = s.revision;
    baseline.value = serialized.value;
    draftError.value = "";
    await refresh();
    ElMessage.success("已发布版本 " + revision.value);
  } finally {
    busy.value = false;
  }
}
