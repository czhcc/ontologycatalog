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
import { Coin, Refresh, Key } from "@element-plus/icons-vue";
import { request } from "./api";
import type { Asset, Tag } from "./model";
import {
  base,
  model,
  tab,
  domains,
  domainName,
  currentDomainName,
  selection,
  navigate,
  discover,
  revision,
  confirmAction,
  prepareLeave,
  refresh,
  replace,
  load,
} from "./workspace";
import { sourceOf, sourceOptions } from "./sources";
import Picker from "./Picker.vue";
const all = ref<Asset[]>([]);
const code = ref(selection.value ? sourceOf(selection.value) : "");
const choicesBySource = computed(() =>
  sourceOptions(all.value.map((a) => a.table)),
);
const assets = computed(() =>
  all.value.filter((a) => sourceOf(a.table) === code.value),
);
function switchSource() {
  selection.value = target.value = assets.value[0]?.table || "";
}
const asset = computed(
  () =>
    assets.value.find((a) => a.table === selection.value) || assets.value[0],
);
const target = ref(""),
  key = ref(model.value.tagKey || model.value.domain),
  value = ref("");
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
async function reload() {
  all.value = await request<Asset[]>("/api/assets");
  if (!assets.value.length) code.value = choicesBySource.value[0]?.value || "";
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
        currentDomainName.value +
        " 的模型和所有历史？独立知识页和外部引用会阻止删除。",
    ))
  )
    return;
  if (!(await prepareLeave())) return;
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
      ><Picker
        v-if="choicesBySource.length"
        v-model="code"
        :options="choicesBySource"
        required
        style="width: 200px"
        @change="switchSource"
      /><ElButton :icon="Refresh" @click="reread">重新读取</ElButton></Teleport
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
            <ElButton
              link
              type="primary"
              @click="navigate(4, 'table:' + asset.table)"
              >关联知识</ElButton
            >
            <small>{{ asset.fields.length }} 个字段</small
            ><small class="push">所属领域</small
            ><ElTag v-for="d in asset.domains" :key="d">{{
              domainName(d)
            }}</ElTag
            ><small v-if="!asset.domains.length">未归属</small>
          </div>
          <ElTable :data="asset.fields"
            ><ElTableColumn prop="column" label="字段" /><ElTableColumn
              prop="type"
              label="字段类型" /><ElTableColumn label="非空唯一键"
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
      <ElEmpty description="未发现业务表，请先配置业务数据源和 Schema。"
        ><ElButton @click="navigate(23)">配置数据源</ElButton></ElEmpty
      >
    </article>
  </template>
  <div class="stack" v-else>
    <article>
      <div class="row">
        <h2>基本信息</h2>
        <ElTag>领域编码 · {{ model.domain }}</ElTag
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
          >领域名称<ElInput
            id="subtitle"
            v-model.trim="model.subtitle"
            maxlength="280"
            :placeholder="model.domain" /></label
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
        >领域描述<ElInput
          type="textarea"
          :rows="3"
          maxlength="4096"
          v-model="model.description"
      /></label>
    </article>
    <article>
      <h2>全部领域</h2>
      <ElTable :data="domains"
        ><ElTableColumn label="领域名称"
          ><template #default="{ row }">{{
            domainName(row.domain)
          }}</template></ElTableColumn
        ><ElTableColumn label="领域编码" prop="domain" /><ElTableColumn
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
