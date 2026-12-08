import type { OrderListItem, PartItem, PartStockView } from "@/api/types";
import { daysBetween } from "./format";

export interface StatusCount {
  code: number;
  count: number;
}

export interface InventoryRisk {
  partId: number;
  code: string;
  name: string;
  unit: string;
  onHand: number;
  reserved: number;
  available: number;
  initialized: boolean;
}

/** 待处理：诊断中 / 待客户确认 / 待质检（都是"有人在等下一步动作"）。 */
export const PENDING_STATUSES = [20, 30, 50] as const;

export function totalOrders(counts: StatusCount[]): number {
  return counts.reduce((sum, item) => sum + item.count, 0);
}

export function countOf(counts: StatusCount[], code: number): number {
  return counts.find((item) => item.code === code)?.count ?? 0;
}

export function pendingCount(counts: StatusCount[]): number {
  return PENDING_STATUSES.reduce((sum, code) => sum + countOf(counts, code), 0);
}

/** 交付时效均值（自然日，保留 1 位）；无已交付样本返回 null（不伪装成 0）。 */
export function averageLeadTimeDays(orders: OrderListItem[]): number | null {
  const durations = orders
    .map((order) => daysBetween(order.createdAt, order.deliveredAt))
    .filter((days): days is number => days !== null && days >= 0);
  if (durations.length === 0) {
    return null;
  }
  const total = durations.reduce((sum, days) => sum + days, 0);
  return Math.round((total / durations.length) * 10) / 10;
}

/** 库存风险：可用量 <= 0 为缺货（danger），<= 低库存阈值为告警（warning）。 */
export function inventoryRisk(part: Pick<PartItem, "partId" | "code" | "name" | "unit">, stock: PartStockView): InventoryRisk {
  const onHand = Number(stock.qtyOnHand);
  const reserved = Number(stock.qtyReserved);
  const available = Number(stock.available);
  return {
    partId: part.partId,
    code: part.code,
    name: part.name,
    unit: part.unit,
    onHand: Number.isNaN(onHand) ? 0 : onHand,
    reserved: Number.isNaN(reserved) ? 0 : reserved,
    available: Number.isNaN(available) ? 0 : available,
    initialized: stock.stockInitialized
  };
}

/** 库存风险分级：<=0 缺货，<=3 低库存，其余正常；未初始化 = 未知，不得误报缺货。 */
export function riskLevel(risk: InventoryRisk): "danger" | "warning" | "ok" | "unknown" {
  if (!risk.initialized) {
    return "unknown";
  }
  if (risk.available <= 0) {
    return "danger";
  }
  if (risk.available <= 3) {
    return "warning";
  }
  return "ok";
}

/** 状态分布（图表用；固定八态顺序，缺失补 0）。 */
export function statusChartData(counts: StatusCount[]): Array<{ code: number; value: number }> {
  return [10, 20, 30, 40, 50, 60, 70, 80].map((code) => ({ code, value: countOf(counts, code) }));
}
