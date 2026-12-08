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

export function quoteVersionStatusLabel(status: string): string {
  switch (status) {
    case "DRAFT": return quoteStatusLabel(1);
    case "SENT": return quoteStatusLabel(2);
    case "CONFIRMED": return quoteStatusLabel(3);
    case "REJECTED": return quoteStatusLabel(4);
    case "VOID": return quoteStatusLabel(5);
    case "SUPERSEDED": return "已取代";
    default: return "状态待核对";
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

export function assistantModeLabel(mode: string): string {
  switch (mode) {
    case "LOCAL_ONLY": return "仅本地";
    case "CLOUD_ONLY": return "仅云端";
    case "AUTO": return "自动选择";
    default: return "未知模式";
  }
}

/**
 * 审计主体标识的可读化（**只影响展示，不改存储值**）。
 *
 * <p>背景：令牌 claims 不含 `username`，`AuditActor` 因此把主体落成 `STAFF:{id}` / `CUSTOMER:{id}`
 * （`R42` 的完整影响面：`created_by`/`uploaded_by`/`approver`/`operator` 全部如此）。
 * 在数据库里改语义属 P3.5（要连带决定历史数据是否回填）；这里只把界面上生硬的 `STAFF:2`
 * 显示成 `员工 #2`，避免运营人员看到一串英文冒号数字。
 *
 * @param raw 服务端原始标识
 * @returns 可读标签；非 `TYPE:id` 形态原样返回
 */
export function actorLabel(
  raw: string | null | undefined,
  name?: string | null,
  active?: boolean | null
): string {
  if (raw === null || raw === undefined || raw === "") {
    return "—";
  }
  const staff = /^STAFF:(\d+)$/.exec(raw);
  if (staff) {
    const id = staff[1];
    // 有当前姓名就显示「姓名 (#id)」；没有就回退到稳定 ID（绝不臆造姓名）
    if (name) {
      return active === false ? `${name} (#${id}，已停用)` : `${name} (#${id})`;
    }
    return `员工 #${id}`;
  }
  const customer = /^CUSTOMER:(\d+)$/.exec(raw);
  if (customer) {
    return `客户 #${customer[1]}`;
  }
  if (raw === "system") {
    return "系统";
  }
  return raw;
}
