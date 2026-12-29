<script setup lang="ts">
import { caption } from "./model";
import { ref, onMounted, computed } from "vue";
import {
  ElInput,
  ElButton,
  ElTable,
  ElTableColumn,
  ElSelect,
  ElOption,
  ElDialog,
  ElTag,
  ElCheckbox,
  ElCheckboxGroup,
  ElInputNumber,
  ElSwitch,
  ElMessage,
  ElAlert,
  ElEmpty,
} from "element-plus";
import {
  Plus,
  Refresh,
  Key,
  User as AccountIcon,
  Check,
} from "@element-plus/icons-vue";
import {
  tab,
  domains,
  tables,
  currentUser,
  isAdmin,
  confirmAction,
  navigate,
  selection,
} from "./workspace";
import { roles, root, labels, users, type User } from "./governance";
import { request } from "./api";
import { stamp } from "./knowledge";
type Row = {
  id: string;
  actor: string;
  name: string;
  username: string;
  created_at: string;
  expires_at: string;
  revoked: boolean;
  duration_ms: number;
  operation: string;
  tool: string;
  question: string;
  query_text: string;
  outcome: string;
  details: string;
};
const people = ref<User[]>([]),
  rows = ref<Row[]>([]),
  q = ref(""),
  edit = ref(false),
  existing = ref(false),
  details = ref(""),
  key = ref(""),
  identity = ref(currentUser.value.username),
  title = ref(""),
  days = ref(30),
  old = ref(""),
  password = ref("");
const actor = computed(() =>
  people.value.find((p) => p.username === identity.value),
);
const editable = computed(() => people.value.filter((p) => p.role !== "ADMIN"));
const draft = ref<User>({
  username: "",
  display_name: "",
  role: "VIEWER",
  enabled: true,
});
const grants = ref<{
  domains: Record<string, number>;
  assets: string[];
  tools: string[];
}>({ domains: {}, assets: [], tools: [] });
import { sourceOptions, sourceOf } from "./sources";
const schemas = computed(() => [
  ...new Set(tables.value.map((t) => t.split(".")[0])),
]);
const logs: Record<number, string> = {
  14: "feedback",
  17: "calls",
  21: "audit",
};
const visible = computed(() =>
  rows.value.filter((r) =>
    JSON.stringify(r).toLowerCase().includes(q.value.toLowerCase()),
  ),
);
async function refresh() {
  if ([18, 19, 20].includes(tab.value) && isAdmin.value)
    people.value = await users();
  if (tab.value === 19) {
    identity.value = selection.value || editable.value[0]?.username || "";
    await load();
  }
  if (logs[tab.value] || tab.value === 20)
    rows.value = await request<Row[]>(
      root + (tab.value === 20 ? "/tokens" : "/logs/" + logs[tab.value]),
    );
}
let serial = 0;
async function load() {
  const n = ++serial;
  if (!identity.value) return;
  const data = await request<typeof grants.value>(
    root + "/grants/" + encodeURIComponent(identity.value),
  );
  if (n === serial) grants.value = data;
}
async function authorize() {
  const state = grants.value;
  await request(root + "/grants/" + encodeURIComponent(identity.value), "PUT", {
    ...state,
    domains: Object.fromEntries(
      Object.entries(state.domains).filter(([, n]) => n > 0),
    ),
  });
  ElMessage.success("授权已保存，下一次请求生效");
}
function open(u?: User) {
  existing.value = !!u;
  draft.value = u
    ? { ...u }
    : { username: "", display_name: "", role: "VIEWER", enabled: true };
  password.value = "";
  title.value = "";
  key.value = "";
  edit.value = true;
}
async function save() {
  if (tab.value === 20) {
    const r = await request<{ token: string }>(root + "/tokens", "POST", {
      username: identity.value,
      name: title.value,
      days: days.value,
    });
    key.value = r.token;
  } else {
    const u = draft.value;
    if (
      existing.value &&
      !(await confirmAction(
        "修改账号后，该用户的会话和 Token 将失效。",
        "保存修改",
      ))
    )
      return;
    await request(root + "/users", "POST", {
      username: u.username,
      displayName: u.display_name,
      role: u.role,
      enabled: u.enabled,
      password: password.value,
    });
    password.value = "";
    edit.value = false;
    ElMessage.success("用户已保存");
  }
  await refresh();
}
async function revoke(id: string) {
  if (await confirmAction("撤销后该 Token 将立即失效。", "撤销 Token")) {
    await request(root + "/tokens/" + id, "DELETE");
    await refresh();
  }
}
async function change() {
  await request(root + "/password", "POST", {
    current: old.value,
    password: password.value,
  });
  location.reload();
}
onMounted(refresh);
</script>
<template>
  <div class="gov">
    <Teleport defer to="#tools"
      ><ElButton v-if="tab !== 22" :icon="Refresh" @click="refresh"
        >刷新</ElButton
      >
      <ElButton
        v-if="tab === 18 || tab === 20"
        :icon="Plus"
        type="primary"
        @click="open()"
        >{{ tab === 18 ? "新增用户" : "生成 Token" }}</ElButton
      ></Teleport
    >
    <section v-if="tab === 18" class="card6">
      <div class="row">
        <h3>系统账号 · {{ people.length }}</h3>
        <ElInput
          class="push short"
          v-model="q"
          placeholder="搜索账号或姓名"
          clearable
        />
      </div>
      <ElTable
        :data="people.filter((p) => (p.username + p.display_name).includes(q))"
      >
        <ElTableColumn label="账号" min-width="160"
          ><template #default="{ row: r }"
            ><b>{{ r.display_name }}</b
            ><small>{{ r.username }}</small></template
          ></ElTableColumn
        >
        <ElTableColumn label="角色" min-width="110"
          ><template #default="{ row: r }">{{
            roles[r.role]
          }}</template></ElTableColumn
        >
        <ElTableColumn label="状态" width="85"
          ><template #default="{ row: r }"
            ><ElTag :type="r.enabled ? 'success' : 'info'">{{
              r.enabled ? "正常" : "停用"
            }}</ElTag></template
          ></ElTableColumn
        >
        <ElTableColumn label="上次登录" min-width="168"
          ><template #default="{ row: r }">{{
            stamp(r.last_login) || "—"
          }}</template></ElTableColumn
        >
        <ElTableColumn label="操作" min-width="150"
          ><template #default="{ row: r }"
            ><ElButton
              link
              type="primary"
              :disabled="r.username === currentUser.username"
              @click="open(r as User)"
              >编辑</ElButton
            ><ElButton
              v-if="r.role !== 'ADMIN'"
              link
              type="primary"
              @click="navigate(19, r.username)"
              >配置权限</ElButton
            ></template
          ></ElTableColumn
        >
      </ElTable>
    </section>
    <template v-else-if="tab === 19">
      <ElEmpty
        v-if="!editable.length"
        description="先创建非管理员账号，再分配权限"
        ><ElButton @click="navigate(18)">用户管理</ElButton></ElEmpty
      >
      <template v-else>
        <section class="card6 row">
          <ElSelect
            class="short"
            aria-label="授权账号"
            v-model="identity"
            @change="load"
            ><ElOption
              v-for="u in editable"
              :key="u.username"
              :value="u.username"
              :label="u.display_name + ' · ' + u.username"
          /></ElSelect>
          <ElTag v-if="actor">{{ roles[actor.role] }}</ElTag><span
            >角色决定授权上限，未授权默认不可访问。</span
          >
          <ElButton type="primary" class="push" :icon="Check" @click="authorize"
            >保存权限</ElButton
          >
        </section>
        <div class="two6">
          <div>
            <section class="card6">
              <h3>领域权限</h3>
              <div v-for="d in domains" :key="d.domain" class="row line6">
                <b>{{ caption(d.subtitle, d.domain) }}</b><ElSelect
                  class="push"
                  style="width: 130px"
                  v-model="grants.domains[d.domain]"
                  placeholder="无权限"
                  ><ElOption
                    v-for="(l, i) in ['无权限', '查看', '编辑', '审核', '管理']"
                    :key="i"
                    :value="i"
                    :label="l"
                    :disabled="
                      i >
                      ((
                        {
                          DOMAIN_MANAGER: 4,
                          CURATOR: 3,
                          EDITOR: 2,
                          AGENT: 2,
                        } as Record<string, number>
                      )[actor?.role || ''] || 1)
                    "
                /></ElSelect>
              </div>
            </section>
            <section class="card6">
              <h3>数据资产</h3>
              <p>
                可授权整个业务库、Schema
                或单张表。对象查询需要全部来源表的权限。
              </p>
              <ElCheckboxGroup v-model="grants.assets"
                ><div class="checks6">
                  <ElCheckbox
                    v-for="s in sourceOptions(tables)"
                    :key="s.value"
                    :value="s.value + ':*'"
                    >{{ s.label }} · 全库</ElCheckbox
                  >
                </div>
                <div v-for="schema in schemas" :key="schema">
                  <ElCheckbox
                    :value="schema"
                    :disabled="grants.assets.includes(sourceOf(schema) + ':*')"
                    ><b>{{ schema }} · 全部表</b></ElCheckbox
                  >
                  <div class="checks6">
                    <ElCheckbox
                      v-for="t in tables.filter((x) =>
                        x.startsWith(schema + '.'),
                      )"
                      :key="t"
                      :value="t"
                      :disabled="
                        grants.assets.includes(schema) ||
                        grants.assets.includes(sourceOf(t) + ':*')
                      "
                      >{{ t }}</ElCheckbox
                    >
                  </div>
                </div></ElCheckboxGroup
              >
            </section>
          </div>
          <section class="card6">
            <div class="row">
              <h3>MCP 工具授权</h3>
              <ElTag class="push">{{ grants.tools.length }} / 9</ElTag>
            </div>
            <ElCheckboxGroup v-model="grants.tools"
              ><div class="line6" v-for="(l, k) in labels" :key="k">
                <ElCheckbox :value="k"
                  ><b>{{ l }}</b
                  ><small>{{ k }}</small></ElCheckbox
                >
              </div></ElCheckboxGroup
            >
          </section>
        </div></template
      ></template
    >
    <section
      v-else-if="tab === 22"
      class="card6 form6"
      style="max-width: 520px"
    >
      <h3>修改 {{ currentUser.username }} 的密码</h3>
      <p>修改后需要重新登录，现有 Token 将失效。</p>
      <label>当前密码<ElInput type="password" v-model="old" /></label
      ><label
        >新密码<ElInput
          type="password"
          v-model="password"
          placeholder="至少 8 位"
          show-password /></label
      ><ElButton type="primary" :icon="Key" @click="change"
        >修改并重新登录</ElButton
      >
    </section>
    <section v-else class="card6">
      <div class="row">
        <h3>{{ tab === 20 ? "MCP 访问凭证" : "最近 200 条记录" }}</h3>
        <ElInput
          v-model="q"
          placeholder="按用户、工具或内容筛选"
          clearable
          class="short push"
        />
      </div>
      <ElTable :data="visible">
        <ElTableColumn
          :label="tab === 20 ? '所属账号' : '调用者'"
          :prop="tab === 20 ? 'username' : 'actor'"
          width="142"
        />
        <ElTableColumn
          v-if="tab === 20"
          label="名称"
          prop="name"
          min-width="160"
        />
        <ElTableColumn v-else-if="tab === 17" label="工具名称" min-width="245"
          ><template #default="{ row: r }"
            ><b>{{ labels[r.tool] || "未知工具" }}</b
            ><small>{{ r.tool }}</small></template
          ></ElTableColumn
        >
        <ElTableColumn
          v-else-if="tab === 14"
          label="用户问题 / 关键词"
          min-width="230"
          ><template #default="{ row: r }"
            ><b>{{ r.question }}</b
            ><small>{{ r.query_text }}</small></template
          ></ElTableColumn
        >
        <ElTableColumn v-else label="操作" min-width="280" prop="operation" />
        <ElTableColumn v-if="tab === 17" label="耗时" width="96"
          ><template #default="{ row: r }"
            >{{ r.duration_ms }} ms</template
          ></ElTableColumn
        >
        <ElTableColumn label="时间" min-width="165"
          ><template #default="{ row: r }">{{
            stamp(r.created_at)
          }}</template></ElTableColumn
        >
        <template v-if="tab === 20"
          ><ElTableColumn label="有效期至" min-width="165"
            ><template #default="{ row: r }">{{
              stamp(r.expires_at)
            }}</template></ElTableColumn
          >
          <ElTableColumn label="状态" width="96"
            ><template #default="{ row: r }"
              ><ElTag
                v-if="r.revoked || Date.parse(r.expires_at) <= Date.now()"
                type="info"
                >{{ r.revoked ? "已撤销" : "已过期" }}</ElTag
              ><ElButton v-else link type="danger" @click="revoke(r.id)"
                >撤销</ElButton
              ></template
            ></ElTableColumn
          ></template
        >
        <ElTableColumn v-else label="结果" width="140"
          ><template #default="{ row: r }"
            ><ElTag
              :type="/^(OK|2|ANSWERED)/.test(r.outcome) ? 'success' : 'warning'"
              >{{ r.outcome }}</ElTag
            ></template
          ></ElTableColumn
        >
        <ElTableColumn v-if="tab === 14" width="94"
          ><template #default="{ row: r }"
            ><ElButton
              type="primary"
              link
              @click="details = JSON.stringify(JSON.parse(r.details), null, 2)"
              >查看反馈</ElButton
            ></template
          ></ElTableColumn
        >
      </ElTable>
    </section>
    <ElDialog
      v-model="edit"
      :title="tab === 20 ? '生成 Token' : existing ? '编辑用户' : '新增用户'"
      width="470px"
      @closed="
        key = '';
        password = '';
      "
    >
      <div class="form6">
        <template v-if="tab === 20">
          <template v-if="key"
            ><ElAlert
              title="仅显示一次，请立即复制到安全位置。"
              :closable="false"
              type="warning" /><ElInput
              readonly
              type="textarea"
              :model-value="key"
              :rows="3"
          /></template>
          <template v-else>
            <label v-if="isAdmin"
              >所属账号<ElSelect v-model="identity"
                ><ElOption
                  v-for="u in people.filter((i) => i.enabled)"
                  :key="u.username"
                  :value="u.username"
                  :label="u.username" /></ElSelect
            ></label>
            <label
              >用途<ElInput
                v-model="title"
                placeholder="例如：人事知识助手" /></label
            ><label
              >有效天数 <ElInputNumber v-model="days" :min="1" :max="365"
            /></label> </template
        ></template>
        <template v-else>
          <label
            >账号<ElInput
              :disabled="existing"
              v-model="draft.username"
              :prefix-icon="AccountIcon"
              placeholder="登录账号"
          /></label>
          <label
            >姓名<ElInput
              v-model="draft.display_name"
              placeholder="用户或服务名称"
          /></label>
          <label
            >角色<ElSelect v-model="draft.role"
              ><ElOption
                v-for="(r, k) in roles"
                :key="k"
                :value="k"
                :label="r" /></ElSelect
          ></label>
          <label
            >{{ existing ? "重置密码" : "初始密码"
            }}<ElInput
              v-model="password"
              type="password"
              :placeholder="existing ? '留空则保持不变' : '至少 8 位'"
              show-password
          /></label>
          <label>启用账号 <ElSwitch v-model="draft.enabled" /></label
        ></template>
      </div>
      <template #footer
        ><ElButton @click="edit = false">{{ key ? "已保存" : "取消" }}</ElButton
        ><ElButton v-if="!key" type="primary" @click="save">{{
          tab === 20 ? "生成" : "保存用户"
        }}</ElButton></template
      ></ElDialog
    >
    <ElDialog :model-value="!!details" title="反馈详情" @close="details = ''">
      <pre class="json6">{{ details }}</pre>
    </ElDialog>
  </div>
</template>
