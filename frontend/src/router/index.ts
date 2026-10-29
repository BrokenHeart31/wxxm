import { createRouter, createWebHistory } from "vue-router";
import { getTokens } from "@/api/session";
import { useAuthStore } from "@/stores/auth";
import { routes } from "./routes";

export const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(_to, _from, savedPosition) {
    return savedPosition ?? { top: 0 };
  }
});

/**
 * 路由守卫（顺序固定）：
 * 1) 登录页：已有有效会话 → 回首页；
 * 2) 无令牌 → 登录页（带 redirect，登录后回到原页面）；
 * 3) 有令牌但未 bootstrap → 调 /auth/me（实时权限）；
 * 4) 路由 meta.perms 任一不满足 → /403（不是 404，也不是空白页）。
 */
router.beforeEach(async (to) => {
  const auth = useAuthStore();
  const hasToken = !!getTokens();

  if (to.name === "login") {
    if (hasToken) {
      const ok = await auth.bootstrap();
      if (ok) {
        return { name: "dashboard" };
      }
    }
    return true;
  }

  if (!hasToken) {
    return { name: "login", query: { redirect: to.fullPath } };
  }

  if (!auth.initialized || !auth.user) {
    const ok = await auth.bootstrap();
    if (!ok) {
      return { name: "login", query: { redirect: to.fullPath } };
    }
  }

  const required = to.meta.perms ?? [];
  if (required.length > 0 && !auth.hasAnyPerm(required)) {
    return { name: "forbidden" };
  }

  const title = to.meta.title;
  document.title = title ? `${title} · 维修台` : "维修台";
  return true;
});

router.afterEach((to) => {
  if (!to.meta.title) {
    document.title = "维修台";
  }
});
