import { describe, expect, it } from "vitest";
import type { OrderListItem } from "@/api/types";
import {
  averageLeadTimeDays,
  countOf,
  inventoryRisk,
  pendingCount,
  riskLevel,
  statusChartData,
  totalOrders
} from "@/utils/dashboard";

function order(partial: Partial<OrderListItem>): OrderListItem {
  return {
    orderId: 1,
    orderNo: "DM1",
    statusCode: 10,
    statusLabel: "RECEIVED",
    customerName: "客户",
    customerPhoneMasked: "155****0000",
    deviceBrand: "Apple",
    deviceModel: "iPhone",
    deviceSn: "SN",
    branchId: 1,
    createdAt: "2026-10-18T09:00:00.000+08:00",
    deliveredAt: null,
    warrantyStatus: 1,
    ...partial
  };
}

describe("dashboard metrics", () => {
  it("待处理 = 20 + 30 + 50，总量 = 八态之和", () => {
    const counts = [
      { code: 10, count: 2 },
      { code: 20, count: 1 },
      { code: 30, count: 3 },
      { code: 50, count: 4 }
    ];
    expect(pendingCount(counts)).toBe(8);
    expect(totalOrders(counts)).toBe(10);
    expect(countOf(counts, 40)).toBe(0);
  });

  it("交付时效无样本返回 null，而不是 0", () => {
    expect(averageLeadTimeDays([])).toBeNull();
    expect(averageLeadTimeDays([order({ deliveredAt: null })])).toBeNull();
  });

  it("交付时效按自然日均值保留 1 位", () => {
    const orders = [
      order({ orderId: 1, createdAt: "2026-10-18T09:00:00.000+08:00", deliveredAt: "2026-10-20T16:30:00.000+08:00" }),
      order({ orderId: 2, createdAt: "2026-10-20T09:00:00.000+08:00", deliveredAt: "2026-10-23T10:00:00.000+08:00" })
    ];
    expect(averageLeadTimeDays(orders)).toBe(2.5);
  });

  it("库存风险分级：<=0 缺货，<=3 低库存，其余正常；未初始化为未知", () => {
    const part = { partId: 1, code: "P", name: "件", unit: "件", refPrice: "1.00", status: 1 };
    const stock = (available: string, initialized = true) => ({
      partId: 1,
      branchId: 1,
      qtyOnHand: available,
      qtyReserved: "0.00",
      available,
      version: 0,
      stockInitialized: initialized,
      updatedAt: null
    });
    expect(riskLevel(inventoryRisk(part, stock("0.00")))).toBe("danger");
    expect(riskLevel(inventoryRisk(part, stock("3.00")))).toBe("warning");
    expect(riskLevel(inventoryRisk(part, stock("4.00")))).toBe("ok");
    expect(riskLevel(inventoryRisk(part, stock("0.00", false)))).toBe("unknown");
  });

  it("状态分布固定八态顺序且补零", () => {
    const data = statusChartData([{ code: 10, count: 2 }]);
    expect(data.map((item) => item.code)).toEqual([10, 20, 30, 40, 50, 60, 70, 80]);
    expect(data[0]?.value).toBe(2);
    expect(data[7]?.value).toBe(0);
  });
});
