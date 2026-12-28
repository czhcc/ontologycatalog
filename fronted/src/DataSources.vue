<script setup lang="ts">
import { ref, onMounted } from "vue";
import {
  ElButton,
  ElDialog,
  ElTag,
  ElEmpty,
  ElMessage,
  ElInput,
  ElInputNumber,
  ElSelect,
  ElOption,
  ElSwitch,
  ElIcon,
} from "element-plus";
import { Coin, Plus, Refresh, Connection, Lock } from "@element-plus/icons-vue";
import { request } from "./api";
import { discover, navigate, confirmAction, tables } from "./workspace";
import { sourceOf } from "./sources";
type Config = {
  code: string;
  name: string;
  driver: string;
  host: string;
  port: number;
  database: string;
  username: string;
  password?: string;
  schemas: string[];
  poolSize: number;
  enabled: boolean;
  revision: number;
};
type Status = {
  config: Config;
  managed: boolean;
  state: "ONLINE" | "OFFLINE" | "DISABLED";
  tables: number;
};
const api = "/api/data-sources";
const rows = ref<Status[]>([]),
  form = ref<Config>(),
  visible = ref(false),
  busy = ref(false),
  available = ref<string[]>([]),
  notice = ref(""),
  error = ref("");
const labels = { ONLINE: "已连接", OFFLINE: "连接异常", DISABLED: "已停用" };
async function load() {
  busy.value = true;
  try {
    rows.value = await request<Status[]>(api);
    await discover();
  } finally {
    busy.value = false;
  }
}
onMounted(load);
function edit(x?: Config) {
  available.value = [];
  notice.value = error.value = "";
  form.value = x
    ? { ...x, schemas: [...x.schemas], password: "" }
    : {
        code: "",
        name: "",
        driver: "POSTGRESQL",
        host: "",
        port: 5432,
        database: "",
        username: "",
        password: "",
        schemas: [],
        poolSize: 5,
        enabled: true,
        revision: 0,
      };
  visible.value = true;
}
async function submit(test = false) {
  const x = form.value!;
  busy.value = true;
  error.value = notice.value = "";
  try {
    if (test) {
      const result = await request<{ schemas: string[]; tables: number }>(
        api + "/test",
        "POST",
        x,
      );
      available.value = result.schemas;
      notice.value =
        "连接成功 · 可用 Schema " +
        result.schemas.length +
        " 个，已选范围内可读 " +
        result.tables +
        " 张表";
    } else {
      await request(
        x.revision ? api + "/" + x.code : api,
        x.revision ? "PUT" : "POST",
        x,
      );
      visible.value = false;
      form.value = undefined;
      await load();
      ElMessage.success("业务数据源已保存");
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function change(x: Config, remove = false) {
  if (
    (remove || x.enabled) &&
    !(await confirmAction(
      (remove ? "删除后不可恢复。" : "停用后相关对象与同步任务将不可用。") +
        "确认" +
        (remove ? "删除" : "停用") +
        "「" +
        x.name +
        "」？",
      remove ? "确认删除" : "停用",
    ))
  )
    return;
  busy.value = true;
  try {
    if (remove)
      await request(api + "/" + x.code + "?expected=" + x.revision, "DELETE");
    else
      await request(api + "/" + x.code, "PUT", { ...x, enabled: !x.enabled });
    await load();
  } finally {
    busy.value = false;
  }
}
function browse(code: string) {
  navigate(
    3,
    tables.value.find((t) => sourceOf(t) === code),
  );
}
</script>
<template>
  <Teleport defer to="#tools"
    ><ElButton :icon="Refresh" :disabled="busy" @click="load">刷新状态</ElButton
    ><ElButton type="primary" :icon="Plus" @click="edit()"
      >新增数据源</ElButton
    ></Teleport
  >
  <article>
    <div class="row">
      <h2>业务数据库</h2>
      <ElTag type="info">{{ rows.length }} 个连接</ElTag
      ><small class="push"
        ><ElIcon><Lock /></ElIcon> 仅读取已授权的业务表</small
      >
    </div>
    <p>
      每个连接独立设置 Schema
      范围和连接池。保存后即可在对象类型、关系类型和知识采集中使用。
    </p>
    <div v-if="rows.length" class="scroll">
      <table class="sources">
        <thead>
          <tr>
            <th>数据源 / 编码</th>
            <th>连接地址</th>
            <th>Schema</th>
            <th>状态</th>
            <th>可读表</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="{ config: x, managed, state, tables: n } in rows"
            :key="x.code"
          >
            <td>
              <div class="row">
                <ElIcon class="db"><Coin /></ElIcon>
                <div>
                  <strong>{{ x.name }}</strong
                  ><small>{{ x.code }}</small>
                </div>
              </div>
            </td>
            <td>
              {{ managed ? x.host + ":" + x.port : "由 oc.source 配置"
              }}<small>{{
                managed
                  ? x.database + " · 连接池 " + x.poolSize
                  : "PostgreSQL · 只读"
              }}</small>
            </td>
            <td>
              <ElTag v-for="s in x.schemas" :key="s" type="info">{{ s }}</ElTag>
            </td>
            <td>
              <ElTag
                :type="
                  state === 'ONLINE'
                    ? 'success'
                    : state === 'OFFLINE'
                      ? 'danger'
                      : 'info'
                "
                effect="light"
                >{{ labels[state] }}</ElTag
              >
            </td>
            <td>{{ n }}</td>
            <td>
              <ElButton
                link
                type="primary"
                :disabled="!n"
                @click="browse(x.code)"
                >查看源表</ElButton
              ><template v-if="managed"
                ><ElButton link type="primary" @click="edit(x)">编辑</ElButton
                ><ElButton link :disabled="busy" @click="change(x)">{{
                  x.enabled ? "停用" : "启用"
                }}</ElButton
                ><ElButton
                  link
                  type="danger"
                  :disabled="busy"
                  @click="change(x, true)"
                  >删除</ElButton
                ></template
              >
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <ElEmpty
      v-else
      :description="
        busy ? '正在检查连接…' : '尚未配置业务数据源，请新增 PostgreSQL 连接'
      "
    />
  </article>
  <ElDialog
    v-model="visible"
    width="650"
    :title="form?.revision ? '编辑业务数据源' : '新增业务数据源'"
    destroy-on-close
    :close-on-click-modal="false"
    @closed="form = undefined"
  >
    <div v-if="form" class="dbform" :inert="busy" @input="notice = error = ''">
      <label
        >名称<ElInput v-model.trim="form.name" placeholder="例如 薪酬中心"
      /></label>
      <label
        >唯一编码<ElInput
          v-model.trim="form.code"
          :disabled="!!form.revision"
          placeholder="例如 payroll，保存后不可更改"
      /></label>
      <label
        >主机<ElInput v-model.trim="form.host" placeholder="主机名或 IPv4 地址"
      /></label>
      <label
        >PostgreSQL 端口<ElInputNumber
          v-model="form.port"
          :min="1"
          :max="65535"
      /></label>
      <label
        >数据库<ElInput v-model.trim="form.database" placeholder="数据库名称"
      /></label>
      <label
        >连接池上限<ElInputNumber v-model="form.poolSize" :min="1" :max="32"
      /></label>
      <label
        >用户名<ElInput
          v-model.trim="form.username"
          placeholder="只读账号"
          autocomplete="off"
      /></label>
      <label
        >密码<ElInput
          v-model="form.password"
          type="password"
          autocomplete="new-password"
          :placeholder="form.revision ? '留空保留原密码' : '数据库密码'"
      /></label>
      <label class="wide"
        >允许访问的 Schema<ElSelect
          v-model="form.schemas"
          filterable
          multiple
          allow-create
          default-first-option
          placeholder="测试连接后选择，或输入名称并回车"
          @change="notice = ''"
          ><ElOption v-for="s in available" :key="s" :value="s" /></ElSelect
      ></label>
      <div class="wide row">
        <ElSwitch v-model="form.enabled" active-text="启用连接" /><small
          class="push"
          >PostgreSQL · 只读</small
        >
      </div>
      <div
        v-if="notice || error"
        class="wide"
        :style="{
          color: error ? 'var(--el-color-danger)' : 'var(--el-color-primary)',
        }"
      >
        {{ error || notice }}
      </div>
    </div>
    <template #footer
      ><div class="row">
        <ElButton :icon="Connection" :disabled="busy" @click="submit(true)"
          >测试连接</ElButton
        ><ElButton class="push" @click="visible = false" :disabled="busy"
          >取消</ElButton
        ><ElButton type="primary" :loading="busy" @click="submit()"
          >保存数据源</ElButton
        >
      </div></template
    >
  </ElDialog>
</template>
<style scoped>
.dbform {
  display: grid;
  gap: 16px 20px;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.dbform .wide {
  grid-column: 1/-1;
}
.dbform .el-input-number {
  width: 100%;
}
.sources td {
  padding: 20px 10px;
}
.sources small {
  display: block;
  margin-top: 4px;
}
.db {
  font-size: 22px;
  background: #e5f5f2;
  color: #08796d;
  padding: 9px;
  box-sizing: content-box;
  border-radius: 10px;
}
.sources td:last-child {
  white-space: nowrap;
}
</style>
