<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from "vue";
import { ElButton, ElIcon, ElTag, ElCheckbox, ElMessage } from "element-plus";
import {
  Plus,
  Minus,
  FullScreen,
  Download,
  Switch,
} from "@element-plus/icons-vue";
import {
  buildDomainGraph,
  endpointName,
  neighborhood,
  type GraphNode,
  type NodeData,
  type GraphData,
} from "./domainGraph";
import { drawNetwork, labels, colors, edgeText, relationNode } from "./network";
import {
  directionName,
  methods,
  type Snapshot,
  type Link,
  type Target,
  type Asset,
  type Edition,
} from "./model";
import { api, type Results } from "./knowledge";
import { request } from "./api";
import {
  currentUser,
  isAdmin,
  base,
  model,
  navigate,
  withDomainNames,
} from "./workspace";
const graph = shallowRef<GraphData>(),
  focus = shallowRef<GraphNode>(),
  chosen = shallowRef<GraphNode>();
const objects = computed(
  () => graph.value?.nodes.filter((n) => n.type === "class") ?? [],
);
function mappingName(link: NodeData) {
  if (link.method === "FOREIGN_KEY") {
    const source = objects.value.find((o) => o.ref === link.from);
    const property = source?.data.properties?.find(
      (p) => p.name === link.foreignProperty,
    );
    return [
      source?.name || link.from,
      property?.label || link.foreignProperty,
    ].join(" · ");
  }
  return link.table || endpointName(graph.value, link.backing) || "未绑定";
}
const neighbors = computed(() =>
  focus.value && graph.value
    ? neighborhood(graph.value, focus.value).neighbors
    : [],
);
const scene = ref<SVGSVGElement>(),
  scale = ref(100);
const show = ref({
  table: true,
  property: false,
  domain: false,
  knowledge: true,
  snippet: false,
});
const visible = computed(() => {
  if (!graph.value) return [];
  const items = graph.value.nodes.filter(
    (n) =>
      n.type === "class" ||
      (n.type === "table" ||
      n.type === "property" ||
      n.type === "domain" ||
      n.type === "snippet"
        ? show.value[n.type]
        : show.value.knowledge),
  );
  return items.length ? items : [graph.value.nodes[0]];
});
const legend = computed(() =>
  Array.from(new Set(visible.value.map((n) => n.type))),
);
const incidents = computed(() => {
  const id = chosen.value?.id;
  return graph.value?.edges
    .filter(
      (e) =>
        (e.from === id || e.to === id) &&
        ["relationship", "semantic", "endpoint"].includes(e.type),
    )
    .flatMap((e) => {
      const peer = graph.value?.nodes.find(
        (n) => n.id === (e.from === id ? e.to : e.from),
      );
      return peer
        ? [
            {
              label: edgeText(e) + (e.from === id ? " → " : " ← ") + peer.name,
              target: e.relationship ? relationNode(e.relationship) : peer,
            },
          ]
        : [];
    });
});
let controls: ReturnType<typeof drawNetwork> | undefined;
watch(
  [scene, visible],
  () => {
    if (scene.value && graph.value)
      controls = drawNetwork(
        scene.value,
        graph.value,
        visible.value,
        (n) => (chosen.value = n),
        (v) => (scale.value = v),
      );
  },
  { flush: "post" },
);
onMounted(async () => {
  const [snapshot, pages, targets, assets] = await Promise.all([
    request<Snapshot>(base.value + "?live=true"),
    request<Edition[]>(base.value + "/pages?live=true"),
    request<Target[]>("/api/targets"),
    request<Asset[]>("/api/assets").catch(() => []),
  ]);
  graph.value = buildDomainGraph(
    snapshot.model,
    pages,
    withDomainNames(targets),
    assets,
  );
});
let loaded = false;
watch(
  () => show.value.snippet,
  async (enabled) => {
    if (!enabled || loaded || !graph.value) return;
    const data = await request<Results>(
      api +
        "/search?type=SNIPPET&limit=100&domain=" +
        encodeURIComponent(model.value.domain),
    );
    if (loaded) return;
    const g = graph.value;
    for (const s of data.items) {
      const id = "snippet:" + s.id;
      g.nodes.push({
        id,
        type: "snippet",
        ref: s.externalId,
        name: s.title,
        degree: s.tables.length,
        data: { id: s.id, description: s.source, notes: { body: s.body } },
      });
      for (const table of s.tables) {
        const t = g.nodes.find((n) => n.type === "table" && n.ref === table);
        if (t)
          g.edges.push({
            from: id,
            to: t.id,
            type: "mapping",
            label: "知识来源",
          });
      }
    }
    loaded = true;
    graph.value = { ...g };
    if (!data.total) ElMessage.info("当前领域没有关联片段");
    if (data.total > 100) ElMessage.info("仅展示最近 100 条片段");
  },
);
function edit(n: GraphNode) {
  if (n.type === "snippet") return navigate(9, "id:" + n.data.id);
  if (n.type === "article") return navigate(6, n.data.id);
  if (n.type === "table") return navigate(3, n.ref);
  const target =
    n.type === "relationship"
      ? model.value.links.find((l) => l.id === n.data.id)
      : model.value.objects.find(
          (o) =>
            o.id === n.data.id || o.properties.some((p) => p.id === n.data.id),
        );
  if (!target) return ElMessage.warning("编辑版本中没有此定义");
  navigate(n.type === "relationship" ? 1 : 0, target.id);
}
function cardinality(l: Link, reverse: boolean) {
  const cards: Record<string, string> = {
    MANY_TO_ONE: "N : 1",
    ONE_TO_MANY: "1 : N",
    ONE_TO_ONE: "1 : 1",
    MANY_TO_MANY: "N : M",
  };
  return reverse && l.cardinality === "MANY_TO_ONE"
    ? "1 : N"
    : reverse && l.cardinality === "ONE_TO_MANY"
      ? "N : 1"
      : cards[l.cardinality] || "未指定";
}
</script>
<template>
  <Teleport defer to="#tools">
    <ElButton
      v-if="objects.length"
      :icon="Switch"
      @click="focus = focus ? undefined : objects[0]"
      >{{ focus ? "全域视图" : "对象视角" }}</ElButton
    >
    <ElButton v-if="isAdmin" :icon="Plus" @click="navigate(1, '+')"
      >新增关系</ElButton
    >
    <a
      v-if="isAdmin || currentUser.domains[model.domain] === 4"
      class="export"
      :href="base + '/export.ttl'"
      download
      ><ElIcon><Download /></ElIcon>导出本体 (.ttl)</a
    >
  </Teleport>
  <article v-if="graph" class="graph">
    <template v-if="!focus">
      <div class="row map-tools">
        <ElCheckbox v-model="show.table">业务表</ElCheckbox
        ><ElCheckbox v-model="show.property">属性</ElCheckbox
        ><ElCheckbox v-model="show.domain">领域归属</ElCheckbox
        ><ElCheckbox v-model="show.knowledge">知识与引用</ElCheckbox
        ><ElCheckbox v-model="show.snippet">片段</ElCheckbox>
        <ElButton
          class="push"
          :icon="Minus"
          aria-label="缩小"
          @click="controls?.zoom(0.8)"
        /><small>{{ scale }}%</small
        ><ElButton
          :icon="Plus"
          aria-label="放大"
          @click="controls?.zoom(1.25)"
        /><ElButton :icon="FullScreen" @click="controls?.fit()"
          >适应画布</ElButton
        >
      </div>
      <div class="netShell">
        <div class="mapStage">
          <svg
            ref="scene"
            id="scene"
            tabindex="0"
            role="group"
            aria-label="领域全图，方向键平移，加减号缩放，0 复位"
          />
          <div class="mapLegend">
            <span v-for="t in legend" :key="t" :style="{ color: colors[t] }"
              >● {{ labels[t] }}</span
            >
          </div>
        </div>
        <section v-if="chosen" class="inspector">
          <div class="row">
            <ElTag>{{ labels[chosen.type] }}</ElTag>
            <h2>{{ chosen.name }}</h2>
          </div>
          <code>{{ chosen.data.name || chosen.ref }}</code>
          <p v-if="chosen.data.notes?.description || chosen.data.description">
            {{ chosen.data.notes?.description || chosen.data.description }}
          </p>
          <small>{{ chosen.data.notes?.synonyms?.join(" · ") }}</small>
          <p v-if="chosen.data.notes?.body">{{ chosen.data.notes.body }}</p>
          <small class="identity">{{ chosen.data.id }}</small>
          <template v-if="chosen.type === 'relationship'"
            ><p>
              {{ endpointName(graph, chosen.data.from) }} →
              {{ endpointName(graph, chosen.data.to) }}
            </p>
            <small>{{
              [
                chosen.data.cardinality,
                chosen.data.method && methods[chosen.data.method],
                mappingName(chosen.data),
              ]
                .filter(Boolean)
                .join(" · ")
            }}</small></template
          >
          <template v-if="chosen.type === 'class'"
            ><h3>属性与来源</h3>
            <small v-for="s in chosen.data.sources" :key="s.table"
              >{{ chosen.data.key }} ← {{ s.table }}.{{ s.column }}</small
            >
            <small v-for="p in chosen.data.properties" :key="p.name"
              >{{ p.label }} ·
              {{ p.table ? p.table + "." + p.column : p.type }}</small
            ></template
          >
          <ElButton
            v-if="
              [
                'class',
                'property',
                'relationship',
                'table',
                'article',
                'snippet',
              ].includes(chosen.type)
            "
            type="primary"
            plain
            v-show="isAdmin"
            @click="edit(chosen)"
            >{{
              chosen.type === "table"
                ? "查看资产"
                : chosen.type === "snippet"
                  ? "查看知识片段"
                  : chosen.type === "article"
                    ? "查看知识页"
                    : "编辑" + labels[chosen.type]
            }}</ElButton
          >
          <h3 v-if="incidents?.length">关联</h3>
          <button
            class="inspect-link"
            v-for="item in incidents"
            :key="item.label"
            @click="chosen = item.target"
          >
            {{ item.label }}
          </button>
        </section>
      </div>
    </template>
    <template v-else>
      <div class="row">
        <ElButton
          v-for="o in objects"
          :key="o.id"
          :type="o === focus ? 'primary' : 'default'"
          @click="focus = o"
          >{{ o.name }}</ElButton
        >
        <small class="push"
          >{{ objects.length }} 个对象类型　{{
            graph.edges.filter((e) => e.relationship).length
          }}
          种关系　{{
            graph.nodes.filter((n) => n.type === "table").length
          }}
          张业务表</small
        >
      </div>
      <div class="canvas">
        <div class="focus">
          <div class="focus-title">{{ focus.name }}　{{ focus.ref }}</div>
          <div class="prop" v-for="s in focus.data.sources" :key="s.table">
            <span
              >主键<small>{{ focus.data.key }}</small></span
            ><code>{{ s.table }}.{{ s.column }}</code>
          </div>
          <div class="prop" v-for="p in focus.data.properties" :key="p.name">
            <span
              >{{ p.label }}<small>{{ p.name }}</small></span
            ><code>{{ p.table ? p.table + "." + p.column : "逻辑属性" }}</code>
          </div>
        </div>
        <div class="routes">
          <div
            v-for="{ peer, link, reverse } in neighbors"
            :key="link.name"
            class="route"
            :class="{ reverse }"
          >
            <div class="rail">
              <span class="edge"
                ><b
                  >{{ directionName(link, reverse) }}
                  <em>{{ cardinality(link, reverse) }}</em></b
                >
                <code>{{ reverse ? link.inverse : link.name }}</code><small
                  >{{ methods[link.method] }} · {{ mappingName(link) }}</small
                ></span
              >
            </div>
            <button
              class="peer"
              :disabled="peer.type === 'external'"
              @click="focus = peer"
            >
              <b>{{ peer.name }}</b> <code>{{ peer.ref }}</code><small>{{
                peer.data.sources?.map((s) => s.table).join(" · ")
              }}</small>
            </button>
          </div>
          <p v-if="!neighbors.length">此对象暂无关联。</p>
        </div>
      </div>
      <small
        >箭头表示定义方向，关系编码从当前对象出发。点击右侧对象可继续探索。</small
      >
    </template>
  </article>
</template>
