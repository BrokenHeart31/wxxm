import { describe, expect, it } from "vitest";
import { ROLE_ORDER, ROLE_VIEWS, dashboardViewFor, resolveDashboardRole } from "@/utils/dashboardRole";

const STATUS = new Set([10, 20, 30, 40, 50, 60, 70, 80]);

describe("dashboard role views", () => {
  it("七角色都有独立的标题、说明和三条真实状态队列", () => {
    expect(ROLE_ORDER).toEqual(["ADMIN", "MGR", "CS", "TECH", "QC", "WH", "FIN"]);
    for (const role of ROLE_ORDER) {
      const view = ROLE_VIEWS[role];
      expect(view.title.length, `${role} 缺少标题`).toBeGreaterThan(0);
      expect(view.description.length, `${role} 缺少说明`).toBeGreaterThan(0);
      expect(view.queues).toHaveLength(3);
      for (const queue of view.queues) {
        expect(STATUS.has(queue.code), `${role} 引用了未知状态 ${queue.code}`).toBe(true);
        expect(queue.label.length).toBeGreaterThan(0);
      }
    }
  });

  it("多角色账号按优先级选择工作台，未知角色回退运营视图", () => {
    expect(resolveDashboardRole(["FIN", "MGR"])).toBe("MGR");
    expect(resolveDashboardRole(["TECH", "QC"])).toBe("TECH");
    expect(resolveDashboardRole(["CUSTOMER"])).toBe("MGR");
    expect(dashboardViewFor(["CS"]).title).toBe("客服工作台");
  });

  it("ADMIN/MGR 保留原运营口径，FIN 不把配件当首页核心", () => {
    expect(ROLE_VIEWS.ADMIN.queues.map((item) => item.code)).toEqual([30, 50, 60]);
    expect(ROLE_VIEWS.MGR.title).toBe("运营总览");
    expect(ROLE_VIEWS.FIN.queues.map((item) => item.code)).toEqual([30, 60, 70]);
    expect(ROLE_VIEWS.FIN.queues.some((item) => item.code === 40)).toBe(false);
  });
});
