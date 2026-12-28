<script setup lang="ts">
import { ref, watch } from "vue";
import { ElDialog, ElButton, ElTag } from "element-plus";
import { api, stamp, type Origin } from "./knowledge";
import { request } from "./api";
const props = defineProps<{ id?: string }>();
const origins = ref<Origin[]>([]),
  visible = ref(false);
watch(
  () => props.id,
  async (id) => {
    origins.value = [];
    visible.value = false;
    if (id) {
      const results = await request<Origin[]>(api + "/origins/" + id);
      if (id === props.id) origins.value = results;
    }
  },
  { immediate: true },
);
</script>
<template>
  <ElButton v-if="origins.length" link type="primary" @click="visible = true"
    >晋升来源 ({{ origins.length }})</ElButton
  >
  <ElDialog
    v-model="visible"
    title="晋升时的来源快照"
    width="650px"
    append-to-body
  >
    <section v-for="o in origins" :key="o.created">
      <ElTag>草稿 v{{ o.revision }}</ElTag
      >　{{ o.snapshot.source }} · {{ stamp(o.created) }}
      <h3>{{ o.snapshot.title }}</h3>
      <small>{{ o.snapshot.externalId }}</small>
      <p style="white-space: pre-wrap; overflow-wrap: anywhere">
        {{ o.snapshot.body }}
      </p>
      <a
        v-if="o.snapshot.url"
        :href="o.snapshot.url"
        rel="noopener noreferrer"
        target="_blank"
        >打开原始文档</a
      >
    </section>
  </ElDialog>
</template>
