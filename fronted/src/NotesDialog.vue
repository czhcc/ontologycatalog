<script setup lang="ts">
import Origins from "./Origins.vue";
import { ref, computed, onMounted } from "vue";
import { ElDialog, ElButton, ElInput, ElTag, ElMessage } from "element-plus";
import { model, tables, targets, refresh } from "./workspace";
import {
  categories,
  referenceLabel,
  targetLabel,
  type Kind,
  type Entry,
  type Notes,
  type Reference,
} from "./model";
import {
  CLASS_RELATION_CATEGORIES,
  RELATIONSHIP_RELATION_CATEGORIES,
} from "./ucLayout";
import Picker from "./Picker.vue";
const props = defineProps<{
  kind: Kind;
  item: { id?: string; title?: string; label?: string; notes?: Notes };
  saving?: boolean;
}>();
const emit = defineEmits<{
  close: [];
  apply: [notes: Notes, publish: boolean, title: string];
}>();
const title = ref(props.item.title || ""),
  n = ref<Notes>(JSON.parse(JSON.stringify(props.item.notes || {})));
const aliases = ref(n.value.synonyms?.join(", ") || "");
const refs = ref<Reference[]>(n.value.refs ?? []);
const page = props.kind === "DEFAULT";
const allowed =
  props.kind === "CLASS"
    ? CLASS_RELATION_CATEGORIES
    : props.kind === "RELATIONSHIP"
      ? RELATIONSHIP_RELATION_CATEGORIES
      : [];
const options = [...allowed, "SOURCE", "RELATED_ASSETS"].map((value) => ({
  value,
  label: categories[value],
}));
const category = ref(options[0].value),
  kindKey = ref("target"),
  target = ref("");
const typed = computed(() => allowed.includes(category.value));
const pool = computed(() => {
  if (page) return targets.value;
  const others = targets.value.filter(
    (t) => t.domain !== model.value.domain || t.type === "DEFAULT",
  );
  const add = (item: Entry, type: Kind, parent?: string) => {
    if (item.id)
      others.push({
        id: item.id,
        name: item.label || item.name,
        domain: model.value.domain,
        domainName: model.value.subtitle,
        type,
        parent,
      });
  };
  for (const o of model.value.objects) {
    add(o, "CLASS");
    for (const p of o.properties) add(p, "PROPERTY", o.id);
  }
  for (const l of model.value.links) add(l, "RELATIONSHIP");
  return others;
});
const choices = computed(() =>
  pool.value
    .filter(
      (t) => t.id !== props.item.id && (!typed.value || t.type === props.kind),
    )
    .map((t) => ({ value: t.id, label: targetLabel(t, pool.value) })),
);
function add() {
  if (!target.value?.trim()) return ElMessage.warning("请选择目标");
  refs.value.push({
    category: category.value,
    [kindKey.value]: target.value.trim(),
  });
  target.value = "";
}
function apply(publish: boolean) {
  if (page && !title.value.trim()) return ElMessage.warning("请填写知识标题");
  emit(
    "apply",
    {
      ...n.value,
      refs: refs.value,
      synonyms: aliases.value
        .split(/[,，]/)
        .map((v) => v.trim())
        .filter(Boolean),
    },
    publish,
    title.value.trim(),
  );
}
onMounted(refresh);
</script>
<template>
  <ElDialog
    :model-value="true"
    @close="emit('close')"
    :close-on-click-modal="false"
    :title="
      page
        ? item.id
          ? '编辑知识页'
          : '新建知识页'
        : (item.label || '未命名') + ' · 说明与关联'
    "
    width="730px"
    top="5vh"
  >
    <label v-if="page">知识标题<ElInput v-model="title" id="pageTitle" /></label
    ><small v-else>{{ item.id }}</small>
    <div class="grid">
      <label>负责人<ElInput id="owner" v-model.trim="n.owner" /></label
      ><label
        >同义词<ElInput id="aliases" v-model="aliases" placeholder="逗号分隔"
      /></label>
    </div>
    <label>描述<ElInput id="desc" v-model.trim="n.description" /></label>
    <label
      >正文 · Markdown<ElInput
        type="textarea"
        id="bodyText"
        :rows="5"
        v-model="n.body"
    /></label>
    <label v-if="kind === 'RELATIONSHIP'"
      >OWL / SHACL 公理 · Turtle 文本<ElInput
        type="textarea"
        :rows="3"
        v-model="n.axioms"
    /></label>
    <h3>语义与资产关联</h3>
    <div class="row ref-line" v-for="(r, i) in refs" :key="i">
      <ElTag>{{ categories[r.category] }}</ElTag>{{ referenceLabel(r, pool)
      }}<ElButton link type="danger" @click="refs.splice(i, 1)">解除</ElButton>
    </div>
    <div class="ref-picker">
      <Picker
        required
        aria-label="关联类别"
        v-model="category"
        :options="options"
        @change="
          kindKey = 'target';
          target = '';
        "
      />
      <Picker
        required
        aria-label="目标类型"
        v-model="kindKey"
        :options="[
          { value: 'target', label: '本体页面' },
          ...(typed
            ? []
            : [
                { value: 'url', label: '网址' },
                { value: 'table', label: '业务表' },
              ]),
        ]"
        @change="target = ''"
      />
      <ElInput
        v-if="kindKey === 'url'"
        v-model="target"
        placeholder="https://…"
      />
      <Picker
        v-else
        aria-label="关联目标"
        v-model="target"
        :options="kindKey === 'table' ? tables : choices"
        placeholder="选择目标"
      />
      <ElButton @click="add">添加关联</ElButton>
    </div>
    <template #footer
      ><Origins v-if="kind === 'PROPERTY'" :id="item.id" /><ElButton
        @click="emit('close')"
        >取消</ElButton
      ><ElButton v-if="page" :disabled="saving" @click="apply(false)"
        >保存页面草稿</ElButton
      ><ElButton type="primary" :loading="saving" @click="apply(page)">{{
        page ? "发布知识页" : "应用到编辑区"
      }}</ElButton></template
    >
  </ElDialog>
</template>
