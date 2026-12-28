import { createApp } from "vue";
import { ElMessage } from "element-plus";
import "element-plus/dist/index.css";
import "./style.css";
import App from "./Session.vue";
const app = createApp(App);
app.config.errorHandler = (error) => {
  ElMessage.error(error instanceof Error ? error.message : String(error));
  console.error(error);
};
app.mount("#app");
