<script setup lang="ts">
import { ref, onMounted, computed } from "vue";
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
  databaseType: string;
  jdbcUrl: string;
  driverClassName: string;
  username: string;
  password?: string;
  schemas: string[];
  poolSize: number;
  enabled: boolean;
  revision: number;
};
type Driver = {
  databaseType: string;
  label: string;
  driverClassName: string;
  template: string;
  installed: boolean;
};
type Status = {
  config: Config;
  managed: boolean;
  state: "ONLINE" | "OFFLINE" | "DISABLED";
  tables: number;
};
const api = "/api/data-sources";
const drivers = ref<Driver[]>([]);
function profile(id?: string) {
  return drivers.value.find((d) => d.databaseType === id);
}
const selected = computed(() => profile(form.value?.databaseType));
function clearScope() {
  available.value = [];
  if (form.value) form.value.schemas = [];
  notice.value = error.value = "";
}
function selectType(id: string) {
  const driver = profile(id),
    x = form.value;
  if (!driver || !x) return;
  x.driverClassName = driver.driverClassName;
  x.jdbcUrl = driver.template;
  x.enabled = driver.installed;
  x.password = "";
  clearScope();
}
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
    const [types, connections] = await Promise.all([
      request<Driver[]>(api + "/types"),
      request<Status[]>(api),
    ]);
    drivers.value = types;
    rows.value = connections;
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
        databaseType: "",
        jdbcUrl: "",
        driverClassName: "",
        username: "",
        password: "",
        schemas: [],
        poolSize: 5,
        enabled: true,
        revision: 0,
      };
  if (!x && drivers.value[0]) {
    form.value.databaseType = drivers.value[0].databaseType;
    selectType(form.value.databaseType);
  }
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
        "连接成功 · 可用范围 " +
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
    ><ElButton
      type="primary"
      :icon="Plus"
      @click="edit()"
      :disabled="busy || !drivers.length"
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
      按数据库类型选择 JDBC
      驱动，配置连接地址、访问范围和连接池。业务表可用于本体建模和知识采集。
    </p>
    <div v-if="rows.length" class="scroll">
      <table class="sources">
        <thead>
          <tr>
            <th>数据源 / 编码</th>
            <th width="13%">数据库类型</th>
            <th width="25%">JDBC URL</th>
            <th width="10%">访问范围</th>
            <th width="9%">状态</th>
            <th width="7%">可读表</th>
            <th width="235">操作</th>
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
              {{ profile(x.databaseType)?.label || x.databaseType
              }}<small>连接池 {{ x.poolSize }} · 只读</small>
            </td>
            <td class="jdbc-url" :title="x.jdbcUrl">
              {{ managed ? x.jdbcUrl : "由 oc.source 配置" }}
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
        busy ? '正在检查连接…' : '尚未配置业务数据源，请新增 JDBC 连接'
      "
    />
  </article>
  <ElDialog
    v-model="visible"
    width="min(720px, 94vw)"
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
        >数据库类型
        <ElSelect
          v-model="form.databaseType"
          aria-label="数据库类型"
          :disabled="!!form.revision"
          @change="selectType"
          placeholder="选择数据库类型"
          filterable
        >
          <ElOption
            v-for="d in drivers"
            :key="d.databaseType"
            :value="d.databaseType"
            :label="d.label"
            ><span>{{ d.label }}</span
            ><small style="float: right">{{
              d.installed ? "已安装" : "未安装驱动"
            }}</small></ElOption
          >
        </ElSelect></label
      >
      <label
        >JDBC 驱动类<ElInput
          v-model="form.driverClassName"
          readonly
          aria-label="JDBC 驱动类"
      /></label>
      <small class="wide unavailable" v-if="!selected?.installed"
        >服务端未安装此驱动。可以先保存停用的连接，安装驱动并重启后再测试、启用。</small
      >
      <label class="wide"
        >JDBC URL<ElInput
          v-model.trim="form.jdbcUrl"
          :placeholder="selected?.template || 'jdbc:…'"
          aria-label="JDBC URL"
          @input="clearScope"
          autocomplete="off"
      /></label>
      <label
        >用户名<ElInput
          v-model.trim="form.username"
          @input="clearScope"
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
        >允许访问的 Schema / Catalog<ElSelect
          v-model="form.schemas"
          filterable
          multiple
          allow-create
          default-first-option
          placeholder="测试连接后选择，或输入名称并回车"
          @change="notice = ''"
          ><ElOption v-for="s in available" :key="s" :value="s" /></ElSelect
      ></label>
      <label
        >连接池上限<ElInputNumber v-model="form.poolSize" :min="1" :max="32"
      /></label>
      <div class="row" style="align-self: end">
        <ElSwitch
          v-model="form.enabled"
          :disabled="!selected?.installed && !form.enabled"
          active-text="启用连接"
        /><small class="push">只读访问</small>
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
        <ElButton
          :icon="Connection"
          :disabled="busy || !selected?.installed"
          @click="submit(true)"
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
.scroll .sources {
  min-width: 1020px;
}
.jdbc-url {
  overflow-wrap: anywhere;
  font-size: 13px;
  color: #415971;
}
.unavailable {
  color: #9d5500;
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
@media (max-width: 640px) {
  .dbform {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
