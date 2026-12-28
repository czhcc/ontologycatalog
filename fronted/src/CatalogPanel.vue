<script setup lang="ts">
import { ref, computed, onMounted } from "vue";
import {
  ElInput,
  ElButton,
  ElTag,
  ElIcon,
  ElEmpty,
  ElTable,
  ElTableColumn,
  ElMessage,
} from "element-plus";
import { Coin, Search, Refresh, Key } from "@element-plus/icons-vue";
import { request } from "./api";
import type { Asset, Tag } from "./model";
import {
  base,
  model,
  tab,
  domains,
  selection,
  discover,
  revision,
  confirmAction,
  refresh,
  replace,
  load,
} from "./workspace";
import Picker from "./Picker.vue";
const assets = ref<Asset[]>([]);
const asset = computed(
  () =>
    assets.value.find((a) => a.table === selection.value) || assets.value[0],
);
const target = ref(""),
  key = ref(model.value.tagKey || model.value.domain),
  value = ref("");
const query = ref(""),
  hits =
    ref<{ id: string; name: string; type: string; propertyColumn: string }[]>();
const choices = computed(() =>
  asset.value
    ? [
        { value: asset.value.table, label: "表 · " + asset.value.table },
        {
          value: asset.value.table.split(".")[0],
          label: "Schema · " + asset.value.table.split(".")[0],
        },
      ]
    : [],
);
let serial = 0;
async function search() {
  const token = ++serial;
  const result = await request<typeof hits.value>(
    base.value + "/search?q=" + encodeURIComponent(query.value),
  );
  if (serial === token) hits.value = result;
}
async function reload() {
  assets.value = await request<Asset[]>("/api/assets");
  target.value = asset.value?.table || "";
}
async function reread() {
  await discover();
  await reload();
}
async function tag() {
  await request("/api/tags", "PUT", {
    asset: target.value,
    key: key.value,
    value: value.value,
  });
  value.value = "";
  await reload();
  ElMessage.success("已设置标签");
}
async function untag(t: Tag) {
  if (
    !(await confirmAction(
      "解除该资产标签？Schema 标签会影响其下所有表。",
      "解除",
    ))
  )
    return;
  await request(
    "/api/tags?" + new URLSearchParams({ asset: t.asset, key: t.key }),
    "DELETE",
  );
  await reload();
}
async function remove() {
  if (
    !(await confirmAction(
      "删除 " +
        model.value.domain +
        " 的模型和所有历史？独立知识页和外部引用会阻止删除。",
    ))
  )
    return;
  await request(
    base.value + "?expected=" + revision.value + "&force=true",
    "DELETE",
  );
  replace({ domain: "", objects: [], links: [] }, 0);
  await refresh();
  if (domains.value.length) await load(domains.value[0].domain);
}
onMounted(async () => {
  if (tab.value === 3) await reload();
});
</script>
<template>
  <template v-if="tab === 3">
    <Teleport defer to="#tools"
      ><ElButton :icon="Refresh" @click="reread">重新读取</ElButton></Teleport
    >
    <div class="split" v-if="asset">
      <aside class="list">
        <button
          v-for="a in assets"
          :key="a.table"
          :class="{ chosen: asset === a }"
          @click="selection = target = a.table"
        >
          <ElIcon><Coin /></ElIcon>{{ a.table }}
        </button>
      </aside>
      <div class="stack">
        <article>
          <div class="row">
            <h2>{{ asset.table }}</h2>
            <small>{{ asset.fields.length }} 个字段</small
            ><small class="push">所属领域</small
            ><ElTag v-for="d in asset.domains" :key="d">{{ d }}</ElTag
            ><small v-if="!asset.domains.length">未归属</small>
          </div>
          <ElTable :data="asset.fields"
            ><ElTableColumn prop="column" label="字段" /><ElTableColumn
              prop="type"
              label="PG 类型" /><ElTableColumn label="非空唯一键"
              ><template #default="{ row }"
                ><ElTag v-if="row.key" type="warning"
                  ><ElIcon><Key /></ElIcon> 是</ElTag
                ></template
              ></ElTableColumn
            ><ElTableColumn prop="comment" label="注释"
          /></ElTable>
        </article>
        <article>
          <h2>资产标签</h2>
          <p>标签仅保存在配置库中。Schema 下的所有表继承其标签。</p>
          <div class="row filters">
            <Picker v-model="target" :options="choices" /><ElInput
              id="tagKey"
              v-model.trim="key"
              placeholder="标签键"
            /><ElInput
              id="tagValue"
              v-model.trim="value"
              placeholder="标签值，可空"
            /><ElButton type="primary" @click="tag">设置标签</ElButton>
          </div>
          <ElTable :data="asset.tags"
            ><ElTableColumn prop="asset" label="标签来源" /><ElTableColumn
              prop="key"
              label="键"
            /><ElTableColumn prop="value" label="值" /><ElTableColumn
              label="操作"
              ><template #default="{ row }"
                ><ElButton link type="danger" @click="untag(row as Tag)"
                  >移除</ElButton
                ></template
              ></ElTableColumn
            ></ElTable
          >
        </article>
      </div>
    </div>
    <article v-else>
      <ElEmpty
        description="未发现业务表。配置 OC_SOURCE_URL 和只读用户后重新启动服务。"
      />
    </article>
  </template>
  <article v-else-if="tab === 4">
    <div class="row">
      <ElInput
        id="query"
        style="max-width: 480px"
        v-model="query"
        :prefix-icon="Search"
        clearable
        placeholder="例如 full_name"
        @keyup.enter="search"
      /><ElButton type="primary" @click="search">搜索</ElButton>
    </div>
    <p>检索已发布的知识页、同义词、正文、对象、属性、关系、表和字段。</p>
    <ElTable v-if="hits" :data="hits" empty-text="未找到匹配项"
      ><ElTableColumn label="类型" prop="type" /><ElTableColumn
        label="名称"
        prop="name" /><ElTableColumn
        label="映射列"
        prop="propertyColumn" /><ElTableColumn
        label="页面 ID"
        prop="id"
        min-width="250"
    /></ElTable>
  </article>
  <div class="stack" v-else>
    <article>
      <div class="row">
        <h2>基本信息</h2>
        <ElTag>{{ model.domain }}</ElTag
        ><ElButton
          class="push"
          text
          type="danger"
          v-if="revision"
          @click="remove"
          >删除领域</ElButton
        >
      </div>
      <p>更改会直接进入编辑区，发布后按标签键匹配业务表和 Schema。</p>
      <div class="grid">
        <label
          >副标题<ElInput id="subtitle" v-model.trim="model.subtitle" /></label
        ><label
          >标签键<ElInput
            v-model.trim="model.tagKey"
            :placeholder="model.domain"
        /></label>
      </div>
      <div class="grid">
        <label
          >图标名<ElInput
            v-model.trim="model.iconName"
            placeholder="例如 book" /></label
        ><label
          >图标颜色<ElInput v-model.trim="model.iconColor" placeholder="#067969"
            ><template #prefix
              ><i
                class="color"
                :style="{ background: model.iconColor }" /></template></ElInput
        ></label>
      </div>
      <label
        >领域描述<ElInput type="textarea" :rows="3" v-model="model.description"
      /></label>
    </article>
    <article>
      <h2>全部领域</h2>
      <ElTable :data="domains"
        ><ElTableColumn label="标识" prop="domain" /><ElTableColumn
          label="副标题"
          prop="subtitle" /><ElTableColumn
          label="标签键"
          prop="tag_key" /><ElTableColumn label="状态"
          ><template #default="{ row }"
            ><ElTag :type="row.live ? 'success' : 'info'">{{
              row.live ? "在线 v" + row.live : "草稿"
            }}</ElTag></template
          ></ElTableColumn
        ><ElTableColumn label="当前版本" prop="revision"
      /></ElTable>
    </article>
  </div>
</template>
