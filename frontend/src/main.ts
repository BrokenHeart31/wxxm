import { createApp } from "vue";
import { createPinia } from "pinia";
import App from "./App.vue";
import { router } from "./router";
import { useAuthStore } from "./stores/auth";
import { permission } from "./directives/permission";
import { reveal, enableRevealMode } from "./directives/reveal";
import { bento } from "./directives/bento";
import { prefersReducedMotion } from "./motion/gsap";
import "./styles/tokens.css";
import "./styles/base.css";
import "./styles/components.css";
import "./styles/bento.css";
import "./styles/motion.css";

// 只有脚本真正执行到这里，才启用"滚动揭示"的初态；脚本失败时内容保持可见。
if (!prefersReducedMotion()) {
  enableRevealMode();
}

const app = createApp(App);
const pinia = createPinia();
app.use(pinia);
app.use(router);
app.directive("permission", permission);
app.directive("reveal", reveal);
app.directive("bento", bento);

// 令牌续期失败（client 派发）：清会话并跳登录，避免页面停在"假登录"状态。
window.addEventListener("wxxm:session-expired", () => {
  const auth = useAuthStore(pinia);
  auth.clear();
  if (router.currentRoute.value.name !== "login") {
    void router.replace({ name: "login", query: { redirect: router.currentRoute.value.fullPath } });
  }
});

/**
 * 授权代次变更（`T-P615`）：角色授权/角色/网点/口令被管理员调整。
 *
 * <p>与"过期"分开处理：这不是故障，而是安全策略生效。因此：
 * ① 清会话；② 回登录页并带 `reason=auth-version`，登录页据此说明"为什么被退出"。
 * 不做自动续期——续期会静默换成新权限，用户会误以为自己仍有原权限。
 */
window.addEventListener("wxxm:auth-version-changed", () => {
  const auth = useAuthStore(pinia);
  auth.clear();
  // 守卫可能在事件之前就把用户送到登录页（此时 query 里没有 reason）。
  // 用一次性标记兜底，保证"为什么被退出"这句解释一定会显示。
  try {
    sessionStorage.setItem("wxxm.authNotice", "auth-version");
  } catch {
    // 隐私模式/存储禁用：退化为只跳转
  }
  if (router.currentRoute.value.name !== "login") {
    void router.replace({
      name: "login",
      query: { reason: "auth-version", redirect: router.currentRoute.value.fullPath }
    });
  }
});

app.mount("#app");
