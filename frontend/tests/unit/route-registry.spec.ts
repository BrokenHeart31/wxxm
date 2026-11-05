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

  it("计划中模块必须显式标记 planned=true（已交付模块不得再标 planned）", () => {
    // P4 已交付知识库（列表/检索/导入/详情），故 knowledge 不应再是"规划中"。
    // P5 二轮新增的 assistant-stats 是已实现页面，也不带 planned。
    const knowledge = navItems.find((item) => item.name === "knowledge");
    const system = navItems.find((item) => item.name === "system");
    const assistantStats = navItems.find((item) => item.name === "assistant-stats");
    expect(knowledge?.planned).toBeFalsy();
    expect(assistantStats?.planned).toBeFalsy();
    expect(system?.planned).toBe(true);
  });
});
