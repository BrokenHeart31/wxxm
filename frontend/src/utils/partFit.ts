import type { PartItem } from "@/api/types";

export function partFitLabel(part: PartItem): string {
  if (part.status !== 1 || part.compatibility === "DISABLED") return "已停用";
  if (part.compatibility === "MATCHED") return "已确认适配";
  if (part.compatibility === "INCOMPATIBLE") return "不适配本单";
  if (!part.deviceKind) return "分类待整理";
  if (part.compatibility === "UNCONFIRMED" || !part.compatibleModel || !part.compatibleBrand) return "适配待确认";
  return `${part.compatibleBrand} ${part.compatibleModel}`;
}

export function partChoiceLabel(part: PartItem): string {
  return `${part.name} · ${part.category ?? "未分类"} · ${partFitLabel(part)}`;
}
