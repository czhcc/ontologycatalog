<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  ElButton,
  ElAlert,
  ElInput,
  ElEmpty,
  ElCheckbox,
  ElCheckboxGroup,
  ElSelect,
  ElOption,
  ElTag,
  ElIcon,
} from "element-plus";
import {
  MagicStick,
  Search,
  Setting,
  Coin,
  ArrowRight,
} from "@element-plus/icons-vue";
import { request } from "./api";
import { chatModels, listModels, type ModelProfile } from "./models";
import {
  base,
  revision,
  busy,
  dirty,
  replace,
  domains,
  model,
  navigate,
  live,
  currentDomainName,
} from "./workspace";
import type { Snapshot } from "./model";
import type { Table, Result } from "./generation";
import GenerationPreview from "./GenerationPreview.vue";
type Output = {
  snapshot: Snapshot;
  warnings: string[];
  changes: Result["preview"]["changes"];
  modelName: string;
};
const profiles = ref<ModelProfile[]>([]),
  tables = ref<Table[]>([]),
  selected = ref<string[]>([]),
  query = ref(""),
  modelId = ref(""),
  instruction = ref(""),
  comments = ref(false),
  loading = ref(true),
  running = ref(false),
  error = ref(""),
  warning = ref(""),
  result = ref<Output>();
const active = computed(() =>
  profiles.value.find((m) => m.id === modelId.value),
);
const visible = computed(() =>
  tables.value.filter((t) =>
    t.table.toLowerCase().includes(query.value.trim().toLowerCase()),
  ),
);
const ready = computed(
  () =>
    active.value &&
    !busy.value &&
    !dirty.value &&
    (instruction.value.trim() || selected.value.length),
);
const totalColumns = computed(() =>
  tables.value
    .filter((t) => selected.value.includes(t.table))
    .reduce((n, t) => n + t.columns.length, 0),
);
async function reload() {
  loading.value = true;
  error.value = "";
  warning.value = "";
  try {
    profiles.value = chatModels(await listModels());
    modelId.value = profiles.value.find((m) => m.preferred)?.id ?? "";
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    loading.value = false;
  }
}
async function loadTables() {
  try {
    tables.value = await request<Table[]>("/api/generation/tables");
  } catch {
    warning.value = "暂时无法读取业务表，仍可按需求生成逻辑模型。";
  }
}
onMounted(() => {
  reload();
  loadTables();
});
async function generate() {
  if (!ready.value || !active.value) return;
  running.value = busy.value = true;
  error.value = "";
  try {
    const data = await request<Output>(
      base.value + "/generation/ai-draft?expected=" + revision.value,
      "POST",
      {
        modelId: modelId.value,
        modelVersion: active.value.version,
        tables: selected.value,
        includeComments: comments.value,
        instruction: instruction.value.trim(),
      },
    );
    replace(data.snapshot.model, data.snapshot.revision);
    navigate(25);
    const domain = domains.value.find((d) => d.domain === model.value.domain);
    if (domain) domain.revision = data.snapshot.revision;
    result.value = data;
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = running.value = false;
  }
}
</script>
<template>
  <Teleport defer to="#tools"
    ><ElButton :icon="Setting" @click="navigate(24)"
      >模型管理</ElButton
    ></Teleport
  >
  <div class="stack ai">
    <ElAlert
      v-if="error"
      type="error"
      show-icon
      :closable="false"
      :title="error"
    />
    <template v-if="result">
      <article class="stack">
        <div class="row">
          <ElTag type="success"
            >草稿已保存 · v{{ result.snapshot.revision }}</ElTag
          >
          <h2>{{ result.modelName }} · {{ result.changes.length }} 项变更</h2>
          <ElButton
            class="push"
            @click="
              result = undefined;
              instruction = '';
            "
            >继续建模</ElButton
          >
          <ElButton type="primary" :icon="ArrowRight" @click="navigate(0)"
            >查看对象与映射</ElButton
          >
        </div>
        <small
          >请核对主键、字段含义和关系方向。{{
            live ? "线上仍使用 v" + live + "。" : "当前领域尚未发布。"
          }}在对象类型或关系类型中手动发布后生效。</small
        >
        <GenerationPreview
          :preview="{
            model: result.snapshot.model,
            changes: result.changes,
            warnings: result.warnings,
          }"
        />
      </article>
    </template>
    <article v-else-if="!loading && !profiles.length">
      <ElEmpty
        description="暂无启用的对话模型。可添加 OpenAI 兼容对话模型，或使用现有规则生成。"
        ><ElButton @click="navigate(8)">本体生成</ElButton
        ><ElButton type="primary" @click="navigate(24)"
          >配置模型</ElButton
        ></ElEmpty
      >
    </article>
    <template v-else>
      <div class="columns">
        <article class="stack setup">
          <div class="row">
            <h2>建模需求</h2>
            <ElTag class="push" type="info"
              >{{ currentDomainName }} · v{{ revision }}</ElTag
            >
          </div>
          <label
            >使用模型<ElSelect
              v-model="modelId"
              :loading="loading"
              aria-label="使用模型"
              ><ElOption
                v-for="m in profiles"
                :key="m.id"
                :label="
                  m.name + ' · ' + m.modelName + (m.preferred ? '（默认）' : '')
                "
                :value="m.id" /></ElSelect
          ></label>
          <label
            >业务描述<ElInput
              v-model="instruction"
              type="textarea"
              :rows="7"
              maxlength="4000"
              show-word-limit
              placeholder="例如，建立员工和部门两个对象。员工按人员编号合并人员表与联系方式表，使用部门编号建立所属部门关系。"
          /></label>
          <small
            >可只写需求生成逻辑对象，或选表后让模型推荐属性映射和关系。已有定义仅做增量扩展。</small
          >
          <div class="notice">
            <strong>发送范围</strong>
            <p>
              将发送需求、领域名称、现有对象与关系摘要、所选表的列和约束。不会读取业务数据行。请勿在需求中填写密钥或敏感数据。
            </p>
            <code>{{ active?.baseUrl }}</code>
          </div>
        </article>
        <article class="stack sources">
          <div class="row">
            <h2>业务表</h2>
            <small>可选</small
            ><ElTag class="push">已选 {{ selected.length }} / 20</ElTag>
          </div>
          <ElAlert
            v-if="warning"
            type="warning"
            :title="warning"
            :closable="false"
          />
          <ElInput
            v-model="query"
            :prefix-icon="Search"
            placeholder="按数据源、Schema 或表名筛选"
            clearable
          />
          <ElCheckboxGroup class="pool" v-model="selected" :max="20">
            <div v-for="t in visible" :key="t.table" class="choice">
              <ElCheckbox
                :value="t.table"
                :disabled="selected.length >= 20 && !selected.includes(t.table)"
                ><ElIcon><Coin /></ElIcon> {{ t.table }}</ElCheckbox
              >
              <small>{{ t.columns.length }} 列</small>
            </div>
            <ElEmpty
              v-if="!visible.length"
              :image-size="60"
              :description="
                tables.length
                  ? '没有匹配的表'
                  : '未找到业务表，可直接生成逻辑本体'
              "
              ><ElButton
                v-if="!tables.length"
                link
                type="primary"
                @click="navigate(23)"
                >配置数据源</ElButton
              ></ElEmpty
            >
          </ElCheckboxGroup>
          <div class="row">
            <ElCheckbox v-model="comments" :disabled="!selected.length"
              >附带表与字段注释</ElCheckbox
            ><ElButton
              class="push"
              link
              :disabled="!selected.length"
              @click="selected = []"
              >清空选择</ElButton
            >
          </div>
        </article>
      </div>
      <article class="row footer">
        <div>
          <strong>{{
            selected.length
              ? selected.length + " 张业务表 · " + totalColumns + " 列"
              : "逻辑建模"
          }}</strong>
          <small>{{
            dirty
              ? "当前修改尚未保存，请先完成草稿保存。"
              : "通过校验后自动保存为草稿，发布由你手动完成。"
          }}</small>
        </div>
        <ElButton
          class="push"
          :disabled="!ready"
          :loading="running"
          type="primary"
          size="large"
          :icon="MagicStick"
          @click="generate"
          >{{ running ? "正在生成并校验…" : "生成并保存草稿" }}</ElButton
        >
      </article>
    </template>
  </div>
</template>
<style scoped>
.columns {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 18px;
}
.setup,
.sources {
  align-content: start;
  gap: 18px;
}
.sources {
  grid-template-rows: auto auto 1fr auto;
}
.pool {
  max-height: 360px;
  overflow: auto;
}
.choice {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 9px 5px;
  border-bottom: 1px solid var(--line);
}
.choice:has(.is-checked) {
  background: #f0faf8;
}
.choice .el-checkbox {
  margin-right: 0;
  overflow: hidden;
  min-width: 0;
}
.choice small {
  white-space: nowrap;
}
.notice {
  background: #f1f7fa;
  border-radius: 8px;
  padding: 14px;
  overflow-wrap: anywhere;
}
.notice p {
  margin: 4px 0;
  font-size: 13px;
}
.footer small {
  display: block;
  margin-top: 4px;
}
.ai :deep(.delta) {
  border-top: 1px solid var(--line);
  padding: 10px 0;
  font-size: 13px;
}
@media (max-width: 1100px) {
  .columns {
    grid-template-columns: 1fr;
  }
}
</style>
