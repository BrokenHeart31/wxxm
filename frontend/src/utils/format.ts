/** 展示格式化：时间、金额、数量、相对时间。金额/数量后端已是 2 位小数字符串，前端不再四舍五入。 */

const DATE_TIME = new Intl.DateTimeFormat("zh-CN", {
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false
});

const DATE_ONLY = new Intl.DateTimeFormat("zh-CN", {
  year: "numeric",
  month: "2-digit",
  day: "2-digit"
});

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) {
    return "—";
  }
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  return DATE_TIME.format(date).replaceAll("/", "-");
}

export function formatDate(value: string | null | undefined): string {
  if (!value) {
    return "—";
  }
  const date = new Date(`${value}T00:00:00`);
  if (Number.isNaN(date.getTime())) {
    return value;
  }
  return DATE_ONLY.format(date).replaceAll("/", "-");
}

export function formatMoney(value: string | null | undefined): string {
  if (value === null || value === undefined || value === "") {
    return "—";
  }
  return `¥ ${value}`;
}

export function formatQty(value: string | null | undefined, unit = ""): string {
  if (value === null || value === undefined || value === "") {
    return "—";
  }
  return unit ? `${value} ${unit}` : value;
}

/** 两个时间之间的自然日（用于交付时效；无法计算返回 null）。 */
export function daysBetween(from: string | null | undefined, to: string | null | undefined): number | null {
  if (!from || !to) {
    return null;
  }
  const start = new Date(from).getTime();
  const end = new Date(to).getTime();
  if (Number.isNaN(start) || Number.isNaN(end) || end < start) {
    return null;
  }
  return Math.round((end - start) / 86_400_000);
}

export function warrantyLabel(status: number | null | undefined): { label: string; tone: "success" | "warning" | "neutral" | "info" } {
  switch (status) {
    case 1:
      return { label: "在保", tone: "success" };
    case 2:
      return { label: "超保", tone: "warning" };
    case 3:
      return { label: "特批", tone: "info" };
    default:
      return { label: "待判定", tone: "neutral" };
  }
}

export function quoteStatusLabel(code: number | null | undefined): string {
  switch (code) {
    case 0: return "无需报价";
    case 1: return "报价草稿";
    case 2: return "已发送";
    case 3: return "已确认";
    case 4: return "已拒绝";
    case 5: return "已作废";
    default: return "未知";
  }
}

export function qcResultLabel(result: number | null | undefined): string {
  switch (result) {
    case 0: return "进行中";
    case 1: return "通过";
    case 2: return "不通过";
    default: return "未判定";
  }
}

export function reportStatusLabel(status: number | null | undefined): string {
  switch (status) {
    case 1: return "草稿";
    case 2: return "已签发";
    case 3: return "已作废";
    default: return "未知";
  }
}
