<script setup lang="ts">
import { caption } from "./model";
import { ref, computed, onMounted } from "vue";
import {
  ElAlert,
  ElButton,
  ElInput,
  ElDialog,
  ElMessage,
  ElSelect,
  ElOption,
  ElSwitch,
  ElTag,
  ElEmpty,
  ElProgress,
} from "element-plus";
import {
  Plus,
  Refresh,
  UploadFilled,
  ArrowRight,
  FolderOpened,
  Files,
  Timer,
  Warning,
  Check,
} from "@element-plus/icons-vue";
import {
  tab,
  selection,
  domains,
  domainName,
  navigate,
  confirmAction,
  busy,
} from "./workspace";
import { request } from "./api";
import {
  api,
  sources,
  kinds,
  states,
  stamp,
  paths,
  sync,
  type Source,
  type Item,
  type Run,
  type Outcome,
} from "./knowledge";
import { sourceOptions } from "./sources";
import { tables } from "./workspace";
const dbChoices = computed(() => sourceOptions(tables.value));
const list = ref<Source[]>([]),
  runs = ref<Run[]>([]),
  editing = ref<Source>(),
  picked = ref(selection.value),
  details = ref<Run>(),
  errors = ref<Outcome[]>([]);
const source = computed(() => list.value.find((s) => s.id === picked.value));
const latest = (id: string) => runs.value.find((r) => r.sourceId === id);
const waiting = ref(false),
  done = ref(0),
  files = ref<File[]>([]),
  preview = ref<Item[]>([]),
  result = ref<Run>(),
  force = ref(false),
  message = ref("");
const rows = computed(() =>
  runs.value.filter((r) => !picked.value || r.sourceId === picked.value),
);
function clear() {
  done.value = 0;
  preview.value = [];
  result.value = undefined;
  message.value = "";
  force.value = false;
}
async function reload() {
  [list.value, runs.value] = await Promise.all([
    request<Source[]>(sources),
    request<Run[]>(api + "/runs"),
  ]);
  if (tab.value === 11 && !source.value)
    picked.value = list.value.find((s) => s.enabled)?.id || "";
}
onMounted(reload);
function edit(s?: Source) {
  editing.value = s
    ? { ...s }
    : {
        id: "",
        name: "",
        kind: "MARKDOWN",
        dataSource: dbChoices.value[0]?.value,
        baseUrl: "",
        description: "",
        domain: "",
        enabled: true,
        revision: 0,
        count: 0,
      };
}
async function save() {
  const s = editing.value!;
  if (s.kind === "POSTGRES_METADATA" && !s.dataSource)
    return ElMessage.warning("请先选择业务数据源");
  if (!s.name.trim()) return ElMessage.warning("请输入名称");
  waiting.value = true;
  try {
    await request(s.id ? paths(s) : sources, s.id ? "PUT" : "POST", {
      ...s,
      id: s.id || null,
    });
    editing.value = undefined;
    await reload();
    ElMessage.success("已保存知识源");
  } finally {
    waiting.value = false;
  }
}
async function remove(s: Source) {
  if (
    !(await confirmAction(
      "删除「" +
        s.name +
        "」、同步记录和 " +
        s.count +
        " 条片段？已晋升的知识与来源快照将保留。",
    ))
  )
    return;
  await request(paths(s) + "?expected=" + s.revision, "DELETE");
  await reload();
}
async function inspect(run: Run) {
  errors.value = await request(api + "/runs/" + run.id + "/errors");
  details.value = run;
}
async function cancel(r: Run) {
  if (
    !(await confirmAction("停止后保留已提交的批次，不执行删除。", "停止同步"))
  )
    return;
  await request(
    sources + "/" + r.sourceId + "/runs/" + r.runId + "/finish?abort=true",
    "POST",
    {},
  );
  details.value = undefined;
  await reload();
}
async function analyze() {
  const s = source.value!;
  clear();
  waiting.value = true;
  try {
    const input = await Promise.all(
      files.value.map(async (file) => ({
        name: file.name,
        text: new TextDecoder("utf-8", { fatal: true }).decode(
          await file.arrayBuffer(),
        ),
        updated: new Date(file.lastModified).toISOString(),
      })),
    );
    preview.value = await request<Item[]>(paths(s) + "/preview", "POST", input);
  } catch (e) {
    message.value = (e as Error).message;
  } finally {
    waiting.value = false;
  }
}
async function execute() {
  if (
    !(await confirmAction(
      force.value
        ? "重新按完整清单同步，允许超过保护阈值删除缺失记录。确定已核对清单？"
        : "将按本次完整清单同步。此前属于此来源、本次未提交的片段可能被删除。已晋升的内容不受影响。",
      force.value ? "确认强制同步" : "确认同步",
    ))
  ) {
    force.value = false;
    return;
  }
  busy.value = waiting.value = true;
  done.value = 0;
  message.value = "";
  try {
    result.value = await sync(
      source.value!,
      preview.value,
      force.value,
      (v) => (done.value = v),
    );
    await reload();
  } catch (e) {
    message.value = (e as Error).message;
  } finally {
    busy.value = waiting.value = force.value = false;
  }
}
function selectFiles(event: Event) {
  clear();
  const el = event.target as HTMLInputElement;
  files.value = Array.from(el.files || []);
  el.value = "";
  if (files.value.reduce((n, f) => n + f.size, 0) > 12 * 1024 * 1024) {
    files.value = [];
    message.value = "单次文件总大小请控制在 12 MB 内";
  }
}
</script>
<template>
  <Teleport defer to="#tools">
    <ElButton v-if="tab !== 11" :icon="Refresh" @click="reload">刷新</ElButton>
    <ElButton v-if="tab === 10" type="primary" :icon="Plus" @click="edit()"
      >新建知识源</ElButton
    >
    <ElButton v-else @click="navigate(10)">知识源管理</ElButton>
  </Teleport>
  <div class="stack collection">
    <template v-if="tab === 10">
      <section class="stats">
        <div
          v-for="([label, n, icon], i) in [
            ['已启用来源', list.filter((s) => s.enabled).length, FolderOpened],
            ['已采集片段', list.reduce((n, s) => n + s.count, 0), Files],
            ['同步中', runs.filter((r) => r.state === 'RUNNING').length, Timer],
            [
              '最近同步异常',
              list.filter((s) => latest(s.id)?.state.startsWith('FAIL')).length,
              Warning,
            ],
          ]"
          :key="i"
        >
          <component :is="icon" :class="{ warn: i === 3 }" /><span
            >{{ label }}<b>{{ n }}</b></span
          >
        </div>
      </section>
      <article>
        <h2>采集来源</h2>
        <p>一个来源维护一组独立的片段。同步时请提交该来源的完整清单。</p>
        <div class="scroll" v-if="list.length">
          <table>
            <thead>
              <tr>
                <th>知识源 / 类型</th>
                <th>指定领域</th>
                <th>片段</th>
                <th>最近任务</th>
                <th>状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="s in list" :key="s.id">
                <td>
                  <strong>{{ s.name }}</strong><small
                    >{{ kinds[s.kind]
                    }}{{
                      s.kind === "POSTGRES_METADATA" ? " · " + s.dataSource : ""
                    }}</small
                  >
                </td>
                <td>{{ s.domain ? domainName(s.domain) : "按资产标签" }}</td>
                <td>
                  <ElButton link type="primary" @click="navigate(9, s.id)"
                    >{{ s.count }} 条</ElButton
                  >
                </td>
                <td>
                  <template v-if="latest(s.id)"
                    >{{ states[latest(s.id)!.state]
                    }}<small>{{
                      stamp(latest(s.id)?.started)
                    }}</small></template
                  ><small v-else>尚未同步</small>
                </td>
                <td>
                  <ElTag :type="s.enabled ? 'success' : 'info'">{{
                    s.enabled ? "已启用" : "已停用"
                  }}</ElTag>
                </td>
                <td>
                  <ElButton
                    link
                    type="primary"
                    :disabled="!s.enabled"
                    @click="navigate(11, s.id)"
                    >同步</ElButton
                  ><ElButton link @click="navigate(12, s.id)">记录</ElButton
                  ><ElButton link @click="edit(s)">编辑</ElButton
                  ><ElButton link type="danger" @click="remove(s)"
                    >删除</ElButton
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <ElEmpty v-else description="新建知识源后，可预览并导入业务知识。" />
      </article>
      <ElDialog
        :model-value="!!editing"
        @close="editing = undefined"
        :title="editing?.id ? '编辑知识源' : '新建知识源'"
        width="560px"
      >
        <div v-if="editing" class="stack">
          <label
            >名称<ElInput
              id="source-name"
              v-model="editing.name"
              maxlength="200"
              placeholder="例如 人事制度汇编"
          /></label>
          <div class="grid">
            <label
              >连接器<ElSelect v-model="editing.kind" :disabled="!!editing.id"
                ><ElOption
                  v-for="(v, k) of kinds"
                  :key="k"
                  :label="v"
                  :value="k" /></ElSelect
            ></label>
            <label
              >指定领域（可选）<ElSelect
                clearable
                v-model="editing.domain"
                placeholder="按资产标签"
                ><ElOption
                  v-for="d in domains"
                  :key="d.domain"
                  :value="d.domain"
                  :label="caption(d.subtitle, d.domain)" /></ElSelect
            ></label>
          </div>
          <label v-if="editing.kind === 'POSTGRES_METADATA'"
            >业务数据源<ElSelect
              v-model="editing.dataSource"
              :disabled="!!editing.id"
              placeholder="选择业务连接"
              ><ElOption
                v-for="d in dbChoices"
                :key="d.value"
                v-bind="d" /></ElSelect
          ></label>
          <label v-if="['MARKDOWN', 'CSV_GLOSSARY'].includes(editing.kind)"
            >原始文档根网址（可选）<ElInput
              id="source-url"
              v-model="editing.baseUrl"
              placeholder="https://wiki.example.org/hr"
          /></label>
          <label
            >说明<ElInput
              id="source-note"
              v-model="editing.description"
              type="textarea"
              :rows="3"
              maxlength="4096"
          /></label>
          <label>启用　<ElSwitch v-model="editing.enabled" /></label>
        </div>
        <template #footer
          ><ElButton @click="editing = undefined">取消</ElButton
          ><ElButton type="primary" :loading="waiting" @click="save"
            >保存知识源</ElButton
          ></template
        ></ElDialog
      >
    </template>
    <template v-else>
      <article>
        <div class="row">
          <h2>{{ tab === 11 ? "选择采集来源" : "任务历史" }}</h2>
          <ElSelect
            style="max-width: 300px"
            v-model="picked"
            :disabled="waiting"
            :clearable="tab === 12"
            placeholder="全部知识源"
            @change="
              clear();
              files = [];
            "
          >
            <ElOption
              v-for="s in list"
              :key="s.id"
              :value="s.id"
              :label="s.name"
              :disabled="tab === 11 && !s.enabled"
          /></ElSelect>
          <ElTag v-if="source">{{ kinds[source.kind] }}</ElTag>
          <small v-if="source">已采集 {{ source.count }} 条</small>
        </div>
        <template v-if="tab === 11 && source">
          <p v-if="source.description">{{ source.description }}</p>
          <template v-if="source.kind === 'API'">
            <h3>外部系统推送</h3>
            <code
              >POST {{ paths(source) }}/runs?expected={{
                source.revision
              }}</code
            >
            <p>
              登录后创建任务，按返回的 runId 分批提交
              merge，完整清单提交成功后调用 finish。请求格式见 README。
            </p></template
          >
          <template v-else>
            <label class="upload" v-if="source.kind !== 'POSTGRES_METADATA'">
              <UploadFilled /><strong>{{
                files.length
                  ? files.map((f) => f.name).join("、")
                  : "点击选择文件"
              }}</strong>
              <small>{{
                source.kind === "MARKDOWN"
                  ? "按二级标题拆分 Markdown 文档，自动识别可读的表名"
                  : "CSV 必需列 term、definition，可选 synonyms、tables，多个值用英文分号分隔"
              }}</small>
              <small>UTF-8　·　可多选，最多 100 个文件</small>
              <input
                hidden
                :disabled="waiting"
                type="file"
                multiple
                :accept="source.kind === 'MARKDOWN' ? '.md' : '.csv'"
                @change="selectFiles"
              />
            </label>
            <p v-else>读取允许访问的 JDBC 业务表和字段注释，不采集业务行。</p>
            <div class="row">
              <ElButton
                :loading="waiting"
                :disabled="source.kind !== 'POSTGRES_METADATA' && !files.length"
                :icon="ArrowRight"
                type="primary"
                @click="analyze"
                >解析并预览</ElButton
              ><small>预览不会写入知识库</small>
            </div>
          </template>
        </template>
        <ElEmpty
          v-if="tab === 11 && !source"
          description="请先新建并启用知识源"
        />
      </article>
      <ElAlert v-if="message" :title="message" type="error" :closable="false" />
      <article v-if="tab === 11 && preview.length">
        <div class="row">
          <h2>导入预览</h2>
          <ElTag>{{ preview.length }} 条片段</ElTag>
          <ElButton class="push" v-if="result" @click="navigate(12, picked)"
            >查看任务</ElButton
          >
          <ElButton
            v-if="result?.state === 'FINISHED'"
            type="primary"
            @click="navigate(9, picked)"
            >查看片段</ElButton
          >
          <ElButton
            v-else-if="result?.state === 'FAILED_SAFE'"
            type="danger"
            @click="
              force = true;
              execute();
            "
            >核对后强制重跑</ElButton
          >
          <ElButton
            v-else
            :class="{ push: !result }"
            :loading="waiting"
            :icon="Check"
            type="primary"
            @click="execute"
            >{{ result ? "重新同步" : "开始同步" }}</ElButton
          >
        </div>
        <p>
          按完整清单同步，未再次提交的旧片段将被移除。已晋升的草稿和正式知识保留。
        </p>
        <ElProgress
          v-if="waiting"
          :percentage="Math.floor((100 * done) / preview.length)"
        />
        <ElAlert
          v-if="result"
          :type="result.state === 'FINISHED' ? 'success' : 'warning'"
          :closable="false"
          :title="
            states[result.state] +
            ' · 新增 ' +
            result.created +
            ' · 更新 ' +
            result.replaced +
            ' · 不变 ' +
            result.unchanged +
            ' · 过期 ' +
            result.stale +
            ' · 错误 ' +
            result.failed +
            ' · 删除 ' +
            result.dropped
          "
          :description="result.message"
        />
        <div class="scroll">
          <table>
            <thead>
              <tr>
                <th>标题与外部标识</th>
                <th width="40%">内容</th>
                <th>关联资产</th>
                <th>同义词</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="i in preview" :key="i.externalId">
                <td>
                  <strong>{{ i.title }}</strong><small>{{
                    i.externalId
                  }}</small>
                </td>
                <td>
                  {{ i.body.slice(0, 220) }}{{ i.body.length > 220 ? "…" : "" }}
                </td>
                <td>
                  <ElTag v-for="t in i.tables" :key="t">{{ t }}</ElTag>
                </td>
                <td>{{ i.synonyms.join("、") || "—" }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
      <article v-if="tab === 12">
        <div class="row">
          <h2>同步记录</h2>
          <small>最近 500 次任务 · 数量按外部标识统计</small>
        </div>
        <div class="scroll" v-if="rows.length">
          <table>
            <thead>
              <tr>
                <th>来源与任务编号</th>
                <th>开始时间</th>
                <th>状态</th>
                <th>新增</th>
                <th>更新</th>
                <th>不变</th>
                <th>过期</th>
                <th>错误</th>
                <th>删除</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in rows" :key="r.id">
                <td>
                  <strong>{{ r.source }}</strong><small
                    >RUN · {{ r.runId }}</small
                  >
                </td>
                <td>{{ stamp(r.started) }}</td>
                <td>
                  <ElTag
                    :type="
                      r.state === 'FINISHED'
                        ? 'success'
                        : r.state.startsWith('FAIL')
                          ? 'warning'
                          : 'info'
                    "
                    >{{ states[r.state] }}</ElTag
                  >
                </td>
                <td>{{ r.created }}</td>
                <td>{{ r.replaced }}</td>
                <td>{{ r.unchanged }}</td>
                <td>{{ r.stale }}</td>
                <td>{{ r.failed }}</td>
                <td>{{ r.dropped }}</td>
                <td>
                  <ElButton link type="primary" @click="inspect(r)"
                    >查看详情</ElButton
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <ElEmpty v-else description="没有同步记录" />
      </article>
      <ElDialog
        title="同步详情"
        :model-value="!!details"
        @close="details = undefined"
        width="680px"
      >
        <template v-if="details"
          ><h2>{{ details.source }} · RUN {{ details.runId }}</h2>
          <p>
            {{ states[details.state] }} · {{ stamp(details.started) }} —
            {{ stamp(details.finished) }}
          </p>
          <ElAlert
            v-if="details.message"
            :closable="false"
            type="warning"
            :title="details.message"
          />
          <p>
            新增 {{ details.created }} · 更新 {{ details.replaced }} · 不变
            {{ details.unchanged }} · 过期 {{ details.stale }} · 错误
            {{ details.failed }} · 删除 {{ details.dropped }}
          </p>
          <p v-for="(e, i) in errors" :key="i">
            {{ e.outcome }} · {{ e.externalId }} · {{ e.message }}
          </p>
          <ElButton
            v-if="details.state === 'RUNNING'"
            type="danger"
            @click="cancel(details)"
            >停止同步</ElButton
          >
          <ElButton
            v-else
            type="primary"
            @click="navigate(11, details.sourceId)"
            >重新导入完整清单</ElButton
          >
        </template></ElDialog
      >
    </template>
  </div>
</template>
<style scoped>
.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}
.stats > div {
  display: flex;
  align-items: center;
  gap: 16px;
  border: 1px solid var(--line);
  padding: 19px 21px;
  border-radius: 12px;
  background: white;
  color: var(--muted);
}
.stats svg,
.upload svg {
  width: 44px;
  padding: 10px;
  color: var(--teal);
  background: #e3f6f1;
  border-radius: 11px;
}
.stats .warn {
  color: #ab6e1f;
  background: #fff4df;
}
.stats b {
  display: block;
  font-size: 23px;
  color: var(--ink);
}
td small {
  display: block;
  font-size: 12px;
  margin-top: 4px;
}
td {
  padding-block: 15px;
  overflow-wrap: anywhere;
}
.scroll {
  margin-top: 16px;
  max-height: 62vh;
}
table {
  min-width: 830px;
}
.upload {
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 7px;
  align-items: center;
  justify-content: center;
  padding: 28px;
  margin: 20px 0;
  background: #f7fbfc;
  border: 1px dashed #87b9b3;
  border-radius: 10px;
  overflow-wrap: anywhere;
}
@media (max-width: 1000px) {
  .stats {
    grid-template-columns: 1fr 1fr;
  }
  .row {
    flex-wrap: wrap;
  }
}
</style>
