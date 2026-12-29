<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import {
  ElTag,
  ElButton,
  ElDialog,
  ElSelect,
  ElOption,
  ElInput,
  ElEmpty,
} from "element-plus";
import { VideoPlay, Connection, ArrowRight } from "@element-plus/icons-vue";
import {
  rpc,
  endpoint,
  users,
  labels,
  argumentsOf,
  example,
  type User,
  type Tool,
} from "./governance";
import {
  tab,
  selection,
  navigate,
  isAdmin,
  currentUser,
  model,
  confirmAction,
  domains,
} from "./workspace";
import { caption, entryOption, directionName } from "./model";
const available = ref<Tool[]>([]),
  as = ref(""),
  accounts = ref<User[]>([]),
  name = ref(selection.value || "ontology_search"),
  data = ref<Record<string, string>>({}),
  schema = ref(false),
  raw = ref(false),
  json = ref(""),
  output = ref(""),
  loading = ref(false),
  elapsed = ref(0),
  fail = ref(false);
const url = location.origin + endpoint;
// Display localized names in the form. Custom codes and raw JSON stay available for API testing.
const choices = computed(() => {
  const local = data.value.domain === model.value.domain;
  const options: Record<string, { label: string; value: string }[]> = {
    domain: domains.value.map((d) => ({
      value: d.domain,
      label: caption(d.subtitle, d.domain),
    })),
    object_type: local ? model.value.objects.map(entryOption) : [],
    relationship: local
      ? model.value.links.flatMap((l) => [
          entryOption(l),
          {
            value: l.inverse,
            label: caption(directionName(l, true), l.inverse),
          },
        ])
      : [],
  };
  return options;
});
const current = computed(() =>
  available.value.find((t) => t.name === name.value),
);
function select(key: string) {
  name.value = key;
  raw.value = false;
  output.value = "";
  data.value = {};
  if (current.value)
    for (const [k, v] of Object.entries(current.value.inputSchema.properties))
      data.value[k] = String(example(k, v, model.value.domain || "hr"));
}
function toggle() {
  if (!raw.value && current.value)
    json.value = JSON.stringify(
      argumentsOf(current.value.inputSchema, data.value),
      null,
      2,
    );
  raw.value = !raw.value;
}
async function refresh() {
  available.value = [];
  output.value = "";
  available.value = (await rpc("tools/list", {}, as.value)).tools;
  select(current.value ? name.value : available.value[0]?.name || "");
}
async function run() {
  if (!current.value) return;
  if (
    ["ontology_create_page", "ontology_submit_feedback"].includes(name.value) &&
    !(await confirmAction("本次测试将保存真实记录。", "执行调用"))
  )
    return;
  const start = performance.now();
  loading.value = true;
  fail.value = false;
  try {
    const args = raw.value
      ? JSON.parse(json.value)
      : argumentsOf(current.value.inputSchema, data.value);
    const r = await rpc(
      "tools/call",
      { name: name.value, arguments: args },
      as.value,
    );
    fail.value = r.isError;
    output.value = fail.value
      ? r.content[0].text
      : JSON.stringify(r.structuredContent, null, 2);
  } catch (e) {
    fail.value = true;
    output.value = (e as Error).message;
  } finally {
    loading.value = false;
    elapsed.value = Math.round(performance.now() - start);
  }
}
onMounted(async () => {
  await refresh();
  if (isAdmin.value && tab.value === 16)
    accounts.value = (await users()).filter(
      (u) => u.enabled && u.role !== "ADMIN",
    );
});
</script>
<template>
  <div class="gov">
    <template v-if="tab === 15">
      <section class="card6 hero6">
        <div class="row">
          <Connection style="width: 26px" />
          <h2>Ontology Catalog</h2>
          <ElTag type="success" round>服务在线</ElTag
          ><ElButton class="push" :icon="VideoPlay" @click="navigate(16)"
            >测试工具</ElButton
          >
        </div>
        <code>{{ url }}</code>
        <div class="row">
          <span>Streamable HTTP</span><span>Bearer Token</span
          ><span>当前可用 {{ available.length }} 个工具</span>
        </div>
      </section>
      <div class="row">
        <h3>工具目录</h3>
        <small>点击工具查看参数规范</small
        ><ElButton type="primary" link class="push" @click="navigate(20)"
          >管理 API Token</ElButton
        >
      </div>
      <div class="tiles6">
        <section v-for="(t, i) in available" :key="t.name" class="card6 tile6">
          <div class="row">
            <ElTag
              :type="
                ['ontology_create_page', 'ontology_submit_feedback'].includes(
                  t.name,
                )
                  ? 'warning'
                  : 'info'
              "
              >{{
                ["ontology_create_page", "ontology_submit_feedback"].includes(
                  t.name,
                )
                  ? "写入"
                  : "只读"
              }}</ElTag><b>{{ labels[t.name] }}</b>
          </div>
          <code>{{ t.name }}</code>
          <div class="row">
            <ElButton
              link
              @click="
                select(t.name);
                schema = true;
              "
              >参数规范</ElButton
            ><ElButton
              link
              type="primary"
              class="push"
              @click="navigate(16, t.name)"
              >测试 <ArrowRight style="width: 14px"
            /></ElButton>
          </div>
        </section></div
    ></template>
    <template v-else>
      <section class="card6 row">
        <b>调用身份</b
        ><ElSelect
          v-if="isAdmin"
          :disabled="loading"
          v-model="as"
          @change="refresh"
          class="short"
          aria-label="调用身份"
          ><ElOption
            value=""
            :label="currentUser.username + ' · 当前账号'" /><ElOption
            v-for="u in accounts"
            :value="u.username"
            :label="u.display_name + ' · ' + u.username"
            :key="u.username" /></ElSelect
        ><span v-else>{{ currentUser.username }}</span> <b>工具</b
        ><ElSelect
          v-model="name"
          :disabled="loading"
          @change="select"
          style="width: 300px"
          aria-label="工具"
          ><ElOption
            v-for="t in available"
            :key="t.name"
            :value="t.name"
            :label="t.name" /></ElSelect
        ><ElButton
          :disabled="!current"
          link
          type="primary"
          @click="schema = true"
          >查看 Schema</ElButton
        >
      </section>
      <div class="two6" v-if="current">
        <section class="card6 form6">
          <div class="row">
            <h3>{{ labels[name] }}</h3>
            <ElButton class="push" link type="primary" @click="toggle">{{
              raw ? "表单模式" : "JSON 模式"
            }}</ElButton>
          </div>
          <ElInput v-if="raw" type="textarea" v-model="json" :rows="12" />
          <template v-else
            ><label v-for="(p, k) in current.inputSchema.properties" :key="k"
              >{{ k }}
              {{ current.inputSchema.required?.includes(k) ? "*" : "" }}
              <ElSelect v-if="p.enum" v-model="data[k]"
                ><ElOption v-for="v in p.enum" :value="v" :key="v"
              /></ElSelect>
              <ElSelect
                v-else-if="choices[k]?.length"
                v-model="data[k]"
                filterable
                allow-create
                clearable
                default-first-option
                :aria-label="k"
              >
                <ElOption
                  v-for="option in choices[k]"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </ElSelect>
              <ElInput
                v-else
                v-model="data[k]"
                :aria-label="k"
                :placeholder="
                  p.type === 'array' ? 'JSON 数组' : p.description || p.type
                "
                :type="
                  p.type === 'array' || k === 'content' ? 'textarea' : 'text'
                " /></label
          ></template>
          <div class="row">
            <ElButton
              type="primary"
              :icon="VideoPlay"
              @click="run"
              :loading="loading"
              >执行调用</ElButton
            ><ElButton @click="select(name)">重置</ElButton>
          </div>
        </section>
        <section class="card6">
          <div class="row">
            <h3>响应结果</h3>
            <ElTag v-if="output" :type="fail ? 'danger' : 'success'"
              >{{ fail ? "调用失败" : "调用成功" }} · {{ elapsed }} ms</ElTag
            >
          </div>
          <pre v-if="output" class="json6">{{ output }}</pre>
          <ElEmpty v-else description="执行后可查看工具的实际返回值" />
        </section>
      </div>
      <ElEmpty v-else description="该账号暂无可用工具"
    /></template>
    <ElDialog v-model="schema" title="工具参数规范" width="680px"
      ><template v-if="current"
        ><b>{{ current.name }}</b>
        <p>{{ current.description }}</p>
        <pre class="json6">{{
          JSON.stringify(current.inputSchema, null, 2)
        }}</pre>
      </template></ElDialog
    >
  </div>
</template>
