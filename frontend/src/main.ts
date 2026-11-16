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

/**
 * 产物更新后的旧页面自愈（`R127`）。
 *
 * <p>场景：`vite build` 重新产出带新 hash 的分包后，仍停留在旧页面的标签页切路由时，
 * 会按旧清单请求已经不存在的 `OrdersView-<旧hash>.js`。而 `vite preview` 对缺失的
 * 静态资源回退 `index.html`（200 + `text/html`），浏览器把 HTML 当 ES module 解析，
 * 控制台抛出 `Failed to fetch dynamically imported module`——看起来像网络故障，
 * 实际是"前端已重新发布"，且用户只能手动刷新才能恢复。
 *
 * <p>两个入口都要接，缺一不可：
 * ① `router.onError`：路由懒加载失败。Vite 只给**带 CSS 依赖**的 chunk 包
 *    `__vitePreload`，没有样式的页面（如 `LoginView`）走原生 `import()`，不会派发
 *    `vite:preloadError`，只能在这里兜；
 * ② `vite:preloadError`：被 preload 包装的 chunk / CSS 预加载失败。
 *
 * <p>节流：用 `sessionStorage` 记录上次重载时刻，10 秒内不重复重载。若服务器真的
 * 缺文件，刷新只会失败一次，不会陷入刷新死循环，原始错误仍会留在控制台。
 */
const CHUNK_RELOAD_AT = "wxxm.chunkReloadAt";
const CHUNK_RELOAD_WINDOW = 10_000;
const CHUNK_ERROR_PATTERN =
  /Failed to fetch dynamically imported module|Importing a module script failed|error loading dynamically imported module|Unable to preload CSS/i;

function reloadOnceForNewBuild(): void {
  const now = Date.now();
  let last = 0;
  try {
    last = Number(sessionStorage.getItem(CHUNK_RELOAD_AT) ?? 0);
  } catch {
    // 隐私模式：拿不到节流依据，仍重载（重载后拿到新 index.html 即为修复）
  }
  if (now - last < CHUNK_RELOAD_WINDOW) {
    return;
  }
  try {
    sessionStorage.setItem(CHUNK_RELOAD_AT, String(now));
  } catch {
    // 存储不可用：放弃节流，靠"重载后清单已更新"自然收敛
  }
  window.location.reload();
}

router.onError((error: unknown) => {
  const message = error instanceof Error ? error.message : String(error ?? "");
  if (CHUNK_ERROR_PATTERN.test(message)) {
    reloadOnceForNewBuild();
  }
});

window.addEventListener("vite:preloadError", (event) => {
  // 先自愈再阻止默认的 throw，避免控制台多一条误导性的模块错误
  event.preventDefault();
  reloadOnceForNewBuild();
});

app.mount("#app");
