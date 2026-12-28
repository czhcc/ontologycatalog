<script setup lang="ts">
import { ElSelect, ElOption } from "element-plus";
defineProps<{
  options: (string | { value: string; label: string })[];
  placeholder?: string;
  required?: boolean;
}>();
const value = defineModel<string>();
</script>
<template>
  <ElSelect
    v-model="value"
    :clearable="!required"
    filterable
    :placeholder="placeholder || '请选择'"
  >
    <ElOption
      v-for="o in options"
      :key="typeof o === 'string' ? o : o.value"
      :value="typeof o === 'string' ? o : o.value"
      :label="typeof o === 'string' ? o : o.label"
    />
  </ElSelect>
</template>
