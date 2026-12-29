<script setup lang="ts">
import { computed, ref } from "vue";
import { ElButton, ElInput, ElEmpty, ElIcon, ElTag } from "element-plus";
import {
  Plus,
  Delete,
  Box,
  Connection,
  EditPen,
} from "@element-plus/icons-vue";
import {
  model,
  navigate,
  fields,
  selection,
  tab,
  tables,
  isAdmin,
  targets,
  confirmAction,
} from "./workspace";
import {
  methods,
  entryOption,
  caption,
  rename,
  columnType,
  setMethod,
  type Entry,
  type Kind,
  type Link,
  type Property,
  type ObjectType,
} from "./model";
import { PROPERTY_DATATYPES, RELATIONSHIP_CARDINALITIES } from "./ucLayout";
import TablePicker from "./TablePicker.vue";
import Picker from "./Picker.vue";
import Origins from "./Origins.vue";
import NotesDialog from "./NotesDialog.vue";
const list = computed(() =>
  tab.value ? model.value.links : model.value.objects,
);
const current = computed(
  () => list.value.find((x) => x.id === selection.value) ?? list.value[0],
);
const object = computed(() =>
  !tab.value ? (current.value as ObjectType) : undefined,
);
const link = computed(() => (tab.value ? (current.value as Link) : undefined));
const editor = ref<{ item: Entry; kind: Kind }>();
function add() {
  const id = crypto.randomUUID();
  const base = { id, name: "", label: "" };
  if (tab.value)
    model.value.links.push({
      ...base,
      from: "",
      to: "",
      inverse: "",
      method: "LOGICAL",
      cardinality: "MANY_TO_ONE",
    });
  else
    model.value.objects.push({
      ...base,
      key: "id",
      title: "id",
      sources: [],
      properties: [],
    });
  selection.value = id;
}
if (selection.value === "+") add();
async function remove() {
  if (
    !(await confirmAction(
      "从编辑区移除「" + (current.value.label || "未命名") + "」？",
      "移除",
    ))
  )
    return;
  list.value.splice(
    list.value.findIndex((x) => x === current.value),
    1,
  );
  selection.value = "";
}
function clearOrphans(o: ObjectType) {
  for (const p of o.properties)
    if (p.table && !o.sources.some((s) => s.table === p.table)) {
      p.table = p.column = undefined;
    }
}
const rowIds = new WeakMap<object, string>();
function rowId(s: object) {
  if (!rowIds.has(s)) rowIds.set(s, crypto.randomUUID());
  return rowIds.get(s)!;
}
function keyName(v: string) {
  const o = object.value!;
  if (o.title === o.key) o.title = v;
  o.key = v;
}
function addProp(o: ObjectType) {
  o.properties.push({
    id: crypto.randomUUID(),
    name: "",
    label: "",
    type: "STRING",
    table: o.sources[0]?.table,
  });
}
function columns(table?: string, key = false) {
  return fields.value
    .filter(
      (f) =>
        f.table === table &&
        (!key ||
          (f.key &&
            ["int2", "int4", "int8", "uuid", "text", "varchar"].includes(
              f.type,
            ))),
    )
    .map((f) => ({ value: f.column, label: f.column + " · " + f.type }));
}
function infer(p: Property) {
  if (p.column)
    p.type = columnType(
      fields.value.find((f) => f.table === p.table && f.column === p.column)
        ?.type,
    );
}
const types = computed(() =>
  model.value.objects.filter((o) => o.name).map(entryOption),
);
const ends = computed(() =>
  link.value?.method === "LOGICAL"
    ? [
        ...types.value,
        ...targets.value
          .filter((t) => t.type === "CLASS" && t.domain !== model.value.domain)
          .map((t) => ({
            value: "@" + t.id,
            label: (t.domainName || t.domain) + " / " + t.name,
          })),
      ]
    : types.value,
);
const foreign = computed(
  () =>
    model.value.objects
      .find((o) => o.name === link.value?.from)
      ?.properties.filter((p) => p.name)
      .map(entryOption) || [],
);
function endpoints(to: string) {
  return model.value.links
    .filter(
      (l) =>
        l.method === "FOREIGN_KEY" &&
        l.from === link.value?.backing &&
        l.to === to,
    )
    .map(entryOption);
}
</script>
<template>
  <Teleport defer to="#tools"
    ><ElButton type="primary" :icon="Plus" @click="add">{{
      tab ? "新增关系" : "新增对象"
    }}</ElButton></Teleport
  >
  <div class="split">
    <aside class="list">
      <button
        v-for="item in list"
        :key="item.id"
        :class="{ chosen: current === item }"
        @click="selection = item.id || ''"
      >
        <ElIcon><component :is="tab ? Connection : Box" /></ElIcon
        ><span
          >{{ item.label || "未命名"
          }}<small>{{ item.name || "—" }}</small></span
        >
      </button>
    </aside>
    <div v-if="current" class="stack">
      <article>
        <div class="row">
          <h2>{{ tab ? "关系定义" : "对象定义" }}</h2>
          <ElTag v-if="current.name" effect="plain">{{ current.name }}</ElTag>
          <ElButton
            class="push"
            text
            :icon="EditPen"
            @click="
              editor = { item: current, kind: tab ? 'RELATIONSHIP' : 'CLASS' }
            "
            >说明与关联</ElButton
          >
          <Origins :id="current.id" />
          <ElButton text type="danger" :icon="Delete" @click="remove"
            >移除</ElButton
          >
        </div>
        <div class="grid">
          <label
            >{{ tab ? "关系名称" : "对象名称"
            }}<ElInput
              v-model.trim="current.label"
              maxlength="200"
              :placeholder="tab ? '例如 当前部门' : '例如 人员'"
          /></label>
          <label
            >{{ tab ? "正向编码" : "对象编码"
            }}<ElInput
              :model-value="current.name"
              maxlength="63"
              :placeholder="tab ? '例如 department' : '例如 Person'"
              @update:model-value="rename(model, current, $event)"
          /></label>
          <template v-if="object"
            ><label
              >主键属性编码<ElInput
                :model-value="object.key"
                @update:model-value="keyName"
            /></label>
            <label
              >标题属性<Picker
                v-model="object.title"
                :options="[
                  { value: object.key, label: caption('主键', object.key) },
                  ...object.properties.filter((p) => p.name).map(entryOption),
                ]" /></label
          ></template>
          <label v-if="link"
            >反向编码<ElInput
              v-model.trim="link.inverse"
              maxlength="63"
              placeholder="例如 employees"
          /></label>
        </div>
        <small
          >名称支持中文。编码用于 API
          和映射，须以英文字母开头，限英文、数字和下划线，最长 63 位。</small
        >
        <div class="grid" v-if="link">
          <label
            >源对象<Picker
              v-model="link.from"
              :options="ends"
              @change="link.foreignProperty = link.sourceLink = undefined"
          /></label>
          <label
            >目标对象<Picker
              v-model="link.to"
              :options="ends"
              @change="link.targetLink = undefined"
          /></label>
        </div>
        <div
          class="row"
          v-if="object?.sources.some((s) => s.table) || link?.table"
          style="margin-top: 16px; flex-wrap: wrap"
        >
          <small>关联知识</small
          ><ElButton
            link
            type="primary"
            v-for="path in object?.sources
              .map((s) => s.table)
              .filter(Boolean) || [link?.table]"
            :key="path"
            @click="navigate(4, 'table:' + path)"
            >{{ path }}</ElButton
          >
        </div>
      </article>
      <template v-if="object">
        <article>
          <div class="row">
            <h2>数据源</h2>
            <small>{{ object.sources.length }} 张表</small>
            <ElButton
              class="push"
              :icon="Plus"
              @click="object.sources.push({ table: '', column: '' })"
              >绑定表</ElButton
            >
          </div>
          <p>同一对象可以绑定多个业务库，按同类型的非空唯一键合并。</p>
          <div v-if="!tables.length" class="row">
            <small>暂无可读的业务表，请检查数据源、Schema 及访问权限。</small
            ><ElButton v-if="isAdmin" type="primary" link @click="navigate(23)"
              >配置数据源</ElButton
            >
          </div>
          <div class="scroll" v-if="object.sources.length">
            <table>
              <thead>
                <tr>
                  <th width="60%">数据源 / Schema / 业务表</th>
                  <th>对应主键</th>
                  <th width="82">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(s, i) in object.sources" :key="rowId(s)">
                  <td>
                    <TablePicker
                      v-model="s.table"
                      @change="
                        s.column = '';
                        clearOrphans(object);
                      "
                    />
                  </td>
                  <td>
                    <Picker
                      v-model="s.column"
                      :options="columns(s.table, true)"
                    />
                  </td>
                  <td>
                    <ElButton
                      link
                      type="danger"
                      @click="
                        object.sources.splice(i, 1);
                        clearOrphans(object);
                      "
                      >移除</ElButton
                    >
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </article>
        <article>
          <div class="row">
            <h2>属性映射</h2>
            <small>{{ object.properties.length }} 个属性</small>
            <ElButton class="push" :icon="Plus" @click="addProp(object)"
              >添加属性</ElButton
            >
          </div>
          <div class="scroll" v-if="object.properties.length">
            <table class="props">
              <thead>
                <tr>
                  <th>属性名称</th>
                  <th>属性编码</th>
                  <th width="25%">来源表</th>
                  <th width="24%">列名</th>
                  <th width="16%">属性类型</th>
                  <th width="108">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(p, i) in object.properties" :key="p.id">
                  <td>
                    <ElInput
                      v-model.trim="p.label"
                      maxlength="200"
                      aria-label="属性名称"
                    />
                  </td>
                  <td>
                    <ElInput
                      aria-label="属性编码"
                      maxlength="63"
                      :model-value="p.name"
                      @update:model-value="rename(model, p, $event)"
                    />
                  </td>
                  <td>
                    <Picker
                      v-model="p.table"
                      :title="p.table"
                      :options="
                        object.sources.map((s) => s.table).filter(Boolean)
                      "
                      @change="p.column = undefined"
                    />
                  </td>
                  <td>
                    <Picker
                      v-model="p.column"
                      :options="columns(p.table)"
                      @change="infer(p)"
                    />
                  </td>
                  <td>
                    <Picker v-model="p.type" :options="PROPERTY_DATATYPES" />
                  </td>
                  <td>
                    <ElButton
                      link
                      type="primary"
                      @click="editor = { item: p, kind: 'PROPERTY' }"
                      >详情</ElButton
                    ><ElButton
                      link
                      type="danger"
                      @click="object.properties.splice(i, 1)"
                      >移除</ElButton
                    >
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </article>
      </template>
      <article v-if="link">
        <h2>映射规则</h2>
        <p>
          外键指向目标主键。中间表记录主键对，关系对象还可保存每段关系的业务属性。
        </p>
        <div class="methods">
          <button
            v-for="(label, k) in methods"
            :key="k"
            :class="{ chosen: k === link.method }"
            @click="k !== link.method && setMethod(link, k)"
          >
            {{ label }}<small>{{ k }}</small>
          </button>
        </div>
        <div class="grid">
          <template
            v-if="link.method === 'LOGICAL' || link.method === 'FOREIGN_KEY'"
          >
            <label v-if="link.method === 'FOREIGN_KEY'"
              >源对象外键属性<Picker
                v-model="link.foreignProperty"
                :options="foreign"
            /></label>
            <label
              >基数<Picker
                v-model="link.cardinality"
                :options="
                  link.method === 'LOGICAL'
                    ? RELATIONSHIP_CARDINALITIES
                    : ['MANY_TO_ONE', 'ONE_TO_ONE']
                "
            /></label>
          </template>
          <template v-else-if="link.method === 'JOIN_TABLE'">
            <label
              >中间表<TablePicker
                v-model="link.table"
                @change="link.sourceColumn = link.targetColumn = undefined"
            /></label>
            <label
              >指向源对象的列<Picker
                v-model="link.sourceColumn"
                :options="columns(link.table)"
            /></label>
            <label
              >指向目标对象的列<Picker
                v-model="link.targetColumn"
                :options="columns(link.table)"
            /></label>
          </template>
          <template v-else>
            <label
              >关系对象<Picker
                v-model="link.backing"
                :options="types"
                @change="link.sourceLink = link.targetLink = undefined"
            /></label>
            <label
              >到源端的外键关系<Picker
                v-model="link.sourceLink"
                :options="endpoints(link.from)"
            /></label>
            <label
              >到目标端的外键关系<Picker
                v-model="link.targetLink"
                :options="endpoints(link.to)"
            /></label>
          </template>
        </div>
      </article>
    </div>
    <article v-else>
      <ElEmpty :description="tab ? '请先添加关系' : '请先添加对象类型'" />
    </article>
  </div>
  <NotesDialog
    v-if="editor"
    :kind="editor.kind"
    :item="editor.item"
    @close="editor = undefined"
    @apply="
      editor.item.notes = $event;
      editor = undefined;
    "
  />
</template>
