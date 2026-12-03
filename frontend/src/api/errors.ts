import { ORDER_STATUS } from "@/utils/orderStatus";
import { quoteVersionStatusLabel } from "@/utils/format";

/** 前端错误模型：把 HTTP / 业务码 / 网络故障分成可分支的类型。 */

export type ApiErrorData = Record<string, unknown> | null;

/** 后端返回 `code != 0` 或 HTTP 4xx/5xx。 */
export class ApiError extends Error {
  readonly code: number;
  readonly httpStatus: number;
  readonly data: ApiErrorData;
  readonly reason: string | null;

  constructor(code: number, httpStatus: number, message: string, data: ApiErrorData = null) {
    super(message);
    this.name = "ApiError";
    this.code = code;
    this.httpStatus = httpStatus;
    this.data = data;
    const reason = data && typeof data.reason === "string" ? data.reason : null;
    this.reason = reason;
  }

  /** 幂等键被复用到不同请求体（422 + 4202 + IDEMPOTENCY_KEY_REUSED）。 */
  get isIdempotencyKeyReused(): boolean {
    return this.httpStatus === 422 && this.reason === "IDEMPOTENCY_KEY_REUSED";
  }

  /** 业务唯一键冲突（422 + 4202 + BIZ_KEY_CONFLICT）。 */
  get isBizKeyConflict(): boolean {
    return this.httpStatus === 422 && this.reason === "BIZ_KEY_CONFLICT";
  }

  /** 版本过期（409 + 4106）：刷新详情后重试。 */
  get isStaleVersion(): boolean {
    return this.httpStatus === 409 && this.code === 4106;
  }

  /** 同键首次仍在处理（409 + 4202 + IDEMPOTENCY_IN_PROGRESS）：退避重试。 */
  get isIdempotencyInProgress(): boolean {
    return this.httpStatus === 409 && this.reason === "IDEMPOTENCY_IN_PROGRESS";
  }
}

/** 真实 HTTP 403：无权限或数据范围越权（不是"空数据"）。 */
export class ForbiddenError extends ApiError {
  constructor(message: string, data: ApiErrorData = null) {
    super(403, 403, message, data);
    this.name = "ForbiddenError";
  }
}

/** 真实 HTTP 401 且刷新失败：会话结束。 */
export class UnauthorizedError extends ApiError {
  constructor(message = "登录已过期，请重新登录") {
    super(401, 401, message, null);
    this.name = "UnauthorizedError";
  }
}

/** 网络层失败（断网、DNS、CORS、超时）：与"业务拒绝"区分，提示重试。 */
export class NetworkError extends Error {
  constructor(message = "网络异常，请检查连接后重试") {
    super(message);
    this.name = "NetworkError";
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError;
}

interface ErrorContext {
  operation?: string;
  write?: boolean;
  permission?: string;
}

const fields: Record<string, string> = {
  brand: "品牌", model: "型号", sn: "设备序列号", purchaseDate: "购买日期", warrantyMonths: "质保月数",
  purchaseChannel: "购买渠道", faultDesc: "故障描述", reason: "原因", approvalId: "审批记录", paidAmount: "实收金额",
  signatureAttachmentId: "签收凭证", qcCheckId: "质检记录", quoteVersionId: "报价版本", quoteId: "报价",
  dueDate: "承诺完成日期", assigneeId: "负责技师", engineerId: "负责技师", itemType: "明细类型",
  partId: "配件", qty: "数量", unitPrice: "单价", name: "名称", unit: "单位", reasonCode: "原因", reasonNote: "原因说明",
  username: "账号", password: "密码", displayName: "姓名", phone: "手机号", taxRate: "税率",
  symptom: "故障现象", result: "诊断结论", faultType: "故障类别", suggestedAction: "处理建议"
};

function readableReason(value: string): string | null {
  const text = value.trim()
    .replace(/(?:device\.|customer\.|payload\.|items\[\d*\]\.)?\b[a-z][a-zA-Z0-9]*\b/g, (key) => fields[key.split(".").at(-1) ?? ""] ?? key)
    .replace(/\bS(10|20|30|40|50|60|70|80)\b/g, (_, code: string) => `「${ORDER_STATUS[Number(code)].label}」`)
    .replace(/\b(DRAFT|SENT|CONFIRMED|REJECTED|VOID|SUPERSEDED)\b/g, (status) => `「${quoteVersionStatusLabel(status)}」`)
    .replace(/(?:订单|工单)当前状态[（(](\d+)[）)]/g, (_, code: string) => `工单处于「${ORDER_STATUS[Number(code)]?.label ?? "当前阶段"}」`);
  if (text.length > 240 || !/[\u3400-\u9fff]/.test(text)
    || /[\r\n]|https?:|[A-Za-z]:\\|\b(?:HTTP|SQL|SQLSTATE|SQLException|NullPointerException|Exception|stacktrace|jdbc)\b|\b[a-z_][\w-]*[.:][a-z_]\w*/i.test(text) || /\b[A-Z]+_[A-Z_]+\b|\b[a-z]+[A-Z][a-zA-Z]+\b/.test(text)) {
    return null;
  }
  return text;
}

function withNextStep(reason: string | null, next: string): string {
  return reason ? `${reason.replace(/[。！；]$/, "")}。${next}` : next;
}

export function errorMessage(error: unknown, context: ErrorContext = {}): string {
  const prefix = context.operation ? `${context.operation}未完成。` : "";
  const uncertain = context.write
    ? "暂时无法确认是否已处理。请先刷新相关记录核对结果，确认未生效后再操作。"
    : "服务暂时无法响应。请检查连接后刷新页面，持续出现时联系系统管理员。";
  if (!(error instanceof ApiError)) return prefix + uncertain;
  if (error.code === 403 || error.httpStatus === 403) {
    return prefix + (context.permission ?? "当前账号没有此项权限或不在数据范围内。请联系所属网点的服务经理或系统管理员。");
  }
  if (error.code === 401 || error.httpStatus === 401) {
    return prefix + (context.operation === "登录" ? "请核对账号和密码后重新登录。" : "请重新登录后查看处理结果。");
  }
  if (error.isStaleVersion) return prefix + "记录已被更新。请刷新详情，核对最新内容后再处理。";
  if (error.isIdempotencyInProgress) return prefix + "上一请求仍在处理。请稍后查看记录，核对是否已生效。";
  const reason = readableReason(error.message);
  if (error.reason === "PART_MOVEMENT_STATUS") {
    const status = typeof error.data?.statusCode === "number" ? ORDER_STATUS[error.data.statusCode]?.label : null;
    return prefix + `${status ? `工单处于「${status}」，` : ""}当前阶段无法办理此项配件操作。请联系服务经理核对工单进度和配件记录。`;
  }
  if (error.code === 4201) {
    const rawAvailable = error.data?.available;
    const available = typeof rawAvailable === "string" && /^\d+(\.\d+)?$/.test(rawAvailable) ? `当前可用 ${rawAvailable}。` : "";
    return prefix + (available ? `可用库存不足。${available}` : withNextStep(reason, ""))
      + "请核对配件和数量，或联系库存人员确认可用库存。";
  }
  switch (error.code) {
    case 400: return prefix + withNextStep(reason, "请核对输入内容后再提交。");
    case 404: return prefix + withNextStep(reason, "请返回列表确认记录是否仍存在。");
    case 4101:
    case 4102: return prefix + withNextStep(reason, "请刷新工单查看当前可用操作，需要协助时联系服务经理。");
    case 4103:
    case 4104:
    case 4108: return prefix + withNextStep(reason, "请核对当前记录和操作所需条件，或联系服务经理。");
    case 4105: return prefix + withNextStep(reason, "请核对当前报价并联系负责报价的人员。");
    case 4107: return prefix + withNextStep(reason, "请联系有审批权限的人员核对审批记录。");
    case 4202: return prefix + withNextStep(reason, "请先核对已有记录及处理结果。");
    case 4401:
    case 4402: return prefix + withNextStep(reason, "请核对售后记录与订单金额，或联系服务经理。");
    case 4501: return prefix + "文件未通过安全检查，请选择可信来源的文件。";
    case 4502:
    case 4503:
    case 4504: return prefix + "文件尚未通过安全检查。请联系系统管理员确认扫描服务状态。";
    case 4601:
    case 4602:
    case 4603:
    case 4604: return prefix + withNextStep(reason, "请核对知识文档和当前处理状态。");
    case 4701:
    case 4702:
    case 4703:
    case 4704:
    case 4705:
    case 4706: return prefix + withNextStep(reason, "请稍后查看状态，或联系系统管理员核对助手服务。");
    default: return prefix + uncertain;
  }
}
