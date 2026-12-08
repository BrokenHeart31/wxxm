import { describe, expect, it } from "vitest";
import { STAGE_TABS, stageTabs } from "@/utils/orderStatus";

/**
 * 阶段 → 详情页分区（`T-P714`）。
 *
 * <p>锁死"每个阶段只显示这个阶段能做的事"：受理阶段没有报价，报价阶段没有质检，
 * 已交付只剩查看与售后。这条如果回归，用户会看到一堆点不动的空面板。
 */
describe("阶段分区收敛", () => {
  it("受理/检测阶段不出现报价、质检、交付", () => {
    for (const code of [10, 20]) {
      const tabs = stageTabs(code)!;
      expect(tabs, `状态 ${code}`).not.toContain("quote");
      expect(tabs, `状态 ${code}`).not.toContain("quality");
      expect(tabs, `状态 ${code}`).not.toContain("aftersales");
      expect(tabs).toContain("work");
    }
  });

  it("报价阶段有报价但没有质检", () => {
    for (const code of [30, 40]) {
      expect(stageTabs(code), `状态 ${code}`).toContain("quote");
      expect(stageTabs(code), `状态 ${code}`).not.toContain("quality");
    }
  });

  it("质检阶段同时有报价与质检", () => {
    for (const code of [50, 60]) {
      expect(stageTabs(code), `状态 ${code}`).toContain("quote");
      expect(stageTabs(code), `状态 ${code}`).toContain("quality");
    }
  });

  it("已交付只读：保留报告与售后，不再有诊断与报价", () => {
    const tabs = stageTabs(70)!;
    expect(tabs).toContain("aftersales");
    expect(tabs).toContain("quality");
    expect(tabs).not.toContain("work");
    expect(tabs).not.toContain("quote");
  });

  it("已取消保留记录与售后入口", () => {
    expect(stageTabs(80)).toEqual(["overview", "timeline", "attachments", "aftersales"]);
  });

  it("未知状态返回 null，页面按全部显示降级", () => {
    expect(stageTabs(null)).toBeNull();
    expect(stageTabs(999)).toBeNull();
  });

  it("每个阶段的第一个分区都是概览（切换阶段后回落点稳定）", () => {
    for (const [code, tabs] of Object.entries(STAGE_TABS)) {
      expect(tabs[0], `状态 ${code}`).toBe("overview");
    }
  });
});
