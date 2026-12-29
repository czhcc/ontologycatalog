<script setup lang="ts">
import { displayDomain } from "./model";
import { ref, onMounted } from "vue";
import {
  ElButton,
  ElTable,
  ElTableColumn,
  ElSelect,
  ElOption,
  ElMessage,
} from "element-plus";
import { model } from "./workspace";
import { request } from "./api";
import { root, roles } from "./governance";
interface Member {
  username: string;
  display_name: string;
  role_name: string;
  ceiling: number;
  level_no: number;
}
const items = ref<Member[]>([]);
const path = root + "/members/" + encodeURIComponent(model.value.domain);
async function reload() {
  items.value = await request<Member[]>(path);
}
async function save(item: Member) {
  await request(path, "PUT", { username: item.username, level: item.level_no });
  ElMessage.success("已更新领域权限");
  await reload();
}
onMounted(reload);
</script>
<template>
  <div class="gov">
    <section class="card6">
      <h3>{{ displayDomain(model) }} · 领域成员</h3>
      <p>只调整当前领域的知识权限。业务表与 MCP 工具由系统管理员另行授权。</p>
      <ElTable :data="items">
        <ElTableColumn prop="username" label="账号" />
        <ElTableColumn prop="display_name" label="姓名" />
        <ElTableColumn label="角色"
          ><template #default="{ row }">{{
            roles[row.role_name]
          }}</template></ElTableColumn
        >
        <ElTableColumn label="权限" width="180"
          ><template #default="{ row }"
            ><ElSelect v-model="row.level_no"
              ><ElOption
                v-for="(label, n) in ['无权限', '查看', '编辑', '审核']"
                :key="n"
                :value="n"
                :label="label"
                :disabled="n > row.ceiling" /></ElSelect></template
        ></ElTableColumn>
        <ElTableColumn width="120"
          ><template #default="{ row }"
            ><ElButton type="primary" link @click="save(row as Member)"
              >保存</ElButton
            ></template
          ></ElTableColumn
        >
      </ElTable>
    </section>
  </div>
</template>
