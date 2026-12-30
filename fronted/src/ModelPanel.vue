<script setup lang="ts">
// Ported from czhcc/agent-graph frontend/src/ModelPanel.vue, using the workbench's Element Plus controls.
import { computed, onMounted, ref } from "vue";
import {
  ElButton,
  ElEmpty,
  ElInput,
  ElTag,
  ElDialog,
  ElCheckbox,
  ElMessage,
  ElAlert,
  ElIcon,
} from "element-plus";
import { Plus, Search, Cpu, Connection } from "@element-plus/icons-vue";
import { confirmAction, model, navigate } from "./workspace";
import {
  listModels,
  saveModel,
  deleteModel,
  testModel,
  draft,
  type ModelProfile,
} from "./models";
const models = ref<ModelProfile[]>([]),
  original = ref<ModelProfile>(),
  edit = ref(draft()),
  query = ref(""),
  open = ref(false),
  busy = ref(false),
  testing = ref(""),
  error = ref("");
const results = computed(() =>
  models.value.filter((m) =>
    [m.name, m.modelName].some((v) =>
      v.toLowerCase().includes(query.value.trim().toLowerCase()),
    ),
  ),
);
const needsKey = computed(
  () =>
    !original.value ||
    original.value.baseUrl !== edit.value.baseUrl.replace(/\/+$/, ""),
);
const checks = ref<Record<string, string>>({});
async function reload() {
  models.value = await listModels();
}
async function perform(work: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    await work();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
    testing.value = "";
  }
}
function start(item?: ModelProfile) {
  original.value = item;
  edit.value = draft(item);
  error.value = "";
  open.value = true;
}
function save() {
  perform(async () => {
    const saved = await saveModel(edit.value, original.value?.id);
    delete checks.value[saved.id];
    open.value = false;
    query.value = "";
    ElMessage.success("已保存「" + saved.name + "」");
    await reload();
  });
}
async function toggle(item: ModelProfile) {
  if (
    item.enabled &&
    !(await confirmAction(
      "停用「" + item.name + "」后，智能建模将无法使用它。",
      "确认停用",
    ))
  )
    return;
  perform(async () => {
    await saveModel(
      { ...draft(item), enabled: !item.enabled, preferred: false },
      item.id,
    );
    delete checks.value[item.id];
    await reload();
  });
}
async function remove(item: ModelProfile) {
  if (
    !(await confirmAction(
      "永久删除「" + item.name + "」和已保存的密钥？已有本体版本将保留。",
    ))
  )
    return;
  perform(async () => {
    await deleteModel(item);
    await reload();
  });
}
function prefer(item: ModelProfile) {
  perform(async () => {
    await saveModel({ ...draft(item), preferred: true }, item.id);
    await reload();
  });
}
function test(item: ModelProfile) {
  perform(async () => {
    testing.value = item.id;
    delete checks.value[item.id];
    const r = await testModel(item.id);
    checks.value[item.id] = "连接成功 · " + r.elapsedMs + " ms";
  });
}
onMounted(() => perform(reload));
</script>
<template>
  <Teleport defer to="#tools"
    ><ElButton :disabled="busy" @click="perform(reload)">刷新</ElButton
    ><ElButton type="primary" :disabled="busy" :icon="Plus" @click="start()"
      >新增模型</ElButton
    ></Teleport
  >
  <div class="stack">
    <article class="row">
      <div>
        <h2>OpenAI 兼容模型</h2>
        <small
          >已启用 {{ models.filter((m) => m.enabled).length }} /
          {{ models.length }} 个模型 · 首个启用的模型自动设为默认</small
        >
      </div>
      <ElInput
        class="push"
        style="max-width: 300px"
        v-model="query"
        clearable
        :prefix-icon="Search"
        placeholder="搜索名称或模型标识"
      />
    </article>
    <ElAlert
      v-if="error && !open"
      type="error"
      :title="error"
      :closable="false"
    />
    <ElEmpty
      v-if="!busy && !results.length"
      :description="
        models.length
          ? '没有匹配的模型'
          : '还没有模型。添加后可测试连接并用于智能建模。'
      "
    />
    <div class="profiles">
      <article v-for="m in results" :key="m.id" class="stack">
        <div class="row">
          <ElIcon class="chip"><Cpu /></ElIcon>
          <h2>{{ m.name }}</h2>
          <ElTag v-if="m.preferred">默认</ElTag
          ><ElTag class="push" :type="m.enabled ? 'success' : 'info'">{{
            m.enabled ? "已启用" : "已停用"
          }}</ElTag>
        </div>
        <div>
          <code>{{ m.modelName }}</code>
          <div class="url">{{ m.baseUrl }}</div>
        </div>
        <div class="row">
          <ElButton
            :icon="Connection"
            :disabled="busy || !m.enabled"
            :loading="testing === m.id"
            @click="test(m)"
            >测试连接</ElButton
          ><small class="ok">{{ checks[m.id] }}</small>
          <ElButton
            v-if="model.domain && m.enabled && m.preferred"
            class="push"
            type="primary"
            link
            :disabled="busy"
            @click="navigate(25)"
            >进入智能建模 →</ElButton
          >
        </div>
        <div class="row actions">
          <ElButton link type="primary" :disabled="busy" @click="start(m)"
            >编辑</ElButton
          >
          <ElButton link :disabled="busy" @click="toggle(m)">{{
            m.enabled ? "停用" : "启用"
          }}</ElButton>
          <ElButton
            v-if="m.enabled && !m.preferred"
            link
            :disabled="busy"
            @click="prefer(m)"
            >设为默认</ElButton
          >
          <ElButton
            class="push"
            link
            type="danger"
            :disabled="busy"
            @click="remove(m)"
            >删除</ElButton
          >
        </div>
      </article>
    </div>
  </div>
  <ElDialog
    v-model="open"
    :title="original ? '编辑模型' : '新增模型'"
    width="min(560px, 92vw)"
    :close-on-click-modal="false"
    :show-close="!busy"
    :close-on-press-escape="!busy"
    @closed="
      edit = draft();
      error = '';
    "
  >
    <form autocomplete="off" class="stack" @submit.prevent="save">
      <ElAlert v-if="error" type="error" :title="error" :closable="false" />
      <label
        >显示名称<ElInput
          v-model.trim="edit.name"
          maxlength="80"
          placeholder="例如 本地千问"
      /></label>
      <label
        >模型标识<ElInput
          v-model.trim="edit.modelName"
          maxlength="200"
          placeholder="服务商提供的模型 ID"
      /></label>
      <label
        >服务地址<ElInput
          v-model.trim="edit.baseUrl"
          maxlength="512"
          placeholder="https://api.example.com/v1"
        /><small
          >填入 API 根地址，包含版本路径，省略 /chat/completions。</small
        ></label
      >
      <ElAlert
        v-if="edit.baseUrl.startsWith('http:')"
        type="warning"
        title="HTTP 明文传输密钥与消息，仅建议用于本机测试。"
        :closable="false"
      />
      <label
        >API Key<ElInput
          type="password"
          autocomplete="new-password"
          v-model="edit.apiKey"
          maxlength="4096"
          :placeholder="needsKey ? '请输入 API Key' : '留空保留原密钥'"
        /><small
          >服务端加密保存。更换地址需重填，免鉴权本地服务可填 local。</small
        ></label
      >
      <div class="row">
        <ElCheckbox
          v-model="edit.enabled"
          @change="
            (v) => {
              if (!v) edit.preferred = false;
            }
          "
          >启用此模型</ElCheckbox
        >
        <ElCheckbox :disabled="!edit.enabled" v-model="edit.preferred"
          >设为默认模型</ElCheckbox
        >
      </div>
      <div class="row">
        <ElButton class="push" :disabled="busy" @click="open = false"
          >取消</ElButton
        ><ElButton
          type="primary"
          native-type="submit"
          :loading="busy"
          :disabled="
            !edit.name ||
            !edit.modelName ||
            !edit.baseUrl ||
            (needsKey && !edit.apiKey.trim())
          "
          >保存模型</ElButton
        >
      </div>
    </form></ElDialog
  >
</template>
<style scoped>
.profiles {
  display: grid;
  gap: 16px;
  grid-template-columns: repeat(auto-fill, minmax(min(420px, 100%), 1fr));
}
.profiles article {
  overflow-wrap: anywhere;
  gap: 20px;
}
.chip {
  background: #e6f5f3;
  color: var(--teal);
  padding: 10px;
  border-radius: 10px;
  font-size: 20px;
  box-sizing: content-box;
}
.url {
  margin-top: 5px;
  color: var(--muted);
}
.ok {
  color: var(--teal);
}
.actions {
  padding-top: 15px;
  border-top: 1px solid var(--line);
}
</style>
