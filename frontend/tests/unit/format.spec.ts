import { describe, expect, it } from "vitest";
import { actorLabel, daysBetween, formatDate, formatMoney, qcResultLabel, quoteStatusLabel, reportStatusLabel, warrantyLabel } from "@/utils/format";

describe("format helpers", () => {
  it("金额原样展示后端 2 位小数字符串", () => {
    expect(formatMoney("236.17")).toBe("¥ 236.17");
    expect(formatMoney(null)).toBe("—");
  });

  it("空日期不伪造为今天", () => {
    expect(formatDate(null)).toBe("—");
    expect(formatDate("2027-01-20")).toContain("2027");
  });

  it("自然日差含 0 天，反向时间返回 null", () => {
    expect(daysBetween("2026-10-18T09:00:00.000+08:00", "2026-10-20T16:30:00.000+08:00")).toBe(2);
    expect(daysBetween("2026-10-20T09:00:00.000+08:00", "2026-10-20T18:00:00.000+08:00")).toBe(0);
    expect(daysBetween("2026-10-21T09:00:00.000+08:00", "2026-10-20T09:00:00.000+08:00")).toBeNull();
    expect(daysBetween(null, "2026-10-20T09:00:00.000+08:00")).toBeNull();
  });

  it("枚举文案与后端一致", () => {
    expect(warrantyLabel(1).label).toBe("在保");
    expect(warrantyLabel(0).label).toBe("待判定");
    expect(quoteStatusLabel(3)).toBe("已确认");
    expect(qcResultLabel(2)).toBe("不通过");
    expect(reportStatusLabel(1)).toBe("草稿");
  });
});

describe("actorLabel（T-P315 / ADR-0065）", () => {
  it("有当前姓名时显示「姓名 (#id)」", () => {
    expect(actorLabel("STAFF:2", "张伟", true)).toBe("张伟 (#2)");
  });

  it("员工改名后显示的是当前姓名，而不是历史值", () => {
    // 落库原值是 STAFF:2；姓名完全由读取时的 sys_user 决定
    expect(actorLabel("STAFF:2", "旧名", true)).toBe("旧名 (#2)");
    expect(actorLabel("STAFF:2", "新名", true)).toBe("新名 (#2)");
  });

  it("员工已停用时显式标注，不隐藏 ID", () => {
    expect(actorLabel("STAFF:7", "李娜", false)).toBe("李娜 (#7，已停用)");
  });

  it("查不到姓名时回退到稳定 ID，绝不臆造", () => {
    expect(actorLabel("STAFF:99", null, null)).toBe("员工 #99");
    expect(actorLabel("STAFF:99")).toBe("员工 #99");
  });

  it("客户与系统主体不被误判为员工", () => {
    expect(actorLabel("CUSTOMER:12")).toBe("客户 #12");
    expect(actorLabel("CUSTOMER:12", "张伟", true)).toBe("客户 #12");
    expect(actorLabel("system")).toBe("系统");
  });

  it("未知主体原样返回，空值显示破折号", () => {
    expect(actorLabel("SERVICE")).toBe("SERVICE");
    expect(actorLabel("")).toBe("—");
    expect(actorLabel(null)).toBe("—");
  });

  it("形近但非法的 ID 形态不被当成员工", () => {
    expect(actorLabel("STAFF:abc")).toBe("STAFF:abc");
    expect(actorLabel("STAFF:")).toBe("STAFF:");
  });
});
