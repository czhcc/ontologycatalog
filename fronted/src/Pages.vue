<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  ElTable,
  ElTableColumn,
  ElEmpty,
  ElDialog,
  ElButton,
  ElTag,
  ElMessage,
  ElIcon,
} from "element-plus";
import { Document, Plus, Edit, Clock } from "@element-plus/icons-vue";
import {
  base,
  refresh,
  revision,
  selection,
  targets,
  confirmAction,
} from "./workspace";
import { referenceLabel, categories, type Edition, type Notes } from "./model";
import { request } from "./api";
import Origins from "./Origins.vue";
import NotesDialog from "./NotesDialog.vue";
const path = base.value + "/pages";
const entries = ref<Edition[]>([]),
  online = ref<Edition[]>([]),
  history = ref<Edition[]>();
const current = computed(
  () =>
    entries.value.find((e) => e.page.id === selection.value) ||
    entries.value[0],
);
const page = computed(() => current.value?.page);
const live = computed(() =>
  online.value.find((e) => e.page.id === page.value?.id),
);
const editing = ref<{ version?: Edition }>(),
  saving = ref(false);
async function reload() {
  if (!revision.value) return;
  const [items, published] = await Promise.all([
    request<Edition[]>(path),
    request<Edition[]>(path + "?live=true"),
    refresh(),
  ]);
  entries.value = items;
  online.value = published;
}
async function save(notes: Notes, publish: boolean, title: string) {
  if (saving.value) return;
  const id = editing.value?.version?.page.id;
  const expected = id ? current.value.revision : 0;
  saving.value = true;
  try {
    const e = await request<Edition>(
      path + "?expected=" + expected + "&publish=" + publish,
      "PUT",
      { id, title, notes },
    );
    editing.value = undefined;
    selection.value = e.page.id;
    await reload();
    ElMessage.success(
      (publish ? "知识页已发布" : "页面草稿已保存") + " · v" + e.revision,
    );
  } finally {
    saving.value = false;
  }
}
async function remove() {
  if (!(await confirmAction("删除此知识页及全部历史版本？"))) return;
  await request(
    path + "/" + page.value.id + "?expected=" + current.value.revision,
    "DELETE",
  );
  await reload();
}
async function versions() {
  history.value = await request<Edition[]>(
    path + "/" + page.value.id + "/history",
  );
}
onMounted(reload);
</script>
<template>
  <ElEmpty v-if="!revision" description="请先保存领域，再创建独立知识页面" />
  <template v-else>
    <Teleport defer to="#tools"
      ><ElButton type="primary" :icon="Plus" @click="editing = {}"
        >新建知识页</ElButton
      ></Teleport
    >
    <div class="split">
      <aside class="list">
        <button
          v-for="e in entries"
          :key="e.page.id"
          :class="{ chosen: e === current }"
          @click="selection = e.page.id"
        >
          <ElIcon><Document /></ElIcon
          ><span
            >{{ e.page.title
            }}<small
              >{{ e.published ? "已发布" : "草稿" }} · v{{ e.revision }}</small
            ></span
          >
        </button>
      </aside>
      <article v-if="page">
        <div class="row">
          <h2>{{ page.title }}</h2>
          <ElTag
            >{{ current.published ? "已发布" : "草稿" }} v{{
              current.revision
            }}</ElTag
          ><small v-if="!current.published && live"
            >在线 v{{ live.revision }}</small
          >
          <ElButton text class="push" :icon="Clock" @click="versions"
            >页面历史</ElButton
          >
          <ElButton :icon="Edit" @click="editing = { version: current }"
            >编辑知识页</ElButton
          ><ElButton text type="danger" @click="remove">删除</ElButton>
        </div>
        <Origins :id="page.id" />
        <p>{{ page.notes.description }}</p>
        <div class="row">
          <small>负责人 · {{ page.notes.owner || "未指定" }}</small
          ><ElTag v-for="s in page.notes.synonyms" :key="s" round type="info">{{
            s
          }}</ElTag>
        </div>
        <div class="prose">
          <div
            v-for="(line, i) in (page.notes.body || '暂无正文').split('\n')"
            :key="i"
            :class="{ heading: /^#{1,4} /.test(line) }"
          >
            <component
              :is="j % 2 ? 'b' : 'span'"
              v-for="(chunk, j) in line
                .replace(/^#{1,4} /, '')
                .replace(/^- /, '• ')
                .split(/\*\*([^*]+)\*\*/)"
              :key="j"
              >{{ chunk }}</component
            >
          </div>
        </div>
        <h3>来源与关联</h3>
        <div class="row ref-line" v-for="(r, i) in page.notes.refs" :key="i">
          <ElTag>{{ categories[r.category] }}</ElTag
          >{{ referenceLabel(r, targets) }}
        </div>
        <p v-if="!page.notes.refs?.length">暂无关联</p>
        <small class="identity">ID　{{ page.id }}</small>
      </article>
      <article v-else>
        <ElEmpty
          description="从术语、规则或指标开始编写，知识页面独立保存和发布。"
        />
      </article>
    </div>
    <ElDialog
      :model-value="!!history"
      @close="history = undefined"
      :title="'页面历史 · ' + page?.title"
      width="680px"
    >
      <ElTable :data="history"
        ><ElTableColumn prop="revision" label="版本" /><ElTableColumn
          prop="page.title"
          label="标题"
          width="240"
        /><ElTableColumn label="状态"
          ><template #default="{ row }">{{
            row.published ? "已发布" : "草稿"
          }}</template></ElTableColumn
        ><ElTableColumn
          ><template #default="{ row }"
            ><ElButton
              link
              type="primary"
              @click="
                history = undefined;
                editing = { version: row as Edition };
              "
              >载入编辑</ElButton
            ></template
          ></ElTableColumn
        ></ElTable
      >
    </ElDialog>
    <NotesDialog
      v-if="editing"
      :item="editing.version?.page || {}"
      kind="DEFAULT"
      :saving="saving"
      @close="editing = undefined"
      @apply="save"
    />
  </template>
</template>
