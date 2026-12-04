/**
 * 写操作 API（`T-P302`）：报价 / 质检 / 配件台账 / 售后事件。
 *
 * <p>与 `endpoints.ts`（只读为主）分开的原因：写操作都有 `Idempotency-Key` 与"失败语义"要处理，
 * 集中在一处便于逐个核对契约与错误分支；不把读写混在一个大对象里。
 *
 * <p>**纪律**：所有写操作都必须由调用方传入幂等键（`utils/ids.ts#newIdempotencyKey`），
 * 且**不得**在这里吞异常 —— 错误由 `api/errors.ts` 分类后交给页面决定提示方式。
 */
import { request } from "./client";

/** 报价明细行（金额一律 2 位小数字符串，与后端 `DECIMAL(12,2)` 同口径）。 */
export interface QuoteItemInput {
  itemType: number;
  partId?: number;
  name: string;
  unit: string;
  unitPrice: string;
  qty: string;
}

/** 新建/覆盖报价的响应（`endpoints-quote-part.md §1 ⑩`）。 */
export interface QuoteCreatedView {
  versionId: number;
  versionNo: number;
  status: string;
  amountNet: string;
  taxAmount: string;
  amountGross: string;
  snapshotHash: string;
  needsApproval: boolean;
}

/** 报价写操作。 */
export const quoteApi = {
  /**
   * 新建或覆盖草稿报价（`POST /orders/{id}/quotes`）。
   *
   * <p>后端分支：无活跃版本 → 新建；已有草稿 → **原地覆盖**（`version_no` 不变）；
   * 已有 `SENT` → 旧版置 `6 SUPERSEDED` 后新建（`T-P209`）。
   */
  create(
    orderId: number,
    body: {
      items: QuoteItemInput[];
      taxRate: string;
      discountPct?: string;
      discountAmount?: string;
      expectedVersion: number;
      requestId: string;
    },
    idempotencyKey: string
  ): Promise<QuoteCreatedView> {
    return request<QuoteCreatedView>(`/orders/${orderId}/quotes`, {
      method: "POST",
      body,
      idempotencyKey
    });
  },

  /** 发送报价（`DRAFT → SENT`）。 */
  send(
    orderId: number,
    versionId: number,
    body: { expectedVersion: number; requestId: string },
    idempotencyKey: string
  ): Promise<unknown> {
    return request<unknown>(`/orders/${orderId}/quotes/${versionId}/send`, {
      method: "POST",
      body,
      idempotencyKey
    });
  },

  /** 客户拒绝报价（`SENT → REJECTED`，订单留在 `S30`）。 */
  reject(
    orderId: number,
    versionId: number,
    body: { reason: string; expectedVersion: number; requestId: string },
    idempotencyKey: string
  ): Promise<unknown> {
    return request<unknown>(`/orders/${orderId}/quotes/${versionId}/reject`, {
      method: "POST",
      body,
      idempotencyKey
    });
  }
};

/** 质检项结论（闭集 3 值，与后端 `QcResultDeriver` 一致）。 */
export type QcConclusion = "PASS" | "FAIL" | "PENDING";

/** 一个质检项。 */
export interface QcItemInput {
  checkCode: string;
  checkName: string;
  expected?: string;
  actual?: string;
  conclusion: QcConclusion;
  remark?: string;
}

/** 质检提交回执（`endpoints-qc-report.md §1 ⑩`）。 */
export interface QcSubmittedView {
  qcCheckId: number;
  roundNo: number;
  result: number;
  resultLabel: string;
  failedItems: Array<{ checkCode: string; remark: string }>;
  pendingItems: Array<{ checkCode: string }>;
}

/** 质检写操作。 */
export const qcApi = {
  /**
   * 提交质检轮次（`POST /orders/{id}/qc`）。
   *
   * <p>`result` 是**派生值**，客户端传会被 400；必检 4 项缺一 → `4103` + `data.missingCodes[]`。
   */
  submit(
    orderId: number,
    body: { items: QcItemInput[]; remark?: string; requestId: string },
    idempotencyKey: string
  ): Promise<QcSubmittedView> {
    return request<QcSubmittedView>(`/orders/${orderId}/qc`, {
      method: "POST",
      body,
      idempotencyKey
    });
  }
};

/** 配件台账变动的一行结果。 */
export interface PartMovementLine {
  partId: number;
  code: string;
  name: string;
  qty: string;
}

/** `part_usage` 累计汇总（契约里的 `partUsageVersion` 无对应列，后端改下发本汇总）。 */
export interface PartUsageSummary {
  partId: number;
  reservedQty: string;
  consumedQty: string;
  returnedQty: string;
}

/** 未结预留行（`RELEASE` 响应的 `outstanding`）。 */
export interface PartOutstandingLine {
  partId: number;
  code: string;
  name: string;
  qty: string;
}

/**
 * 配件四条写端点的响应。
 *
 * <p>**四个端点并不同构**（`T-P303` E2E 抓到的真实差异，此前前端统一按 `partUsage` 读，导致
 * `consume`/`release` 直接抛 `Cannot read properties of undefined`）：
 * <ul>
 *   <li>`reservations` → `{reserved, partUsage}`</li>
 *   <li>`consumptions` → `{consumed, allReservedSettled}` —— **无 partUsage**</li>
 *   <li>`returns` → `{returned, partUsage}`</li>
 *   <li>`releases` → `{released, outstanding}` —— **无 partUsage**</li>
 * </ul>
 * 因此这里把可选字段全部显式声明，消费方必须按动作分支，不能假设某个字段一定存在。
 */
export interface PartMovementResponse {
  orderId: number;
  reserved?: PartMovementLine[];
  consumed?: PartMovementLine[];
  returned?: PartMovementLine[];
  released?: PartMovementLine[];
  /** 仅 `reservations` / `returns` 返回。 */
  partUsage?: PartUsageSummary[];
  /** 仅 `consumptions` 返回：该单的预留是否已全部结清。 */
  allReservedSettled?: boolean;
  /** 仅 `releases` 返回：释放后的未结预留。 */
  outstanding?: PartOutstandingLine[];
}

/** 配件台账动作。 */
export type PartMovementKind = "reservations" | "consumptions" | "returns" | "releases";

/** 配件写操作（四条端点，语义各不相同，**不可合并成一个"调整库存"**）。 */
export const partLedgerApi = {
  /**
   * 预留 / 消耗 / 退回 / 释放。
   *
   * <ul>
   *   <li>`reservations`：报价确认后锁定库存，只增 `qty_reserved`；</li>
   *   <li>`consumptions`：维修实际用料，同时减 `qty_on_hand` 与 `qty_reserved`；</li>
   *   <li>`returns`：换件失败/错件退回，增 `qty_on_hand`；</li>
   *   <li>`releases`：取消/作废时释放预留，**只减 `qty_reserved`，不碰在手**。</li>
   * </ul>
   */
  move(
    orderId: number,
    kind: PartMovementKind,
    body: {
      items: Array<{ partId: number; qty: string }>;
      reasonCode?: number;
      reasonNote?: string;
      expectedVersion?: number;
      requestId: string;
    },
    idempotencyKey: string
  ): Promise<PartMovementResponse> {
    return request<PartMovementResponse>(`/orders/${orderId}/parts/${kind}`, {
      method: "POST",
      body,
      idempotencyKey
    });
  }
};

/** 售后事件类型（出网字符串码）。 */
export type CaseType = "REWORK" | "REFUND" | "COMPLAINT" | "DISPUTE";

/** 售后事件状态（出网字符串码）。 */
export type CaseStatus = "OPEN" | "PROCESSING" | "WAIT_CUSTOMER" | "CLOSED" | "REJECTED";

/** 售后事件（列表/详情同形，`endpoints-qc-report.md §8 ⑩`）。 */
export interface AfterSalesCaseView {
  caseId: number;
  caseNo: string;
  orderId: number;
  type: CaseType;
  typeLabel: string;
  status: CaseStatus;
  statusLabel: string;
  reason: string;
  refundAmount: string | null;
  openedAt: string;
  closedAt: string | null;
  newOrderId: number | null;
  isActive: boolean;
  approvedRefundId: number | null;
  refundApprovalDecision: "APPROVED" | "REJECTED" | null;
  canDecideRefund: boolean;
}

/** 售后事件创建回执。 */
export interface CaseCreatedView {
  caseId: number;
  caseNo: string;
  orderId: number;
  type: CaseType;
  typeLabel: string;
  status: CaseStatus;
  statusLabel: string;
  refundAmount: string | null;
  openedAt: string;
}

/** 售后事件流转回执。 */
export interface CaseActionView {
  caseId: number;
  status: CaseStatus;
  statusLabel: string;
  closedAt: string | null;
  newOrderId: number | null;
  approvalId: number | null;
  allowedActions: string[];
}

/** 售后事件写/读。 */
export const afterSalesApi = {
  decideRefund(caseId: number, decision: "APPROVED" | "REJECTED", comment: string): Promise<{ approvalId: number }> {
    return request("/approvals", { method: "POST", body: { bizType: 3, bizId: caseId, decision, comment } });
  },

  create(
    body: {
      orderId: number;
      type: CaseType;
      reason: string;
      refundAmount?: string;
      requestId: string;
    },
    idempotencyKey: string
  ): Promise<CaseCreatedView> {
    return request<CaseCreatedView>("/after-sales-cases", {
      method: "POST",
      body,
      idempotencyKey
    });
  },

  act(
    caseId: number,
    body: { action: string; reason?: string; closeNote?: string; approvalId?: number; requestId: string },
    idempotencyKey: string
  ): Promise<CaseActionView> {
    return request<CaseActionView>(`/after-sales-cases/${caseId}/actions`, {
      method: "POST",
      body,
      idempotencyKey
    });
  },

  /** 按原单查全部事件（非契约只读端点，复用同一数据范围判定）。 */
  listByOrder(orderId: number): Promise<AfterSalesCaseView[]> {
    return request<AfterSalesCaseView[]>(`/after-sales-cases/by-order/${orderId}`);
  }
};

/**
 * 正式诊断提交（`T-P202` 契约，`P6` 二轮补齐前端入口）。
 *
 * <p>此前前端**没有**创建诊断的界面，技师只能通过接口工具提交——这是一条真实的岗位断链。
 * 这里只补 UI 入口，不改变任何后端规则：诊断仍走 `POST /orders/{id}/diagnoses`，
 * `result` 仍是 `REPAIRABLE/NFF` 闭集，NFF 仍必须有证据附件且 `qcRequired=false`。
 */
export interface DiagnosisCreateInput {
  faultType: string;
  result: "REPAIRABLE" | "NFF";
  symptom?: string;
  rootCause?: string;
  suggestedAction: string;
  qcRequired: boolean;
  changeSummary?: string;
  attachmentIds?: number[];
  /** 可选：本次诊断使用了哪条 AI 采纳草稿（同事务回填，防止重复使用）。 */
  adoptionId?: number;
  expectedVersion?: number;
  requestId: string;
}

export interface DiagnosisCreated {
  revisionId: number;
  revisionNo: number;
  materialChange: boolean;
  quoteVoided: boolean;
  orderStatus: number;
  currentQuoteVersionId: number | null;
}

export const diagnosisApi = {
  create(orderId: number, body: DiagnosisCreateInput, idempotencyKey: string): Promise<DiagnosisCreated> {
    return request<DiagnosisCreated>(`/orders/${orderId}/diagnoses`, {
      method: "POST",
      body,
      idempotencyKey
    });
  }
};
