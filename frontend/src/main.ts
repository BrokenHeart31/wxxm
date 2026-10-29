import { createApp } from "vue";
import { createPinia } from "pinia";
import App from "./App.vue";
import { router } from "./router";
import { useAuthStore } from "./stores/auth";
import { permission } from "./directives/permission";
import "./styles/tokens.css";
import "./styles/base.css";

const app = createApp(App);
const pinia = createPinia();
app.use(pinia);
app.use(router);
app.directive("permission", permission);

// 令牌续期失败（client 派发）：清会话并跳登录，避免页面停在"假登录"状态。
window.addEventListener("wxxm:session-expired", () => {
  const auth = useAuthStore(pinia);
  auth.clear();
  if (router.currentRoute.value.name !== "login") {
    void router.replace({ name: "login", query: { redirect: router.currentRoute.value.fullPath } });
  }
});

app.mount("#app");
