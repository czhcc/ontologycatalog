<script setup lang="ts">
import { ref, computed, watch } from "vue";
import { ElSelect, ElOption } from "element-plus";
import { sourceOf, schemaOf, sourceOptions } from "./sources";
import { tables } from "./workspace";
const path = defineModel<string>();
const emit = defineEmits<{ change: [] }>();
const code = ref(""),
  schema = ref("");
const choices = computed(() => sourceOptions(tables.value));
const local = computed(() =>
  tables.value.filter((t) => sourceOf(t) === code.value),
);
const schemas = computed(() => [...new Set(local.value.map(schemaOf))]);
const options = computed(() =>
  local.value.filter((t) => schemaOf(t) === schema.value),
);
watch(
  path,
  (p) => {
    if (p) {
      code.value = sourceOf(p);
      schema.value = schemaOf(p);
    }
  },
  { immediate: true },
);
function reset(source = false) {
  if (source) schema.value = "";
  path.value = "";
  emit("change");
}
</script>
<template>
  <div class="table-picker">
    <ElSelect
      v-model="code"
      aria-label="业务数据源"
      placeholder="选择数据源"
      filterable
      @change="reset(true)"
      ><ElOption v-for="s in choices" :key="s.value" v-bind="s"
    /></ElSelect>
    <ElSelect
      v-model="schema"
      aria-label="Schema"
      placeholder="Schema"
      filterable
      :disabled="!code"
      @change="reset()"
      ><ElOption v-for="s in schemas" :key="s" :value="s"
    /></ElSelect>
    <ElSelect
      v-model="path"
      aria-label="业务表"
      placeholder="业务表"
      filterable
      :disabled="!schema"
      @change="emit('change')"
      ><ElOption
        v-for="t in options"
        :key="t"
        :label="t.split('.')[1]"
        :value="t"
    /></ElSelect>
  </div>
  <small v-if="path && !tables.includes(path)" class="missing"
    >当前映射不可用，请检查业务连接及权限</small
  >
</template>
<style scoped>
.table-picker {
  display: grid;
  grid-template-columns: 1.25fr 1fr 1.2fr;
  gap: 8px;
  min-width: 360px;
}
.missing {
  color: var(--el-color-danger);
}
</style>
