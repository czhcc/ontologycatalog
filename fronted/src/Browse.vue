<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  ElButton,
  ElEmpty,
  ElInput,
  ElIcon,
  ElTable,
  ElTableColumn,
  ElTag,
} from "element-plus";
import { Search, ArrowLeft, ArrowRight } from "@element-plus/icons-vue";
import { base } from "./workspace";
import {
  entryOption,
  directionName,
  caption,
  type Snapshot,
  type ObjectType,
} from "./model";
import { request } from "./api";
import Picker from "./Picker.vue";
interface Result {
  revision: number;
  type: string;
  rows: Record<string, unknown>[];
}
const snapshot = ref<Snapshot>(),
  objects = computed(
    () => snapshot.value?.model.objects.filter((o) => o.sources.length) ?? [],
  );
const result = ref<Result>(),
  target = computed(() =>
    objects.value.find((o) => o.name === result.value?.type),
  );
const filter = ref(""),
  value = ref(""),
  limit = 25;
interface Query {
  source: ObjectType;
  direction?: string;
  id?: string;
  offset: number;
  property?: string;
  value?: string;
}
const query = ref<Query>();
const directions = computed(() =>
  snapshot.value?.model.links
    .filter((l) => l.method !== "LOGICAL")
    .flatMap((l) => [
      ...(l.from === target.value?.name
        ? [{ value: l.name, label: directionName(l) }]
        : []),
      ...(l.to === target.value?.name
        ? [{ value: l.inverse, label: directionName(l, true) }]
        : []),
    ]),
);
const keys = computed(() =>
  target.value
    ? [
        {
          value: target.value.key,
          label: caption(target.value.label + "编号", target.value.key),
        },
        ...target.value.properties.filter((p) => p.table).map(entryOption),
      ]
    : [],
);
const activeLink = computed(() =>
  snapshot.value?.model.links.find(
    (l) =>
      l.name === query.value?.direction || l.inverse === query.value?.direction,
  ),
);
const edges = computed(() => {
  const l = activeLink.value;
  const e =
    l?.method === "OBJECT_BACKED" &&
    objects.value.find((o) => o.name === l.backing);
  return e ? [{ label: e.label + "编号", name: e.key }, ...e.properties] : [];
});
let serial = 0;
async function run(q: Query) {
  const token = ++serial;
  const params = new URLSearchParams({
    limit: String(limit),
    offset: String(q.offset),
  });
  let url = base.value + "/objects/" + encodeURIComponent(q.source.name);
  if (q.direction) {
    url += "/links/" + encodeURIComponent(q.direction);
    params.set("id", String(q.id));
  } else if (q.property) {
    params.set("property", q.property);
    params.set("value", q.value ?? "");
  }
  const data = await request<Result>(url + "?" + params);
  if (token !== serial) return;
  if (data.revision !== snapshot.value?.revision)
    throw Error("已发布版本发生变化，请重新进入对象浏览。");
  query.value = q;
  result.value = data;
}
async function pick(o: ObjectType) {
  filter.value = value.value = "";
  await run({ source: o, offset: 0 });
}
async function search() {
  await run({
    source: target.value!,
    offset: 0,
    property: filter.value,
    value: value.value,
  });
}
async function follow(direction: string, row: Record<string, unknown>) {
  await run({
    source: target.value!,
    direction,
    id: String(row[target.value!.key]),
    offset: 0,
  });
}
onMounted(async () => {
  snapshot.value = await request<Snapshot>(base.value + "?live=true");
  if (objects.value.length) await pick(objects.value[0]);
});
</script>
<template>
  <article>
    <ElEmpty
      v-if="snapshot && !objects.length"
      description="当前版本仅包含逻辑定义。绑定业务表并发布后，即可浏览实例。"
    />
    <div class="row">
      <ElButton
        v-for="o in objects"
        :key="o.id"
        :type="o === target ? 'primary' : 'default'"
        @click="pick(o)"
        >{{ o.label }}</ElButton
      >
    </div>
    <template v-if="target && query && result">
      <div v-if="query.direction" class="row trail">
        <ElButton link :icon="ArrowLeft" @click="pick(query.source)"
          >{{ query.source.label }} / {{ query.id }}</ElButton
        >→
        <ElTag>{{
          activeLink
            ? directionName(activeLink, activeLink.inverse === query.direction)
            : query.direction
        }}</ElTag>
        → {{ target.label }}
      </div>
      <div v-else class="row filters">
        <Picker
          v-model="filter"
          :options="keys"
          placeholder="筛选属性"
        /><ElInput
          v-model="value"
          placeholder="精确匹配值"
          clearable
          @keyup.enter="search"
        /><ElButton :icon="Search" @click="search">查询</ElButton>
      </div>
      <ElTable :data="result.rows" class="results">
        <ElTableColumn
          v-for="{ value: k, label } in keys"
          :key="k"
          :label="label"
          :min-width="Math.min(280, label.length * 10 + 48)"
          ><template #default="{ row }"
            ><small v-if="row[k] == null">空</small
            ><span v-else>{{ row[k] }}</span></template
          ></ElTableColumn
        >
        <ElTableColumn
          v-for="e in edges"
          :key="'edge' + e.name"
          :label="e.label"
          min-width="106"
          ><template #default="{ row }">{{
            row.$edge?.[e.name] ?? "空"
          }}</template></ElTableColumn
        >
        <ElTableColumn
          v-if="directions?.length"
          label="关联对象"
          :min-width="edges.length ? 160 : 280"
          ><template #default="{ row }"
            ><div class="link-actions">
              <ElButton
                v-for="d in directions"
                :key="d.value"
                :title="d.value"
                link
                type="primary"
                @click="follow(d.value, row)"
                >{{ d.label }}</ElButton
              >
            </div></template
          ></ElTableColumn
        >
      </ElTable>
      <div class="row pagination">
        <small
          >第 {{ query.offset / limit + 1 }} 页 ·
          {{ result.rows.length }} 条</small
        >
        <ElButton
          class="push"
          :icon="ArrowLeft"
          :disabled="!query.offset"
          @click="run({ ...query, offset: query.offset - limit })"
          >上一页</ElButton
        >
        <ElButton
          :disabled="result.rows.length < limit"
          @click="run({ ...query, offset: query.offset + limit })"
          >下一页<ElIcon><ArrowRight /></ElIcon
        ></ElButton>
      </div>
    </template>
  </article>
</template>
