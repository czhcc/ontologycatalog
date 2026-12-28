<script setup lang="ts">
import { ref, onMounted } from "vue";
import { ElInput, ElButton, ElAlert } from "element-plus";
import { Lock, User, Right } from "@element-plus/icons-vue";
import { request } from "./api";
import { currentUser, type Profile } from "./workspace";
import App from "./App.vue";
const username = ref("admin"),
  password = ref(""),
  active = ref(""),
  loading = ref(true),
  error = ref("");
async function authenticate(restore = false) {
  loading.value = true;
  error.value = "";
  try {
    const result = await request<Profile>(
      "/api/session",
      restore ? "GET" : "POST",
      restore
        ? undefined
        : { username: username.value, password: password.value },
    );
    if (result.username) currentUser.value = result;
    active.value = result.username;
    password.value = "";
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    loading.value = false;
  }
}
onMounted(() => authenticate(true));
</script>
<template>
  <App v-if="active" :username="active" />
  <main v-else class="entrance">
    <section class="cover">
      <div class="logo">Ontology Catalog</div>
      <svg viewBox="0 0 580 320" aria-hidden="true">
        <g fill="none" stroke="#72d3c2" stroke-opacity=".5">
          <path
            d="M30 192L158 66 294 173 450 52 540 203 390 279 294 173 139 271 30 192M30 192L294 173 540 203M158 66L450 52M139 271L390 279"
          />
          <circle cx="294" cy="173" r="66" stroke-dasharray="3 5" />
          <circle cx="294" cy="173" r="88" stroke-opacity=".23" />
        </g>
        <g
          v-for="([x, y, r], i) in [
            [30, 192, 9],
            [158, 66, 18],
            [450, 52, 12],
            [540, 203, 8],
            [390, 279, 15],
            [139, 271, 10],
            [294, 173, 38],
          ]"
          :key="i"
        >
          <circle :cx="x" :cy="y" :r="r + 8" fill="#5bd9bc" opacity=".10" />
          <circle
            :cx="x"
            :cy="y"
            :r="r"
            :fill="i % 2 ? '#31657a' : '#0d847a'"
            stroke="#82ecd1"
            stroke-width="2"
          />
        </g>
        <path
          d="M294 151l19 11v22l-19 11-19-11v-22zM275 162l19 11 19-11M294 173v22"
          fill="none"
          stroke="white"
          stroke-width="2.5"
        />
      </svg>
      <h1>本体与知识工作台</h1>
      <p>数据映射　 /　 知识采集　 /　 统一检索</p>
    </section>
    <form @submit.prevent="authenticate(false)">
      <small>ONTOLOGY CATALOG</small>
      <h1>登录工作台</h1>
      <label
        >用户名<ElInput
          autocomplete="username"
          id="username"
          size="large"
          v-model.trim="username"
          :prefix-icon="User"
      /></label>
      <label
        >密码<ElInput
          autocomplete="current-password"
          id="password"
          size="large"
          v-model="password"
          type="password"
          show-password
          :prefix-icon="Lock"
          placeholder="请输入密码"
      /></label>
      <ElAlert v-if="error" type="error" :title="error" :closable="false" />
      <ElButton
        native-type="submit"
        type="primary"
        size="large"
        :icon="Right"
        :loading="loading"
        :disabled="!username || !password"
        >登录</ElButton
      >
    </form>
  </main>
</template>
<style scoped>
.entrance {
  min-height: 100dvh;
  display: grid;
  grid-template-columns: 1.12fr 1fr;
  background: white;
}
.cover {
  background: radial-gradient(ellipse at 60% 50%, #114e5b, #10283c 73%);
  color: white;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 10% 13%;
  position: relative;
}
.logo {
  position: absolute;
  top: 6%;
  font-weight: 650;
  font-size: 20px;
  color: #8ce5d3;
}
.cover svg {
  width: 100%;
  margin-bottom: 8%;
}
.cover h1 {
  font-size: 32px;
  letter-spacing: 2px;
}
.cover p {
  color: #b8d4db;
  letter-spacing: 1px;
}
form {
  align-self: center;
  justify-self: center;
  width: min(370px, 85%);
  display: grid;
  gap: 22px;
}
form small {
  letter-spacing: 3px;
  color: var(--teal);
  font-weight: bold;
}
form h1 {
  font-size: 28px;
  margin: -12px 0 10px;
}
label {
  display: grid;
  gap: 9px;
}
form .el-button {
  height: 44px;
}
@media (max-width: 760px) {
  .cover {
    display: none;
  }
  .entrance {
    display: grid;
    grid-template-columns: 1fr;
  }
}
</style>
