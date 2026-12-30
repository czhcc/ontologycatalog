<script setup lang="ts">
import { computed, ref, onMounted, onUnmounted, watch } from "vue";
import {
  ElButton,
  ElConfigProvider,
  ElDialog,
  ElIcon,
  ElInput,
  ElMessage,
  ElOption,
  ElSelect,
  ElTag,
  ElTable,
  ElTableColumn,
  ElEmpty,
} from "element-plus";
import zhCn from "element-plus/es/locale/lang/zh-cn";
import {
  User,
  Lock,
  Key,
  Monitor,
  SetUp,
  ChatDotRound,
  Checked,
  Notebook,
  Operation,
  Files,
  FolderOpened,
  Upload,
  List,
  SwitchButton,
  Menu,
  MagicStick,
  Cpu,
  Opportunity,
  Box,
  Connection,
  Search,
  Reading,
  Setting,
  Grid,
  Coin,
  Share,
  Plus,
  Promotion,
  Clock,
  Document,
  Finished,
  ArrowRight,
  Select,
} from "@element-plus/icons-vue";
import { request } from "./api";
import {
  base,
  currentDomainName,
  busy,
  createDraft,
  dirty,
  discover,
  prepareLeave,
  manager,
  draftError,
  useDraftAutosave,
  domains,
  live,
  load,
  model,
  navigate,
  refresh,
  replace,
  revision,
  save,
  tab,
  tables,
  validate,
} from "./workspace";
import {
  domainError,
  displayDomain,
  normalize,
  type Snapshot,
  type Version,
  type Model,
} from "./model";
import example from "./example.json";
import ModelEditor from "./ModelEditor.vue";
import DataSources from "./DataSources.vue";
import Browse from "./Browse.vue";
import CatalogPanel from "./CatalogPanel.vue";
import Pages from "./Pages.vue";
import Graph from "./Graph.vue";
import ModelPanel from "./ModelPanel.vue";
import AiWorkbench from "./AiWorkbench.vue";
import Generator from "./Generator.vue";
import Collection from "./Collection.vue";
import Discovery from "./Discovery.vue";
import Members from "./Members.vue";
import Governance from "./Governance.vue";
import Tools from "./Tools.vue";
import Reviews from "./Reviews.vue";
import { isAdmin, currentUser } from "./workspace";
defineProps<{ username: string }>();
const draftStatus = useDraftAutosave();
const canEdit = computed(
  () =>
    isAdmin.value ||
    Object.values(currentUser.value.domains).some((n) => n >= 2),
);
const order = computed(() =>
  [
    0, 1, 8, 25, 2, 5, 23, 3, 6, 9, 4, 13, 14, 10, 11, 12, 15, 16, 17, 7, 24,
    18, 19, 20, 21, 22,
  ].filter(
    (i) =>
      isAdmin.value ||
      [2, 4, 5, 15, 16, 20, 22].includes(i) ||
      (i === 13 && canEdit.value) ||
      (manager.value && (i < 2 || i === 19)),
  ),
);

const menu = ref(false);
watch(
  tab,
  () =>
    document
      .querySelector(".sidebar nav .active")
      ?.scrollIntoView({ block: "nearest" }),
  { flush: "post" },
);
const globalTab = (i: number) => i === 4 || i === 3 || (i >= 9 && i !== 25);
async function logout() {
  if (!(await prepareLeave(true))) return;
  busy.value = true;
  try {
    await request("/api/session", "DELETE");
  } finally {
    busy.value = false;
  }
  window.removeEventListener("beforeunload", leave);
  window.location.reload();
}
const nav = [
  { title: "对象类型", icon: Box, group: "本体建模" },
  { title: "关系类型", icon: Connection },
  { title: "对象浏览", icon: Grid, group: "数据探索" },
  { title: "源表目录", icon: Coin },
  { title: "统一检索", icon: Search },
  { title: "领域关系图", icon: Share },
  { title: "知识页面", icon: Reading, group: "知识管理" },
  { title: "领域设置", icon: Setting, group: "系统管理" },
  { title: "本体生成", icon: MagicStick },
  { title: "知识片段", icon: Files },
  { title: "知识源管理", icon: FolderOpened, group: "知识采集" },
  { title: "知识导入", icon: Upload },
  { title: "同步任务", icon: List },
  { title: "知识审核", icon: Checked },
  { title: "知识反馈", icon: ChatDotRound },
  { title: "MCP 服务", icon: Monitor, group: "智能体服务" },
  { title: "工具测试", icon: Operation },
  { title: "调用日志", icon: Notebook },
  { title: "用户管理", icon: User },
  { title: "权限配置", icon: SetUp },
  { title: "API Token", icon: Key },
  { title: "审计日志", icon: Document },
  { title: "修改密码", icon: Lock },
  { title: "数据源管理", icon: Coin, group: "数据管理" },
  { title: "模型管理", icon: Cpu },
  { title: "智能建模", icon: Opportunity },
];
const modal = ref(""),
  sample = ref(false),
  domain = ref(""),
  newName = ref(""),
  newDescription = ref(""),
  raw = ref(""),
  versions = ref<Version[]>([]),
  starting = ref(true);
const choices = computed(() =>
  domains.value.map((d) => (d.domain === model.value.domain ? model.value : d)),
);
const counts = computed(() => [
  model.value.objects.length,
  model.value.links.length,
]);
async function start(demo = false) {
  if (!(await prepareLeave())) return;
  sample.value = demo;
  domain.value = demo ? example.domain : "";
  newName.value = demo ? example.subtitle : "";
  newDescription.value = demo ? example.description : "";
  modal.value = "new";
}
async function create() {
  if (busy.value) return;
  const error = domainError(newName.value, domain.value, domains.value);
  if (error) return ElMessage.warning(error);
  const m: Model = sample.value
    ? normalize(
        structuredClone(example) as Model,
        !tables.value.includes("hr.people"),
      )
    : { domain: "", objects: [], links: [] };
  m.domain = domain.value;
  m.subtitle = newName.value.trim();
  m.description = newDescription.value.trim();
  busy.value = true;
  try {
    await createDraft(m);
    modal.value = "";
    ElMessage.success("领域已创建并保存为草稿");
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : "领域创建失败，请重试");
  } finally {
    busy.value = false;
  }
}
async function apply() {
  const m: Model = JSON.parse(raw.value);
  if (m.domain !== model.value.domain) throw Error("领域编码不一致");
  m.subtitle ??= model.value.subtitle;
  await validate(m);
  replace(m);
  modal.value = "";
}
async function history() {
  versions.value = await request<Version[]>(base.value + "/history");
  modal.value = "history";
}
async function restore(r: number) {
  if (!(await prepareLeave())) return;
  const s = await request<Snapshot>(base.value + "?revision=" + r);
  replace(s.model);
  modal.value = "";
  ElMessage.success("已载入历史版本 " + r);
}
async function check() {
  await validate(model.value);
  ElMessage.success("检查通过，字段、主键及关系映射均有效");
}
function leave(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault();
    e.returnValue = true;
  }
}
onMounted(async () => {
  window.addEventListener("beforeunload", leave);
  try {
    await Promise.all([refresh(), discover()]);
    if (domains.value.length) await load(domains.value[0].domain);
    else if (!isAdmin.value) navigate(4);
  } finally {
    starting.value = false;
  }
});
onUnmounted(() => window.removeEventListener("beforeunload", leave));
</script>
<template>
  <ElConfigProvider :locale="zhCn">
    <div
      class="workspace"
      :inert="busy || starting"
      :aria-busy="busy || starting"
    >
      <div v-if="menu" class="shade" @click="menu = false" />
      <aside class="sidebar" :class="{ opened: menu }">
        <div class="brand">
          <svg
            width="34"
            height="34"
            viewBox="0 0 32 32"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
          >
            <path
              d="M16 2 29 9.5v13L16 30 3 22.5v-13zM3 9.5l13 7.6 13-7.6M16 17v13"
            />
            <circle
              v-for="(p, i) in [
                [16, 17],
                [3, 9.5],
                [29, 9.5],
                [16, 30],
              ]"
              :key="i"
              :cx="p[0]"
              :cy="p[1]"
              r="2"
              fill="currentColor"
            /></svg
          >Ontology Catalog
        </div>
        <div class="switcher">
          <ElSelect
            :model-value="model.domain || undefined"
            placeholder="选择领域"
            aria-label="切换领域"
            @change="load"
          >
            <ElOption
              v-for="d in choices"
              :key="d.domain"
              :value="d.domain"
              :label="displayDomain(d)"
              ><span>{{ displayDomain(d) }}</span>
              <small v-if="displayDomain(d) !== d.domain">
                · {{ d.domain }}</small
              >
            </ElOption> </ElSelect
          ><ElButton
            :icon="Plus"
            v-if="isAdmin"
            aria-label="新建领域"
            title="新建领域"
            @click="start()"
          />
        </div>
        <nav>
          <template v-for="i in order" :key="i"
            ><div
              v-if="nav[i].group || (!isAdmin && (i === 4 || i === 20))"
              class="group"
            >
              {{ nav[i].group || (i === 4 ? "知识管理" : "个人设置") }}
            </div>
            <button
              :disabled="!model.domain && !globalTab(i)"
              :class="{ active: (model.domain || globalTab(i)) && tab === i }"
              @click="
                navigate(i);
                menu = false;
              "
            >
              <ElIcon><component :is="nav[i].icon" /></ElIcon>{{ nav[i].title
              }}<span v-if="i < 2">{{ counts[i] }}</span>
            </button></template
          >
        </nav>
        <div class="account">
          <b>{{ username.slice(0, 1).toUpperCase() }}</b
          ><span>{{ username }}</span
          ><ElButton
            link
            title="退出登录"
            aria-label="退出登录"
            :icon="SwitchButton"
            @click="logout"
          />
        </div>
        <div class="connection">
          <i :class="{ online: tables.length }" />{{
            tables.length
              ? "JDBC · " + tables.length + " 张表"
              : "逻辑建模 · 未连接业务表"
          }}
        </div>
      </aside>
      <main>
        <header class="row">
          <ElButton
            class="openMenu"
            aria-label="打开菜单"
            :icon="Menu"
            @click="menu = true"
          /><span>工作台</span><ElIcon><ArrowRight /></ElIcon
          ><strong
            :title="
              currentDomainName && currentDomainName + ' · ' + model.domain
            "
            :style="{ color: model.iconColor }"
            >{{
              tab === 23 || tab === 3
                ? "数据管理"
                : tab >= 18 && tab !== 25
                  ? "系统管理"
                  : tab >= 15 && tab !== 25
                    ? "智能体服务"
                    : globalTab(tab)
                      ? "全局知识"
                      : currentDomainName || "本体建模"
            }}</strong
          >
          <template v-if="model.domain && !globalTab(tab)">
            <small role="status" :title="draftError">
              <span v-if="draftStatus" :class="{ 'draft-error': draftError }"
                >{{ draftStatus }} · </span
              >编辑 v{{ revision }}
            </small>
            <ElTag :type="live ? 'success' : 'info'" round>{{
              live ? "在线 v" + live : "未发布"
            }}</ElTag>
            <div
              v-if="tab !== 8 && tab !== 25 && manager"
              class="row push actions"
            >
              <ElButton
                text
                :icon="Clock"
                :disabled="!revision"
                @click="history"
                >版本记录</ElButton
              >
              <ElButton
                text
                :icon="Document"
                @click="
                  raw = JSON.stringify(model, null, 2);
                  modal = 'json';
                "
                >模型 JSON</ElButton
              >
              <ElButton v-if="isAdmin" :icon="Finished" @click="check"
                >检查映射</ElButton
              ><ElButton @click="save(false)">保存草稿</ElButton
              ><ElButton type="primary" :icon="Promotion" @click="save(true)"
                >发布</ElButton
              >
            </div>
          </template>
        </header>
        <div
          class="page"
          v-if="model.domain || globalTab(tab)"
          :key="model.domain"
        >
          <div class="row page-title">
            <h1>{{ nav[tab].title }}</h1>
            <small v-if="tab < 2">共 {{ counts[tab] }} 项</small
            ><small v-if="tab === 2 || tab === 5">{{
              live ? "已发布 v" + live : "尚未发布"
            }}</small>
            <div id="tools" class="row push"></div>
          </div>
          <DataSources v-if="tab === 23 && isAdmin" />
          <ModelPanel v-else-if="tab === 24 && isAdmin" />
          <AiWorkbench v-else-if="tab === 25 && isAdmin" />
          <Reviews v-else-if="tab === 13" />
          <Tools v-else-if="tab === 15 || tab === 16" :key="tab" />
          <Members v-else-if="tab === 19 && !isAdmin" /><Governance
            v-else-if="tab >= 14"
            :key="tab"
          />
          <ModelEditor v-else-if="tab < 2 && manager" :key="tab" />
          <ElEmpty
            v-else-if="!live && (tab === 2 || tab === 5)"
            description="请先发布模型"
          />
          <Browse v-else-if="tab === 2" :key="'browse' + live" />
          <Graph v-else-if="tab === 5" :key="'graph' + live" />
          <Pages v-else-if="tab === 6 && isAdmin" :key="'pages' + !!revision" />
          <Generator v-else-if="tab === 8" />
          <Collection v-else-if="tab >= 10" :key="tab" />
          <Discovery v-else-if="tab === 4 || tab === 9" :key="tab" />
          <CatalogPanel v-else-if="isAdmin" :key="'catalog' + tab" />
        </div>
        <div class="welcome" v-else-if="!starting">
          <ElIcon :size="50"><Share /></ElIcon>
          <h1>创建业务领域和本体</h1>
          <p>先定义对象与关系，绑定 JDBC 业务表后即可浏览真实业务数据。</p>
          <ElButton type="primary" :icon="Plus" @click="start()"
            >新建领域</ElButton
          ><ElButton @click="start(true)">载入人员示例</ElButton>
        </div>
      </main>
    </div>
    <ElDialog
      :model-value="!!modal"
      :show-close="!busy"
      :close-on-click-modal="!busy"
      :close-on-press-escape="!busy"
      @close="modal = ''"
      :width="modal === 'new' ? 460 : 760"
      :title="
        modal === 'new'
          ? sample
            ? '载入人员示例'
            : '新建业务领域'
          : modal === 'json'
            ? '模型 JSON'
            : '版本记录'
      "
    >
      <div v-if="modal === 'new'" class="stack">
        <label
          >领域名称
          <ElInput
            id="newName"
            :disabled="busy"
            v-model.trim="newName"
            placeholder="例如 人力资源"
            maxlength="280"
            aria-required="true"
            @keyup.enter="create"
          />
        </label>
        <label
          >领域编码
          <ElInput
            id="newId"
            :disabled="busy"
            v-model.trim="domain"
            placeholder="例如 hr"
            maxlength="63"
            aria-required="true"
            @keyup.enter="create"
          />
          <small
            >以小写英文字母开头，可包含小写字母、数字、短横线和下划线。创建后不可修改。</small
          >
        </label>
        <label
          >领域描述（选填）
          <ElInput
            id="newDescription"
            :disabled="busy"
            v-model="newDescription"
            type="textarea"
            :rows="3"
            maxlength="4096"
            placeholder="例如 管理人员、部门与任职关系"
          />
        </label>
        <small
          >点击「开始建模」会保存首版草稿。后续修改自动保存为草稿，需手动发布。</small
        >
      </div>
      <template v-if="modal === 'json'"
        ><p>可复制配置或粘贴新模型，领域编码须与当前领域一致。</p>
        <ElInput
          class="code"
          v-model="raw"
          type="textarea"
          :rows="18"
          spellcheck="false"
      /></template>
      <template v-if="modal === 'history'"
        ><p>载入旧版本后，修改会自动保存为草稿，手动发布后才会生效。</p>
        <ElTable :data="versions"
          ><ElTableColumn prop="revision" label="版本" /><ElTableColumn
            label="状态"
            ><template #default="{ row }">{{
              row.published ? "已发布" : "草稿"
            }}</template></ElTableColumn
          ><ElTableColumn label="保存时间" width="220"
            ><template #default="{ row }">{{
              new Date(row.created_at).toLocaleString()
            }}</template></ElTableColumn
          ><ElTableColumn
            ><template #default="{ row }"
              ><ElButton link type="primary" @click="restore(row.revision)"
                >载入</ElButton
              ></template
            ></ElTableColumn
          ></ElTable
        ></template
      >
      <template #footer v-if="modal !== 'history'"
        ><ElButton :disabled="busy" @click="modal = ''">取消</ElButton
        ><ElButton
          type="primary"
          :icon="Select"
          :loading="busy"
          @click="modal === 'new' ? create() : apply()"
          >{{ modal === "new" ? "开始建模" : "应用到编辑区" }}</ElButton
        ></template
      >
    </ElDialog>
  </ElConfigProvider>
</template>
