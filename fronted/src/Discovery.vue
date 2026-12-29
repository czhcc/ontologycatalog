<script setup lang="ts">
import { caption } from "./model";
import { ref, computed, onMounted } from "vue";
import {
  ElTag,
  ElInput,
  ElSelect,
  ElOption,
  ElButton,
  ElPagination,
  ElDialog,
  ElMessage,
  ElEmpty,
  ElIcon,
} from "element-plus";
import {
  Search,
  Reading,
  Files,
  TopRight,
  Promotion,
} from "@element-plus/icons-vue";
import {
  api,
  filters,
  sources,
  types,
  stamp,
  type Results,
  type Source,
  type Hit,
} from "./knowledge";
import { request } from "./api";
import {
  tab,
  domains,
  domainName,
  selection,
  tables,
  model,
  targets,
  navigate,
  load,
  prepareLeave,
  busy,
  refresh,
  replace,
} from "./workspace";
import Origins from "./Origins.vue";
import { isAdmin } from "./workspace";
const partial = ref(false);
const snippets = tab.value === 9;
const fromTable = selection.value.startsWith("table:")
  ? selection.value.slice(6)
  : "";
const list = ref<Source[]>([]),
  q = ref(""),
  domain = ref(""),
  type = ref(snippets ? "SNIPPET" : ""),
  source = ref(
    snippets && !selection.value.startsWith("id:") ? selection.value : "",
  ),
  table = ref(fromTable),
  schema = ref("");
const page = ref(1),
  total = ref(0),
  items = ref<Hit[]>([]),
  hit = ref<Hit>(),
  loading = ref(false);
const schemas = computed(() => [
  ...new Set(tables.value.map((t) => t.split(".")[0])),
]);
let serial = 0;
async function search(n = 1) {
  const token = ++serial;
  loading.value = true;
  try {
    const query = filters({
      q: q.value.trim(),
      domain: domain.value,
      type: type.value,
      table: table.value,
      schema: schema.value,
      source: source.value,
      limit: "12",
      offset: String(12 * (n - 1)),
    });
    const r = await request<Results>(api + "/search?" + query);
    if (token !== serial) return;
    partial.value = !!r.partial;
    items.value = r.items;
    total.value = r.total;
    page.value = n;
    hit.value = r.items[0];
  } finally {
    if (token === serial) loading.value = false;
  }
}
function reset() {
  q.value = domain.value = source.value = table.value = schema.value = "";
  type.value = snippets ? "SNIPPET" : "";
  search();
}
const promote = ref(false),
  title = ref(""),
  body = ref(""),
  target = ref(""),
  dest = ref("");
const options = computed(() =>
  targets.value.filter((t) => t.domain === dest.value && t.type !== "DEFAULT"),
);
function begin() {
  dest.value =
    hit.value?.domains[0] ||
    model.value.domain ||
    domains.value[0]?.domain ||
    "";
  title.value = hit.value!.title;
  body.value = hit.value!.body;
  target.value = "";
  promote.value = true;
}
function go(h: Hit) {
  if (h.type === "TABLE" || h.type === "COLUMN") navigate(3, h.tables[0]);
  else
    navigate(
      h.type === "DEFAULT" ? 6 : h.type === "RELATIONSHIP" ? 1 : 0,
      h.parent || h.id,
    );
}
async function open(h: Hit) {
  if (h.type === "TABLE" || h.type === "COLUMN") return go(h);
  const d = h.domains[0];
  if (d !== model.value.domain) await load(d);
  if (d === model.value.domain) go(h);
}
async function save() {
  const d = domains.value.find((v) => v.domain === dest.value);
  if (!d || !(await prepareLeave())) return;
  busy.value = true;
  try {
    const result = await request<{ target: string }>(
      api + "/snippets/" + hit.value!.id + "/promote",
      "POST",
      {
        domain: dest.value,
        expected: d.revision,
        target: target.value || null,
        title: title.value,
        body: body.value,
      },
    );
    promote.value = false;
    const t = options.value.find((o) => o.id === target.value);
    await refresh();
    ElMessage.success("已生成草稿，请审核后发布");
    busy.value = false;
    if (target.value || model.value.domain !== dest.value) {
      const snapshot = await request<import("./model").Snapshot>(
        "/api/domains/" + dest.value,
      );
      replace(snapshot.model, snapshot.revision);
    }
    navigate(
      t ? (t.type === "RELATIONSHIP" ? 1 : 0) : 6,
      t?.parent || result.target,
    );
  } finally {
    busy.value = false;
  }
}
onMounted(async () => {
  if (isAdmin.value) list.value = await request<Source[]>(sources);
  await search();
  if (snippets && selection.value.startsWith("id:"))
    hit.value = await request<Hit>(
      api + "/snippets/" + selection.value.slice(3),
    );
});
</script>
<template>
  <Teleport defer to="#tools"
    ><ElButton v-if="snippets" type="primary" @click="navigate(11, source)"
      >导入知识</ElButton
    ><small v-else>正式知识优先 · 仅显示已发布页面</small></Teleport
  >
  <div class="stack discovery">
    <article class="filtersBox">
      <div class="row">
        <ElInput
          id="query"
          :prefix-icon="Search"
          v-model="q"
          placeholder="输入业务术语、正文、表名或字段名"
          size="large"
          clearable
          @clear="search()"
          @keyup.enter="search()"
        /><ElButton
          type="primary"
          size="large"
          :loading="loading"
          @click="search()"
          >搜索</ElButton
        ><ElButton size="large" @click="reset">重置</ElButton>
      </div>
      <div class="row facets">
        <ElSelect
          v-model="domain"
          placeholder="全部领域"
          clearable
          @change="search()"
          ><ElOption
            v-for="d in domains"
            :key="d.domain"
            :value="d.domain"
            :label="caption(d.subtitle, d.domain)"
        /></ElSelect>
        <ElSelect
          v-if="!snippets"
          v-model="type"
          placeholder="全部类型"
          clearable
          @change="
            source = '';
            search();
          "
          ><ElOption v-for="(v, k) of types" :key="k" :value="k" :label="v"
        /></ElSelect>
        <ElSelect
          v-if="isAdmin"
          v-model="source"
          placeholder="全部知识源"
          clearable
          @change="
            type = snippets || source ? 'SNIPPET' : '';
            search();
          "
          ><ElOption
            v-for="s in list"
            :key="s.id"
            :value="s.id"
            :label="s.name"
        /></ElSelect>
        <ElSelect
          v-model="schema"
          placeholder="全部 Schema"
          clearable
          @change="
            table = '';
            search();
          "
          ><ElOption v-for="s in schemas" :key="s" :value="s"
        /></ElSelect>
        <ElSelect
          v-model="table"
          placeholder="全部业务表"
          clearable
          filterable
          @change="search()"
          ><ElOption
            v-for="t in tables.filter(
              (t) => !schema || t.startsWith(schema + '.'),
            )"
            :key="t"
            :value="t"
        /></ElSelect>
      </div>
    </article>
    <div class="resultsGrid" v-if="hit">
      <article class="choices">
        <div class="row">
          <h2>{{ snippets ? "采集记录" : "检索结果" }}</h2>
          <small class="push">共 {{ total }} 条</small>
        </div>
        <button
          v-for="h in items"
          :key="h.type + h.id"
          :class="{ chosen: h.id === hit.id }"
          @click="hit = h"
        >
          <ElIcon><Files v-if="h.source" /><Reading v-else /></ElIcon>
          <span
            ><strong>{{ h.title }}</strong
            ><small>{{
              h.source ||
              h.domains.map(domainName).join("、") ||
              h.tables[0] ||
              "全局"
            }}</small></span
          >
          <ElTag size="small" :type="h.source ? 'warning' : 'success'">{{
            types[h.type]
          }}</ElTag>
        </button>
        <small v-if="partial">仅显示部分候选，请缩小检索范围</small
        ><ElPagination
          v-if="total > 12"
          layout="prev, pager, next"
          :pager-count="5"
          :current-page="page"
          :total="total"
          :page-size="12"
          @current-change="search"
        />
      </article>
      <article class="detail">
        <div class="row">
          <ElTag :type="hit.source ? 'warning' : 'success'">{{
            hit.source
              ? "采集知识"
              : hit.type === "TABLE" || hit.type === "COLUMN"
                ? "业务资产"
                : "正式知识"
          }}</ElTag><small>{{ types[hit.type] }}</small>
          <ElButton
            v-if="hit.source && isAdmin"
            type="primary"
            class="push"
            :icon="Promotion"
            :disabled="!domains.length"
            @click="begin"
            >晋升为草稿</ElButton
          >
          <ElButton
            v-else-if="isAdmin"
            class="push"
            :icon="TopRight"
            @click="open(hit)"
            >查看定义</ElButton
          >
        </div>
        <p v-if="hit.source && !domains.length">
          请先新建并保存一个领域，再晋升知识。
        </p>
        <h2>{{ hit.title }}</h2>
        <div class="row wrap">
          <ElTag v-for="s in hit.synonyms" :key="s" round type="info">{{
            s
          }}</ElTag>
        </div>
        <p v-if="hit.description">{{ hit.description }}</p>
        <div v-if="hit.body" class="body">{{ hit.body }}</div>
        <dl>
          <dt>所属领域</dt>
          <dd>{{ hit.domains.map(domainName).join("、") || "未归属" }}</dd>
          <template v-if="hit.source"
            ><dt>知识来源</dt>
            <dd>{{ hit.source }}</dd>
            <dt>外部标识</dt>
            <dd>{{ hit.externalId }}</dd>
            <dt>源更新时间</dt>
            <dd>{{ stamp(hit.updated) }}</dd></template
          >
          <template v-if="hit.column"
            ><dt>字段</dt>
            <dd>{{ hit.column }}</dd></template
          >
          <dt>关联业务表</dt>
          <dd>
            <span v-if="!hit.tables.length">无</span
            ><ElButton
              link
              type="primary"
              v-for="t in hit.tables"
              :key="t"
              :disabled="!isAdmin"
              @click="navigate(3, t)"
              >{{ t }}</ElButton
            >
          </dd>
        </dl>
        <a
          v-if="hit.url"
          :href="hit.url"
          target="_blank"
          rel="noopener noreferrer"
          >打开原始文档 ↗</a
        >
        <Origins v-if="isAdmin && !hit.source" :id="hit.id" />
      </article>
    </div>
    <article v-else-if="!loading">
      <ElEmpty description="没有找到匹配的知识或资产" />
    </article>
  </div>
  <ElDialog v-model="promote" title="晋升为草稿" width="620px">
    <div class="stack">
      <div class="grid">
        <label
          >目标领域<ElSelect v-model="dest" @change="target = ''"
            ><ElOption
              v-for="d in domains"
              :key="d.domain"
              :value="d.domain"
              :label="caption(d.subtitle, d.domain)" /></ElSelect
        ></label>
        <label
          >晋升方式<ElSelect
            v-model="target"
            filterable
            placeholder="新建知识页"
            ><ElOption label="新建知识页" value="" /><ElOption
              v-for="t in options"
              :key="t.id"
              :value="t.id"
              :label="'追加至' + types[t.type] + ' · ' + t.name" /></ElSelect
        ></label>
      </div>
      <label v-if="!target"
        >标题<ElInput id="promotion-title" v-model="title"
      /></label>
      <label
        >{{ target ? "追加到当前草稿的说明正文" : "正文"
        }}<ElInput type="textarea" id="promotion-body" :rows="7" v-model="body"
      /></label>
      <small
        >保留原始快照、同义词及关联资产。后续采集不会改写已晋升的内容。</small
      >
    </div>
    <template #footer
      ><ElButton @click="promote = false">取消</ElButton
      ><ElButton
        type="primary"
        :disabled="busy || !dest || !body.trim() || (!target && !title.trim())"
        @click="save"
        >生成草稿</ElButton
      ></template
    ></ElDialog
  >
</template>
<style scoped>
.filtersBox .row:first-child .el-input {
  flex: 1;
  min-width: 155px;
}
.facets {
  margin-top: 14px;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(155px, 1fr));
}
.facets .el-select {
  min-width: 0;
}
.resultsGrid {
  display: grid;
  grid-template-columns: minmax(310px, 36%) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.choices {
  padding: 10px;
}
.choices > .row {
  padding: 8px 10px 15px;
}
.choices button:not(.el-pagination button) {
  width: 100%;
  padding: 14px 10px;
  display: flex;
  align-items: center;
  gap: 12px;
  border: 1px solid transparent;
  background: white;
  text-align: left;
  border-radius: 8px;
}
.choices button.chosen {
  background: #e9f7f4;
  border-color: #9ad8cc;
}
.choices button:hover {
  background: #f3f9fa;
}
.choices button span:not(.el-tag) {
  min-width: 0;
}
.choices button strong,
.choices button small {
  display: block;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.choices button small {
  margin-top: 4px;
  font-size: 12px;
}
.choices .el-tag {
  margin-left: auto;
}
.choices .el-icon {
  color: var(--teal);
  font-size: 19px;
}
.detail {
  overflow-wrap: anywhere;
  padding: 26px;
  position: sticky;
  top: 10px;
}
.detail h2 {
  margin: 24px 0 12px;
  font-size: 22px;
}
.detail dl {
  display: grid;
  grid-template-columns: 92px 1fr;
  row-gap: 14px;
  border-top: 1px solid var(--line);
  padding-top: 20px;
  margin: 20px 0;
}
.detail dt {
  color: var(--muted);
}
.detail dd {
  margin: 0;
}
.body {
  white-space: pre-wrap;
  line-height: 1.9;
  margin-top: 18px;
  color: #334d60;
  max-height: 32vh;
  overflow: auto;
}
.wrap {
  flex-wrap: wrap;
}
@media (max-width: 1050px) {
  .resultsGrid {
    grid-template-columns: 1fr;
  }
  .facets {
    display: grid;
    grid-template-columns: 1fr 1fr;
  }
}
</style>
