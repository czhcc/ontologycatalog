<script setup lang="ts">
import { onMounted, ref, shallowRef } from "vue";
import { ElButton, ElTag, ElAlert } from "element-plus";
import { Plus, Minus } from "@element-plus/icons-vue";
import { buildDomainGraph, type GraphNode } from "./domainGraph";
import { drawNetwork, labels } from "./network";
import { targets } from "./workspace";
import type { Result } from "./generation";
const props = defineProps<{ preview: Result["preview"] }>();
const scene = ref<SVGSVGElement>(),
  chosen = shallowRef<GraphNode>(),
  scale = ref(100);
let controls: ReturnType<typeof drawNetwork>;
onMounted(() => {
  if (!objects.length) return;
  const graph = buildDomainGraph(props.preview.model, [], targets.value);
  controls = drawNetwork(
    scene.value!,
    graph,
    graph.nodes.filter((n) => ["class", "external", "table"].includes(n.type)),
    (n) => (chosen.value = n),
    (s) => (scale.value = s),
  );
});
const { objects, links } = props.preview.model;
</script>
<template>
  <ElAlert
    v-for="s in preview.warnings"
    :key="s"
    type="warning"
    :title="s"
    :closable="false"
  />
  <div class="row">
    <ElTag>未发布预览</ElTag
    ><strong
      >{{ objects.length }} 个对象 ·
      {{ objects.reduce((sum, o) => sum + o.properties.length, 0) }} 个属性 ·
      {{ links.length }} 条关系</strong
    >
    <template v-if="objects.length"
      ><ElButton
        class="push"
        :icon="Minus"
        aria-label="缩小"
        @click="controls.zoom(0.8)"
      /><small>{{ scale }}%</small
      ><ElButton
        :icon="Plus"
        aria-label="放大"
        @click="controls.zoom(1.25)"
      /><ElButton @click="controls.fit()">适应画布</ElButton></template
    >
  </div>
  <p v-if="!objects.length">没有新增项，请返回确认表用途与映射。</p>
  <div v-else class="netShell">
    <div class="mapStage">
      <svg
        id="scene"
        ref="scene"
        tabindex="0"
        role="group"
        aria-label="生成预览图"
      />
    </div>
    <div class="inspector">
      <template v-if="chosen"
        ><div class="row">
          <ElTag>{{ labels[chosen.type] }}</ElTag>
          <h2>{{ chosen.name }}</h2>
        </div>
        <small v-for="s in chosen.data.sources" :key="s.table"
          >{{ chosen.data.key }} ← {{ s.table }}.{{ s.column }}</small
        >
        <small v-for="p in chosen.data.properties" :key="p.name"
          >{{ p.name }} ←
          {{ p.table ? p.table + "." + p.column : p.type }}</small
        >
        <small v-if="chosen.type === 'relationship'"
          >{{ chosen.data.from }} → {{ chosen.data.to }} ·
          {{ chosen.data.method }}</small
        ></template
      >
      <h3>增量差异 · {{ preview.changes.length }}</h3>
      <p v-if="!preview.changes.length">已有映射全部保留，没有新增项。</p>
      <div v-for="(c, i) in preview.changes" :key="i" class="delta">
        <b>＋ {{ c.kind }}　{{ c.name }}</b
        ><small>{{ c.source }}</small>
      </div>
    </div>
  </div>
</template>
