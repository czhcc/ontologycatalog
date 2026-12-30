<script setup lang="ts">
import { ref, computed, onMounted, watch } from "vue";
import {
  ElTag,
  ElButton,
  ElInput,
  ElCheckbox,
  ElSelect,
  ElOption,
  ElDialog,
  ElMessage,
  ElEmpty,
  ElAlert,
  ElIcon,
} from "element-plus";
import {
  Search,
  Refresh,
  ArrowLeft,
  ArrowRight,
  Check,
  MagicStick,
} from "@element-plus/icons-vue";
import {
  base,
  dirty,
  model,
  revision,
  refresh,
  replace,
  confirmAction,
  navigate,
  save,
  busy,
} from "./workspace";
import type { Snapshot } from "./model";
import { request } from "./api";
import {
  roles,
  roleOptions,
  confidence,
  field,
  targetsFor,
  isObject,
  associative,
  acceptSuggestions,
  type Table,
  type Plan,
  type Result,
  type FieldPlan,
} from "./generation";
import { caption } from "./model";
import Picker from "./Picker.vue";
import SemanticPanel from "./SemanticPanel.vue";
import GenerationPreview from "./GenerationPreview.vue";
const steps = ["选择数据表", "确认对象", "属性映射", "关系映射", "预览与保存"];
const step = ref(0),
  filter = ref(""),
  schemas = ref<string[]>([]),
  selected = ref<string[]>([]);
const tables = ref<Table[]>([]),
  inspect = ref<Table>(),
  plans = ref<Plan[]>([]),
  result = ref<Result>();
const focus = ref(""),
  error = ref(""),
  extra = ref<string[]>([]),
  loading = ref(false);
const blocked = computed(
  () =>
    dirty.value &&
    (!!revision.value ||
      !!model.value.objects.length ||
      !!model.value.links.length ||
      !!model.value.iconName ||
      !!model.value.tagKey ||
      !!model.value.iconColor),
);
import { sourceOptions, sourceOf } from "./sources";
const code = ref("");
const options = computed(() => sourceOptions(tables.value.map((t) => t.table)));
const scoped = computed(() =>
  tables.value.filter((t) => !code.value || sourceOf(t.table) === code.value),
);
const schema = (t: Table) => t.table.split(".")[0];
const schemaNames = computed(() => [...new Set(scoped.value.map(schema))]);
const visible = computed(() =>
  scoped.value.filter(
    (t) =>
      (!schemas.value.length || schemas.value.includes(schema(t))) &&
      t.table.toLowerCase().includes(filter.value.toLowerCase()),
  ),
);
const chosenCount = computed(
  () => visible.value.filter((t) => selected.value.includes(t.table)).length,
);
function checkAll(on: boolean) {
  const values = new Set(selected.value);
  for (const t of visible.value)
    if (on) values.add(t.table);
    else values.delete(t.table);
  selected.value = [...values];
}
function metadata(path: string) {
  return tables.value.find((t) => t.table === path)!;
}
function column(p: Plan, f: string) {
  return metadata(p.table).columns.find((c) => c.column === f)!;
}
function keys(t: Table) {
  return t.columns.filter((c) => c.key).map((c) => c.column);
}
const targetKeys = computed(() =>
  targetsFor(plans.value, tables.value, model.value),
);
function compatible(p: Plan, f: FieldPlan) {
  const type = column(p, f.column).type;
  return [...targetKeys.value]
    .filter(([, v]) => v === type)
    .map(([path]) => path);
}
function mergeOptions(p: Plan) {
  const key = field(p, p.key);
  return key ? compatible(p, key).filter((path) => path !== p.table) : [];
}
const objects = computed(() => plans.value.filter(isObject));
const current = computed(
  () => objects.value.find((p) => p.table === focus.value) || objects.value[0],
);
const associations = computed(() => plans.value.filter(associative));
function bound(p: Plan, f: FieldPlan) {
  return model.value.objects.some((o) =>
    o.properties.some((a) => a.table === p.table && a.column === f.column),
  );
}

function columns(p: Plan) {
  return p.columns.filter(
    (c) => c.column !== p.key && c.include && column(p, c.column).logical,
  );
}
const id = (p: Plan, f: FieldPlan) => JSON.stringify([p.table, f.column]);
const allFields = computed(() =>
  objects.value
    .filter((p) => p.role !== "LOGICAL")
    .flatMap((p) => columns(p).map((f) => ({ p, f }))),
);
const candidates = computed(() =>
  allFields.value.filter(
    ({ p, f }) => f.reason || f.target || extra.value.includes(id(p, f)),
  ),
);
const manualOptions = computed(() =>
  allFields.value
    .filter(
      ({ p, f }) => !f.reason && !f.target && !extra.value.includes(id(p, f)),
    )
    .map(({ p, f }) => ({ label: p.table + "." + f.column, value: id(p, f) })),
);
function adopt() {
  acceptSuggestions(plans.value, compatible);
}
function assign(p: Plan, c: string, target: string) {
  const f = field(p, c);
  if (f) {
    f.target = target;
    f.enabled = !!target;
  }
}
const semanticJob = ref<string>();
function loadSemantic(items: Plan[], jobId: string) {
  semanticJob.value = jobId;
  plans.value = items;
  selected.value = items.map((p) => p.table);
  result.value = undefined;
  extra.value = [];
  focus.value = "";
  error.value = "";
  step.value = 1;
}
function changeRole(p: Plan) {
  if (p.role === "LOGICAL") {
    p.key = "";
    p.connect = false;
    for (const f of p.columns) f.enabled = false;
  }

  if (p.role === "MERGE" && !mergeOptions(p).includes(p.mergeInto))
    p.mergeInto = "";
  if (p.role === "JOIN" || p.role === "EDGE") {
    const cols = p.columns.filter(
      (f) => p.role === "JOIN" || f.column !== p.key,
    );
    if (!p.left) p.left = cols[0]?.column || "";
    if (!p.right) p.right = cols[1]?.column || "";
  }
}
async function working(action: () => Promise<void>) {
  if (loading.value) return;
  loading.value = true;
  error.value = "";
  try {
    await action();
  } catch (e) {
    error.value = e instanceof Error ? e.message : String(e);
  } finally {
    loading.value = false;
  }
}
function fetchTables() {
  return working(async () => {
    tables.value = await request<Table[]>("/api/generation/tables");
    selected.value = selected.value.filter((p) =>
      tables.value.some((t) => t.table === p),
    );
    plans.value = [];
    semanticJob.value = undefined;
  });
}
const path = (operation: string) =>
  base.value + "/generation/" + operation + "?expected=" + revision.value;
async function advance() {
  if (step.value === 0) {
    if (!selected.value.length) throw Error("请至少选择一张表");
    const same =
      !plans.value.some((p) => p.details) &&
      plans.value.length &&
      plans.value.length === selected.value.length &&
      plans.value.every((p) => selected.value.includes(p.table));
    if (!same) {
      if (
        plans.value.length &&
        !(await confirmAction(
          "选表已变化，将重新分析并重置候选配置。",
          "重新分析",
        ))
      )
        return;
      const analyzed = await request<Plan[]>(
        path("analyze"),
        "POST",
        selected.value,
      );
      if (
        analyzed.some((p) =>
          p.columns.some(
            (f) =>
              !metadata(p.table).columns.some((c) => c.column === f.column),
          ),
        )
      )
        throw Error("表结构已变更，请刷新后重新选择");
      plans.value = analyzed;
      semanticJob.value = undefined;
      extra.value = [];
      focus.value = "";
    }
  }
  if (step.value === 1) {
    for (const p of plans.value) {
      if (
        isObject(p) &&
        p.role !== "LOGICAL" &&
        !keys(metadata(p.table)).includes(p.key)
      )
        throw Error(p.table + " 缺少可用键，请选择键、改为中间表或跳过");
      if (p.role === "MERGE" && !mergeOptions(p).includes(p.mergeInto))
        throw Error("请为 " + p.table + " 选择相同键类型的合并目标");
    }
  }
  if (step.value === 3) {
    if (!revision.value && !model.value.subtitle?.trim())
      throw Error("请在领域设置中填写领域名称");
    result.value = await request<Result>(
      path("preview"),
      "POST",
      generationInput(),
    );
  }
  step.value++;
}
// A new domain has no saved base from which the server can read its name.
function generationInput() {
  const { subtitle, description } = model.value;
  return {
    plans: plans.value,
    semanticJob: semanticJob.value,
    ...(revision.value ? {} : { subtitle, description }),
  };
}
async function submit() {
  if (!result.value || !result.value.preview.changes.length) return;
  busy.value = true;
  try {
    const snapshot = await request<Snapshot>(path("draft"), "POST", {
      ...generationInput(),
      token: result.value.token,
    });
    replace(snapshot.model, snapshot.revision);
    await refresh();
    ElMessage.success(
      "生成草稿 v" + snapshot.revision + " 已保存，请核对后发布",
    );
  } finally {
    busy.value = false;
  }
}
watch(step, () => window.scrollTo({ top: 0 }));
onMounted(fetchTables);
</script>
<template>
  <div class="generator stack">
    <Teleport defer to="#tools"
      ><ElTag type="info">基线 v{{ revision }}</ElTag
      ><small>仅生成草稿，发布后生效</small></Teleport
    >
    <ElAlert
      v-if="error"
      type="error"
      :closable="false"
      :title="error"
      show-icon
    />
    <article v-if="blocked">
      <h2>编辑区有未保存的内容</h2>
      <p>请先保存当前修改，再基于最新版本生成增量草稿。</p>
      <ElButton type="primary" @click="save(false)">保存当前草稿</ElButton>
    </article>
    <article v-else-if="!tables.length">
      <ElEmpty
        :description="
          loading
            ? '正在读取元数据…'
            : '没有可读的 JDBC 业务表，请检查数据源与 Schema。'
        "
        ><ElButton @click="navigate(23)">配置数据源</ElButton
        ><ElButton @click="fetchTables">重新读取</ElButton></ElEmpty
      >
    </article>
    <template v-else>
      <div class="flow">
        <div
          v-for="(name, i) in steps"
          :key="name"
          :class="{ current: i === step, done: i < step }"
        >
          <b
            ><ElIcon v-if="i < step"><Check /></ElIcon
            ><template v-else>{{ i + 1 }}</template></b
          >{{ name }}
        </div>
      </div>
      <article :inert="loading">
        <template v-if="step === 0">
          <div class="row">
            <h2>业务数据源</h2>
            <ElSelect
              style="width: 175px"
              v-model="code"
              placeholder="全部数据源"
              clearable
              @change="
                schemas = [];
                selected = [];
              "
              ><ElOption
                v-for="s in options"
                :key="s.value"
                v-bind="s" /></ElSelect
            ><small
              >已选择 {{ selected.length }} / {{ scoped.length }} 张表</small
            >
            <ElSelect
              multiple
              clearable
              v-model="schemas"
              placeholder="全部 Schema"
              class="push"
              style="width: 215px"
              collapse-tags
              ><ElOption
                v-for="s in schemaNames"
                :key="s"
                :value="s"
                :label="s"
            /></ElSelect>
            <ElInput
              v-model="filter"
              style="width: 210px"
              :prefix-icon="Search"
              placeholder="搜索表名"
              clearable
            /><ElButton :icon="Refresh" @click="fetchTables">刷新</ElButton>
          </div>
          <div class="scroll">
            <table>
              <thead>
                <tr>
                  <th width="88">
                    <ElCheckbox
                      :model-value="
                        chosenCount > 0 && chosenCount === visible.length
                      "
                      :indeterminate="
                        chosenCount > 0 && chosenCount < visible.length
                      "
                      @change="checkAll(!!$event)"
                      >全选</ElCheckbox
                    >
                  </th>
                  <th>数据表</th>
                  <th width="80">字段</th>
                  <th>可用对象键</th>
                  <th width="90">外键</th>
                  <th width="90">索引</th>
                  <th>表注释</th>
                  <th width="98">详情</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="t in visible"
                  :key="t.table"
                  :class="{ picked: selected.includes(t.table) }"
                >
                  <td>
                    <ElCheckbox
                      :model-value="selected.includes(t.table)"
                      @change="
                        selected = $event
                          ? [...selected, t.table]
                          : selected.filter((s) => s !== t.table)
                      "
                      :aria-label="t.table"
                    />
                  </td>
                  <td>
                    <strong>{{ t.table }}</strong>
                  </td>
                  <td>{{ t.columns.length }}</td>
                  <td>
                    <ElTag v-for="k in keys(t)" :key="k">{{ k }}</ElTag
                    ><small v-if="!keys(t).length">无可用键</small>
                  </td>
                  <td>{{ t.foreignKeys.length }}</td>
                  <td>{{ t.indexes.length }}</td>
                  <td>{{ t.comment || "—" }}</td>
                  <td>
                    <ElButton link type="primary" @click="inspect = t"
                      >查看结构</ElButton
                    >
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <ElDialog
            :model-value="!!inspect"
            :title="inspect?.table"
            width="760px"
            @close="inspect = undefined"
            ><template v-if="inspect">
              <p>{{ inspect.comment }}</p>
              <div class="scroll">
                <table>
                  <thead>
                    <tr>
                      <th>字段</th>
                      <th>字段类型</th>
                      <th>属性类型</th>
                      <th>注释</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="c in inspect.columns" :key="c.column">
                      <td>{{ c.column }}</td>
                      <td>{{ c.type }}</td>
                      <td>{{ c.logical || "暂不支持" }}</td>
                      <td>{{ c.comment }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <h3>索引与约束</h3>
              <p v-for="idx in inspect.indexes" :key="idx.name">
                {{ idx.name }} ·
                {{
                  idx.primaryKey
                    ? "主键"
                    : idx.uniqueKey
                      ? "唯一索引"
                      : "普通索引"
                }}{{ idx.partial ? "（部分）" : "" }} ·
                {{ idx.columns.join(", ") }}
              </p>
              <p v-for="fk in inspect.foreignKeys" :key="fk.name">
                {{ fk.name }} · {{ fk.columns.join(", ") }} →
                {{ fk.target }} ({{ fk.targetColumns.join(", ") }})
              </p>
            </template></ElDialog
          >
        </template>
        <template v-if="step === 1">
          <div class="row">
            <h2>对象与数据源</h2>
            <small>调整表用途，合并来源时请核对主键业务含义。</small
            ><ElTag class="push"
              >{{
                plans.filter((p) =>
                  ["OBJECT", "EDGE", "LOGICAL"].includes(p.role),
                ).length
              }}
              个新对象</ElTag
            >
          </div>
          <div class="scroll">
            <table class="mapping">
              <thead>
                <tr>
                  <th width="17%">来源表</th>
                  <th width="15%">用途</th>
                  <th width="16%">来源键</th>
                  <th width="15%">对象名称</th>
                  <th width="14%">对象编码</th>
                  <th>推导依据</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="p in plans" :key="p.table">
                  <td>
                    <strong>{{ p.table }}</strong>
                    <small class="col" v-if="p.details">{{
                      p.details.description
                    }}</small>
                  </td>
                  <td>
                    <Picker
                      v-if="p.role !== 'EXISTING'"
                      v-model="p.role"
                      required
                      :options="roleOptions"
                      @change="changeRole(p)"
                    /><ElTag v-else>沿用对象</ElTag>
                  </td>
                  <td>
                    <Picker
                      v-if="isObject(p) && p.role !== 'LOGICAL'"
                      v-model="p.key"
                      required
                      :disabled="p.role === 'EXISTING'"
                      :options="keys(metadata(p.table))"
                    /><small v-else>—</small>
                  </td>
                  <td v-if="p.role === 'MERGE'" colspan="2">
                    <Picker
                      v-model="p.mergeInto"
                      :options="mergeOptions(p)"
                      placeholder="合并到对象来源"
                    />
                  </td>
                  <template v-else-if="isObject(p)"
                    ><td>
                      <ElInput
                        v-model="p.label"
                        :disabled="p.role === 'EXISTING'"
                      />
                    </td>
                    <td>
                      <ElInput
                        v-model="p.name"
                        :disabled="p.role === 'EXISTING'"
                      /></td
                  ></template>
                  <td v-else colspan="2">
                    <small>{{
                      p.role === "JOIN" ? "直接连接两个对象" : "不生成映射"
                    }}</small>
                  </td>
                  <td>
                    <span class="level" :class="p.confidence">{{
                      confidence[p.confidence]
                    }}</span
                    >{{ p.reason }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
        <template v-if="step === 2">
          <div class="row">
            <h2>按表选择属性</h2>
            <small>字段类型由业务库决定，保留已有映射与注释。</small>
            <template
              v-if="
                current?.details &&
                !['EXISTING', 'MERGE'].includes(current.role)
              "
            >
              <small>标题属性</small
              ><Picker
                style="width: 145px"
                v-model="current.details.titleColumn"
                :options="
                  current.columns
                    .filter((c) => c.include)
                    .map((c) => ({ value: c.column, label: c.label }))
                "
                placeholder="对象键"
              />
            </template>
            <ElSelect
              class="push"
              style="width: 240px"
              :model-value="current?.table"
              @change="focus = $event"
              ><ElOption
                v-for="p in objects"
                :key="p.table"
                :value="p.table"
                :label="caption(p.label, p.table)"
            /></ElSelect>
          </div>
          <div v-if="current" class="scroll">
            <table class="mapping">
              <thead>
                <tr>
                  <th width="85">采用</th>
                  <th>物理列</th>
                  <th>类型映射</th>
                  <th>属性名称</th>
                  <th>属性编码</th>
                  <th>属性说明</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="f in current.columns" :key="f.column">
                  <td>
                    <ElTag v-if="f.column === current.key">主键</ElTag
                    ><ElTag v-else-if="bound(current, f)" type="info"
                      >已有</ElTag
                    ><ElCheckbox
                      v-else
                      v-model="f.include"
                      :disabled="!column(current, f.column).logical"
                      @change="f.enabled = false"
                    />
                  </td>
                  <td>{{ f.column }}</td>
                  <td>
                    {{ column(current, f.column).type }} →
                    {{ column(current, f.column).logical || "跳过" }}
                  </td>
                  <td
                    v-if="
                      f.column === current.key &&
                      ['MERGE', 'EXISTING'].includes(current.role)
                    "
                    colspan="2"
                  >
                    沿用目标对象主键
                  </td>
                  <template v-else-if="f.column === current.key">
                    <td>{{ current.label }}编号</td>
                    <td><ElInput v-model="f.name" /></td>
                  </template>
                  <template v-else
                    ><td>
                      <ElInput
                        v-model="f.label"
                        :disabled="!f.include || bound(current, f)"
                      />
                    </td>
                    <td>
                      <ElInput
                        v-model="f.name"
                        :disabled="!f.include || bound(current, f)"
                      /></td
                  ></template>
                  <td>
                    {{
                      current.details?.descriptions[f.column] ||
                      column(current, f.column).comment ||
                      "—"
                    }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else>没有可生成的对象属性，可返回调整表用途。</p>
        </template>
        <template v-if="step === 3">
          <div class="row">
            <h2>外键与引用</h2>
            <small>请核对外键、语义推断与样本匹配情况。</small>
            <ElSelect
              v-if="manualOptions.length"
              class="push"
              filterable
              placeholder="添加其他字段…"
              style="width: 235px"
              @change="extra.push($event)"
              ><ElOption
                v-for="item in manualOptions"
                :key="item.value"
                :value="item.value"
                :label="item.label"
            /></ElSelect>
            <ElButton @click="adopt">采纳可用建议</ElButton>
          </div>
          <div class="scroll" v-if="candidates.length">
            <table class="mapping">
              <thead>
                <tr>
                  <th width="65">采用</th>
                  <th width="18%">源字段</th>
                  <th width="16%">目标表</th>
                  <th width="13%">关系名称</th>
                  <th width="14%">正向编码</th>
                  <th width="17%">反向编码</th>
                  <th>推导依据</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="{ p, f } in candidates" :key="id(p, f)">
                  <td><ElCheckbox v-model="f.enabled" /></td>
                  <td>
                    {{ p.table }}<small class="col">{{ f.column }}</small>
                  </td>
                  <td>
                    <Picker
                      v-model="f.target"
                      :options="compatible(p, f)"
                      @change="f.enabled = !!f.target"
                    />
                  </td>
                  <td><ElInput v-model="f.link.label" /></td>
                  <td><ElInput v-model="f.link.name" /></td>
                  <td><ElInput v-model="f.link.inverse" /></td>
                  <td>
                    <span class="level" :class="f.confidence">{{
                      confidence[f.confidence]
                    }}</span
                    >{{ f.reason || "人工指定" }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else>没有外键候选，可添加其他字段。</p>
          <template v-if="associations.length"
            ><h3>多对多关联</h3>
            <div class="scroll">
              <table class="mapping">
                <thead>
                  <tr>
                    <th width="65">采用</th>
                    <th width="15%">来源</th>
                    <th width="17%">源列与对象来源</th>
                    <th width="17%">目标列与对象来源</th>
                    <th width="14%">关系名称</th>
                    <th>正向编码</th>
                    <th>反向编码</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="p in associations" :key="p.table">
                    <td><ElCheckbox v-model="p.connect" /></td>
                    <td>
                      {{ p.table
                      }}<small class="col">{{ roles[p.role] }}</small>
                    </td>
                    <td v-for="k in ['left', 'right'] as const" :key="k">
                      <Picker
                        v-model="p[k]"
                        required
                        :options="
                          p.columns
                            .filter(
                              (c) =>
                                p.role === 'JOIN' ||
                                (c.column !== p.key && c.include),
                            )
                            .map((c) => c.column)
                        "
                      />
                      <Picker
                        v-if="field(p, p[k])"
                        :model-value="field(p, p[k])?.target"
                        :options="compatible(p, field(p, p[k])!)"
                        @update:model-value="assign(p, p[k], $event!)"
                      />
                    </td>
                    <td><ElInput v-model="p.link.label" /></td>
                    <td><ElInput v-model="p.link.name" /></td>
                    <td><ElInput v-model="p.link.inverse" /></td>
                  </tr>
                </tbody>
              </table></div
          ></template>
        </template>
        <GenerationPreview
          v-if="step === 4 && result"
          :preview="result.preview"
        />
        <div class="row footer">
          <small>{{
            step === 4
              ? "已有对象与关系不会被覆盖，保存后可继续编辑。"
              : step === 0
                ? "按规则分析，或使用模型编译中文本体。"
                : "向导内的调整请在离开前保存。"
          }}</small>
          <ElButton
            class="push"
            v-if="step > 0"
            :icon="ArrowLeft"
            @click="
              step--;
              error = '';
            "
            >上一步</ElButton
          >
          <ElButton
            :class="{ push: !step }"
            type="primary"
            v-if="step < 4"
            :disabled="!selected.length"
            :loading="loading"
            @click="working(advance)"
            >{{
              step === 0 ? "分析元数据" : step === 3 ? "校验并预览" : "下一步"
            }}<ElIcon><ArrowRight /></ElIcon
          ></ElButton>
          <SemanticPanel
            v-if="!step"
            :key="base"
            :selected="selected"
            :tables="tables"
            :has-plans="!!plans.length"
            @use="loadSemantic"
          />
          <ElButton
            v-else-if="step === 4 && result?.preview.changes.length"
            type="primary"
            :loading="loading"
            :icon="MagicStick"
            @click="working(submit)"
            >保存生成草稿</ElButton
          >
          <ElButton v-else-if="step === 4" @click="navigate(0)"
            >返回对象类型</ElButton
          >
        </div>
      </article>
    </template>
  </div>
</template>
<style scoped>
.flow {
  display: flex;
  align-items: center;
  background: white;
  border: 1px solid var(--line);
  padding: 19px 28px;
  border-radius: 12px;
  overflow: auto;
}
.flow > div {
  display: flex;
  align-items: center;
  color: #687e94;
  white-space: nowrap;
  gap: 9px;
  flex: 1;
}
.flow > div:last-child {
  flex: 0;
}
.flow > div:not(:last-child):after {
  content: "";
  height: 1px;
  flex: 1;
  background: var(--line);
  margin: 0 19px 0 10px;
}
.flow b {
  width: 25px;
  height: 25px;
  border: 1px solid var(--line);
  display: grid;
  place-items: center;
  border-radius: 50%;
  font-size: 13px;
}
.flow .current {
  font-weight: 650;
  color: var(--teal);
}
.current b {
  background: var(--teal);
  color: white;
}
.done b {
  background: #ddf4ee;
  color: var(--teal);
}
.generator table {
  min-width: 820px;
}
.generator .mapping {
  min-width: 1050px;
}
.generator td {
  font-size: 13px;
  overflow-wrap: anywhere;
}
.generator .picked {
  background: #f7fcfb;
}
.generator .level {
  border-radius: 4px;
  padding: 2px 6px;
  font-size: 12px;
  margin-right: 7px;
  white-space: nowrap;
}
.HIGH {
  color: #127460;
  background: #dcf5eb;
}
.MEDIUM {
  color: #245aa1;
  background: #e1efff;
}
.LOW {
  color: #99591e;
  background: #fff0d8;
}
.col {
  display: block;
  font-family: monospace;
}
td .el-select + .el-select {
  margin-top: 5px;
}
.footer {
  padding-top: 18px;
  margin-top: 16px;
  border-top: 1px solid var(--line);
}
</style>
