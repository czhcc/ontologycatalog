<script setup lang="ts">
import { caption } from "./model";
import { computed, onMounted, ref } from "vue";
import {
  ElInput,
  ElButton,
  ElSelect,
  ElOption,
  ElDialog,
  ElMessage,
  ElEmpty,
  ElTag,
} from "element-plus";
import { Plus } from "@element-plus/icons-vue";
import { request } from "./api";
import {
  domains,
  domainName,
  currentUser,
  isAdmin,
  confirmAction,
} from "./workspace";
import type { Edition, Article } from "./model";
import { stamp } from "./knowledge";
interface Item {
  domain: string;
  edition: Edition;
  owner: string;
  origin: string;
  created: string;
  state: string;
  published?: Article;
  events: {
    state: string;
    actor: string;
    comment_text: string;
    created_at: string;
    revision: number;
  }[];
}
const states: Record<string, string> = {
  DRAFT: "草稿",
  RETURNED: "已退回",
  SUBMITTED: "待审核",
  PUBLISHED: "已发布",
};
const rows = ref<Item[]>([]),
  selected = ref(""),
  filter = ref(""),
  q = ref(""),
  comment = ref(""),
  editing = ref(false),
  domain = ref(""),
  title = ref(""),
  body = ref(""),
  original = ref<Edition>();
const shown = computed(() =>
  rows.value.filter(
    (r) =>
      (!filter.value || r.state === filter.value) &&
      [
        r.owner,
        r.domain,
        domainName(r.domain),
        r.edition.page.title,
        r.edition.page.notes.body,
      ]
        .join(" ")
        .toLowerCase()
        .includes(q.value.trim().toLowerCase()),
  ),
);
const row = computed(
  () =>
    shown.value.find((r) => r.edition.page.id === selected.value) ||
    shown.value[0],
);
const allowed = computed(() =>
  domains.value.filter(
    (d) => isAdmin.value || currentUser.value.domains[d.domain] >= 2,
  ),
);
async function refresh() {
  rows.value = await request<Item[]>("/api/reviews");
  rows.value.sort(
    (a, b) => Number(b.state === "SUBMITTED") - Number(a.state === "SUBMITTED"),
  );
  comment.value = "";
}
function open(item?: Item) {
  original.value = item?.edition;
  domain.value = item?.domain || allowed.value[0]?.domain || "";
  title.value = item?.edition.page.title || "";
  body.value = item?.edition.page.notes.body || "";
  editing.value = true;
}
async function save() {
  const prev = original.value;
  const result = await request<Edition>(
    "/api/domains/" +
      encodeURIComponent(domain.value) +
      "/pages?expected=" +
      (prev?.revision || 0),
    "PUT",
    {
      id: prev?.page.id,
      title: title.value,
      notes: { ...prev?.page.notes, body: body.value },
    },
  );
  editing.value = false;
  filter.value = "";
  selected.value = result.page.id;
  await refresh();
}
async function decide(item: Item, action: string) {
  if (
    action === "PUBLISHED" &&
    !(await confirmAction("将发布此版本并更新正式知识索引。", "确认发布"))
  )
    return;
  await request("/api/reviews/" + item.edition.page.id, "POST", {
    domain: item.domain,
    revision: item.edition.revision,
    action,
    comment: comment.value,
  });
  await refresh();
  ElMessage.success(states[action]);
}
onMounted(refresh);
</script>
<template>
  <div class="gov">
    <Teleport defer to="#tools"
      ><ElButton @click="refresh">刷新</ElButton
      ><ElButton
        :icon="Plus"
        type="primary"
        @click="open()"
        :disabled="!allowed.length"
        >新建草稿</ElButton
      ></Teleport
    >
    <div class="review6">
      <section class="card6">
        <ElInput
          v-model="q"
          placeholder="标题、正文或创建人"
          clearable
          style="margin-bottom: 12px"
        /><ElSelect v-model="filter" clearable placeholder="全部状态"
          ><ElOption v-for="(l, k) in states" :key="k" :value="k" :label="l"
        /></ElSelect>
        <button
          v-for="r in shown"
          class="entry6"
          :class="{ sel6: r === row }"
          :key="r.edition.page.id"
          @click="
            selected = r.edition.page.id;
            comment = '';
          "
        >
          <b>{{ r.edition.page.title }}</b>
          <small
            >{{ states[r.state] }} · {{ r.owner }} ·
            {{ domainName(r.domain) }}</small
          >
        </button>
      </section>
      <section v-if="row" class="card6 form6">
        <div class="row">
          <ElTag>{{ states[row.state] }}</ElTag>
          <h2>{{ row.edition.page.title }}</h2>
          <small class="push"
            >{{ stamp(row.created) }} 创建 · v{{ row.edition.revision }} ·
            {{ row.origin }} · {{ row.owner }}</small
          >
        </div>
        <div class="two6">
          <div class="compare6">
            <b>原发布版本</b>
            <p>{{ row.published?.title || "尚无发布记录" }}</p>
            {{ row.published?.notes.body }}
          </div>
          <div class="compare6 new6">
            <b>当前版本</b>
            <p>{{ row.edition.page.title }}</p>
            {{ row.edition.page.notes.body }}
          </div>
        </div>
        <template
          v-if="
            row.state === 'SUBMITTED' &&
            (isAdmin || currentUser.domains[row.domain] >= 3)
          "
        >
          <label
            >审核意见<ElInput
              v-model="comment"
              type="textarea"
              :rows="3"
              placeholder="退回时请说明需要修改的内容"
          /></label>
          <div class="row">
            <ElButton type="primary" @click="decide(row, 'PUBLISHED')"
              >审核通过并发布</ElButton
            ><ElButton
              @click="decide(row, 'RETURNED')"
              :disabled="!comment.trim()"
              >退回修改</ElButton
            >
          </div>
        </template>
        <div class="row" v-if="row.state !== 'SUBMITTED'">
          <ElButton
            v-if="row.state === 'DRAFT'"
            type="primary"
            @click="decide(row, 'SUBMITTED')"
            >提交审核</ElButton
          ><ElButton @click="open(row)">编辑草稿</ElButton>
        </div>
        <h3>审核记录</h3>
        <div v-for="e in row.events" :key="e.created_at" class="line6">
          <div class="row">
            <b>{{ states[e.state] }}</b><span
              >v{{ e.revision }} · {{ e.actor }}</span
            ><small class="push">{{ stamp(e.created_at) }}</small>
          </div>
          {{ e.comment_text }}
        </div>
      </section>
      <ElEmpty v-else description="暂无相关草稿或审核记录" />
    </div>
    <ElDialog v-model="editing" title="知识草稿" width="640px"
      ><div class="form6">
        <label
          >所属领域<ElSelect v-model="domain" :disabled="!!original"
            ><ElOption
              v-for="d in allowed"
              :key="d.domain"
              :value="d.domain"
              :label="caption(d.subtitle, d.domain)" /></ElSelect
        ></label>
        <label>标题<ElInput v-model="title" placeholder="填写知识标题" /></label
        ><label
          >正文<ElInput
            v-model="body"
            type="textarea"
            :rows="8"
            placeholder="输入规则或说明"
        /></label>
      </div>
      <template #footer
        ><ElButton @click="editing = false">取消</ElButton
        ><ElButton type="primary" @click="save">保存草稿</ElButton></template
      ></ElDialog
    >
  </div>
</template>
