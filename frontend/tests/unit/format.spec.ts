import { describe, expect, it } from "vitest";
import { daysBetween, formatDate, formatMoney, qcResultLabel, quoteStatusLabel, reportStatusLabel, warrantyLabel } from "@/utils/format";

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
