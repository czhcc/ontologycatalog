<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from "vue";
import {
  ElAlert,
  ElButton,
  ElCheckbox,
  ElDialog,
  ElInput,
  ElInputNumber,
  ElMessage,
  ElOption,
  ElProgress,
  ElSelect,
  ElTag,
} from "element-plus";
import { MagicStick, Clock } from "@element-plus/icons-vue";
import { base, model, revision, navigate, confirmAction } from "./workspace";
import { listModels, type ModelProfile } from "./models";
import { request } from "./api";
import {
  progress,
  statusLabel,
  compatibleSchema,
  type Job,
  type Summary,
} from "./semantic";
import type { Plan, Table } from "./generation";
const props = defineProps<{
  selected: string[];
  tables: Table[];
  hasPlans: boolean;
}>();
const emit = defineEmits<{ use: [Plan[], string] }>();
const url = base.value + "/generation/semantic";
const history = ref<Summary[]>([]),
  job = ref<Job>(),
  profiles = ref<ModelProfile[]>([]);
const form = reactive({
  chat: "",
  embedding: "",
  instruction: "",
  comments: false,
  profiling: false,
  examples: false,
  limit: 1000,
  merge: true,
  relations: true,
  matchExisting: true,
});
const dialog = ref(false),
  config = ref(false),
  error = ref(""),
  busy = ref(false);
const running = computed(() => job.value?.status === "RUNNING");
const s = computed(() => job.value?.state);
const choices = (type: string) =>
  profiles.value.filter((x) => x.enabled && x.modelType === type);
let timer: ReturnType<typeof setTimeout>,
  closed = false,
  seq = 0;
onUnmounted(() => {
  closed = true;
  clearTimeout(timer);
});
async function work(fn: () => Promise<void>) {
  busy.value = true;
  error.value = "";
  try {
    await fn();
  } catch (e) {
    error.value = (e as Error).message;
    if (!dialog.value && !closed) ElMessage.error(error.value);
  } finally {
    busy.value = false;
  }
}
async function refresh() {
  history.value = await request<Summary[]>(url);
}
function show(next: Job) {
  job.value = next;
  clearTimeout(timer);
  if (running.value && !closed) timer = setTimeout(() => poll(next.id), 1300);
}
async function poll(id: string) {
  const requestId = ++seq;
  try {
    const result = await request<Job>(url + "/" + id);
    if (requestId === seq && !closed) {
      show(result);
      if (!running.value) await refresh();
    }
  } catch (e) {
    if (requestId === seq) error.value = (e as Error).message;
  }
}
onMounted(() =>
  work(async () => {
    await refresh();
    if (history.value[0]) await poll(history.value[0].id);
  }),
);
function open(setup: boolean) {
  config.value = setup;
  dialog.value = true;
  error.value = "";
  if (setup)
    work(async () => {
      profiles.value = await listModels();
      for (const key of ["chat", "embedding"] as const) {
        const list = choices(key === "chat" ? "CHAT" : "EMBEDDING");
        form[key] = list.find((m) => m.preferred)?.id || list[0]?.id || "";
      }
    });
}
function action(verb: "start" | "cancel" | "retry") {
  work(async () => {
    if (
      verb === "cancel" &&
      !(await confirmAction(
        "取消当前编译？已完成的单表结果会保留。",
        "确认取消",
      ))
    )
      return;
    ++seq;
    clearTimeout(timer);
    const start = verb === "start";
    const body = start
      ? {
          ...form,
          embedding: form.embedding || null,
          examples: form.profiling && form.examples,
          tables: props.selected,
        }
      : {};
    const path = start
      ? "?expected=" + revision.value
      : "/" + job.value!.id + "/" + verb;
    show(await request<Job>(url + path, "POST", body));
    config.value = false;
    await refresh();
  });
}
async function usePlans() {
  if (!s.value || !job.value) return;
  if (!compatibleSchema(props.tables, s.value.schema)) {
    error.value = "表结构已变更，请刷新数据表并重新编译";
    return;
  }
  if (
    props.hasPlans &&
    !(await confirmAction("载入此结果将替换当前向导的未保存调整。", "继续载入"))
  )
    return;
  emit("use", JSON.parse(JSON.stringify(s.value.plans)), job.value!.id);
  dialog.value = false;
}
</script>
<template>
  <ElButton :icon="Clock" v-if="history.length" @click="open(false)"
    >编译任务{{ running ? " · " + progress(job!) + "%" : "" }}</ElButton
  >
  <ElButton
    type="primary"
    :icon="MagicStick"
    :disabled="!selected.length || !revision || running || busy"
    @click="open(true)"
    >语义编译</ElButton
  >
  <ElDialog
    v-model="dialog"
    :title="config ? '语义编译' : '语义编译任务'"
    width="min(740px,94vw)"
    top="6vh"
    :close-on-click-modal="false"
    append-to-body
  >
    <section class="semantic">
      <ElAlert v-if="error" type="error" :closable="false" :title="error" />
      <template v-if="config">
        <div class="summary">
          <strong>{{ model.subtitle || model.domain }}</strong
          ><ElTag>{{ selected.length }} 张表</ElTag
          ><span>中文名称 · 英文编码</span>
        </div>
        <div class="pair">
          <label
            >对话模型<ElSelect v-model="form.chat" placeholder="请选择对话模型"
              ><ElOption
                v-for="m in choices('CHAT')"
                :key="m.id"
                :label="m.name"
                :value="m.id" /></ElSelect
          ></label>
          <label
            >向量模型（可选）<ElSelect
              clearable
              v-model="form.embedding"
              placeholder="仅使用规则和对话模型"
              ><ElOption
                v-for="m in choices('EMBEDDING')"
                :key="m.id"
                :label="m.name"
                :value="m.id" /></ElSelect
          ></label>
        </div>
        <ElButton v-if="!busy && !choices('CHAT').length" @click="navigate(24)"
          >前往模型管理配置对话模型</ElButton
        >
        <label
          >业务背景（可选）<ElInput
            type="textarea"
            :rows="3"
            maxlength="4000"
            show-word-limit
            v-model="form.instruction"
            placeholder="例如，人员主表和联系方式使用同一套人员编号，员工通过部门编号归属部门。"
        /></label>
        <div>
          <strong>编译范围</strong>
          <div class="checks">
            <ElCheckbox v-model="form.relations">推断关系与中间表</ElCheckbox
            ><ElCheckbox v-model="form.merge">识别多表合并</ElCheckbox
            ><ElCheckbox v-model="form.matchExisting">匹配已有本体</ElCheckbox>
          </div>
        </div>
        <div>
          <strong>数据使用</strong>
          <div class="checks">
            <ElCheckbox v-model="form.comments">使用表和字段注释</ElCheckbox
            ><ElCheckbox v-model="form.profiling">只读数据画像</ElCheckbox>
            <template v-if="form.profiling"
              ><span>每表</span
              ><ElInputNumber
                size="small"
                :min="1"
                :max="1000"
                :precision="0"
                v-model="form.limit"
              />
              行</template
            >
          </div>
          <ElCheckbox v-if="form.profiling" v-model="form.examples"
            >允许向对话模型发送部分枚举样例（每列最多 3 个）</ElCheckbox
          >
          <p>
            将所选表结构、业务背景{{ form.comments ? "、元数据注释" : ""
            }}{{ form.matchExisting ? "、已有本体名称" : ""
            }}{{ form.profiling ? "、样本统计" : ""
            }}{{
              form.profiling && form.examples ? "及受限枚举值" : ""
            }}发送给所选模型。{{
              form.profiling && form.examples
                ? "请确认枚举值可外发。"
                : "不会向模型发送业务行。"
            }}
          </p>
        </div>
        <ElAlert
          type="info"
          show-icon
          :closable="false"
          title="结果单独保存在编译任务中。核对并保存草稿后，仍需手动发布。"
        />
      </template>
      <template v-else-if="s && job">
        <ElSelect :model-value="job.id" @change="poll" :disabled="busy">
          <ElOption
            v-for="h in history"
            :key="h.id"
            :value="h.id"
            :label="
              new Date(h.started).toLocaleString() +
              ' · ' +
              statusLabel[h.id === job.id ? job.status : h.status] +
              ' · ' +
              h.id.slice(0, 6)
            "
          />
        </ElSelect>
        <div class="summary">
          <strong>{{ s.chatName }}</strong
          ><span>{{ s.embeddingName || "未用向量模型" }}</span
          ><span>基线 v{{ s.revision }}</span>
        </div>
        <strong>{{ s.stage }}</strong>
        <ElProgress
          :percentage="progress(job)"
          :stroke-width="9"
          :color="'#0d887a'"
        />
        <div class="metrics">
          已完成 {{ Object.keys(s.terms).length }} /
          {{ s.schema.length }} 张表　·　调用 {{ s.calls }} 次　·　{{
            (s.elapsedMs / 1000).toFixed(1)
          }}
          秒　·　{{ s.tokens ? s.tokens + " Tokens" : "服务未报告用量" }}
        </div>
        <div class="items">
          <details v-for="t in s.schema" :key="t.table">
            <summary>
              {{ t.table }}　{{ s.terms[t.table]?.label || ""
              }}<span>{{
                s.failures[t.table] ||
                (s.terms[t.table] ? "已提取" : running ? "处理中" : "未完成")
              }}</span>
            </summary>
            <p v-if="s.matches[t.table]?.length">
              相似对象 ·
              {{
                s.matches[t.table].map((m) => m.name + " " + m.score).join("、")
              }}
            </p>
            <div v-for="c in t.columns" :key="c.column" class="stat">
              <b>{{ c.column }}</b>
              <small v-if="s.stats[t.table]?.[c.column]"
                >样本 {{ s.stats[t.table][c.column].rows }} · 非空
                {{ s.stats[t.table][c.column].nonNull }} · 去重
                {{ s.stats[t.table][c.column].distinct }}
                {{
                  s.stats[t.table][c.column].nonNull
                    ? "· 唯一率 " +
                      (
                        (100 * s.stats[t.table][c.column].distinct) /
                        s.stats[t.table][c.column].nonNull
                      ).toFixed(1) +
                      "%"
                    : ""
                }}</small
              >
              <small v-for="suffix in ['', ' →']" :key="suffix"
                ><template
                  v-if="s.matches[t.table + '.' + c.column + suffix]?.length"
                  >{{ suffix ? "候选目标" : "相似属性" }} ·
                  {{
                    s.matches[t.table + "." + c.column + suffix]
                      ?.map((m) => m.name + " " + m.score)
                      .join("、")
                  }}</template
                ></small
              >
            </div>
          </details>
        </div>
        <p v-for="w in s.warnings" :key="w">{{ w }}</p>
        <ElAlert
          v-if="revision !== s.revision"
          type="warning"
          :closable="false"
          title="领域版本已变化，请重新编译。"
        />
      </template>
    </section>
    <template #footer>
      <ElButton @click="dialog = false">{{
        running ? "后台运行" : "关闭"
      }}</ElButton>
      <ElButton
        v-if="config"
        type="primary"
        :loading="busy"
        :disabled="!form.chat || !selected.length"
        @click="action('start')"
        >开始编译</ElButton
      >
      <template v-else-if="job && s">
        <ElButton
          v-if="running"
          type="danger"
          plain
          :disabled="busy"
          @click="action('cancel')"
          >取消编译</ElButton
        >
        <ElButton
          v-else-if="job.status !== 'DONE'"
          :disabled="busy || revision !== s.revision"
          @click="action('retry')"
          >重试未完成表</ElButton
        >
        <ElButton
          type="primary"
          v-if="['DONE', 'PARTIAL'].includes(job.status)"
          :disabled="!s.plans.length || revision !== s.revision"
          @click="usePlans"
          >载入生成方案</ElButton
        >
      </template>
    </template>
  </ElDialog>
</template>
<style scoped>
.semantic {
  display: grid;
  gap: 16px;
  color: var(--el-text-color-primary);
  padding: 0 8px;
  max-height: 68vh;
  overflow: auto;
}
.summary,
.checks {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.checks {
  margin-top: 4px;
}
.summary {
  padding: 14px;
  background: #edf8f6;
  color: #11665e;
  border-radius: 9px;
}
.summary span:last-child {
  margin-left: auto;
  font-size: 13px;
}
.pair {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(215px, 1fr));
  gap: 16px;
}
.semantic label:not(.el-checkbox) {
  display: grid;
  gap: 7px;
}
.semantic p,
.metrics {
  font-size: 13px;
  color: #536880;
  line-height: 1.6;
  margin: 2px 0;
}
.items {
  max-height: 28vh;
  overflow: auto;
}
details {
  padding: 10px 4px;
  border-bottom: 1px solid #dce6ee;
}
summary {
  cursor: pointer;
}
summary span {
  float: right;
  color: #137769;
}
.stat {
  display: grid;
  gap: 3px;
  margin: 10px 16px;
}
.stat small {
  overflow-wrap: anywhere;
}
</style>
