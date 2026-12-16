import { describe, expect, it } from "vitest";
import { navItems, routes } from "@/router/routes";

describe("explicit route registry", () => {
  const shell = routes.find((route) => route.path === "/");
  const children = shell?.children ?? [];

  it("catch-all 必须最后注册", () => {
    expect(children[children.length - 1]?.path).toBe(":pathMatch(.*)*");
  });

  it("侧边栏菜单从路由派生，且不包含隐藏页", () => {
    expect(navItems.length).toBeGreaterThanOrEqual(6);
    for (const item of navItems) {
      expect(item.path.startsWith("/")).toBe(true);
      expect(item.title.length).toBeGreaterThan(0);
    }
    expect(navItems.some((item) => item.name === "order-detail")).toBe(false);
    expect(navItems.some((item) => item.name === "forbidden")).toBe(false);
  });

  it("路径不重复，每条业务路由都有标题与权限声明", () => {
    const paths = children.map((route) => route.path);
    expect(new Set(paths).size).toBe(paths.length);
    for (const route of children) {
      expect(route.meta?.title).toBeTruthy();
      expect(Array.isArray(route.meta?.perms)).toBe(true);
    }
  });

  it("已交付模块具有可用的页面入口", () => {
    for (const name of ["knowledge", "assistant-stats", "admin-overview"]) {
      const entry = navItems.find((item) => item.name === name);
      expect(entry).toBeDefined();
      expect(entry).not.toHaveProperty("planned");
      expect(children.find((route) => route.name === name)?.component).toBeTypeOf("function");
    }
  });
});
