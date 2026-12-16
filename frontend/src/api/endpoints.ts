import type { DeviceKind } from "@/utils/deviceKind";
import { postPublic, request, requestBlob, type Query } from "./client";
import type {
  ActionResponse,
  AttachmentUploadResult,
  CustomerItem,
  DeviceItem,
  LoginResponse,
  MeResponse,
  OrderDetail,
  OrderListItem,
  PageResult,
  PartItem,
  PartStockView,
  QuoteVersion,
  ReportDetail,
  TimelineItem,
  TokenPair,
  WarrantyDecision,
  WarrantyDecisionResult,
  WarrantyEvaluation
} from "./types";

/** 认证。 */
export const authApi = {
  login(username: string, password: string): Promise<LoginResponse> {
    return postPublic<LoginResponse>("/auth/login", { username, password });
  },
  me(): Promise<MeResponse> {
    return request<MeResponse>("/auth/me");
  },
  logout(): Promise<void> {
    return request<void>("/auth/logout", { method: "POST", body: {} });
  },
  refresh(refreshToken: string): Promise<TokenPair> {
    return postPublic<TokenPair>("/auth/refresh", { refreshToken });
  }
};

export interface OrderQuery extends Query {
  current?: number;
  size?: number;
  status?: number[];
  customerId?: number;
  deviceSn?: string;
  orderNo?: string;
  createdFrom?: string;
  createdTo?: string;
  branchId?: number;
}

/** 建单请求体（字段与后端 `CREATE_ALLOWED` 一一对应，多一个字段就是 400）。 */
export interface CreateOrderPayload {
  /** 已存在客户，与 `customer` 二选一。 */
  customerId?: number;
  customer?: { name: string; phone: string };
  device: {
    brand: string;
    model: string;
    sn: string;
    deviceKind?: DeviceKind;
    purchaseDate?: string;
    purchaseChannel?: string;
    warrantyMonths?: number;
  };
  faultDesc: string;
  requestId: string;
}

export interface CreateOrderResult {
  orderId: number;
  orderNo: string;
  statusLabel: string;
  statusDisplayName: string;
  statusCode: number;
  version: number;
  allowedActions: string[];
}

/** 工单。 */
export const orderApi = {
  /**
   * 建单（`POST /orders`）。
   *
   * <p>客户二选一：`customerId`（已有客户）或 `customer{name,phone}`（现场新客户，
   * 后端按手机号去重后创建）。设备必填，`sn` 命中活跃设备时会校验是否属于同一客户。
   */
  create(body: CreateOrderPayload, idempotencyKey: string): Promise<CreateOrderResult> {
    return request<CreateOrderResult>("/orders", { method: "POST", body, idempotencyKey });
  },
  updateDevice(orderId: number, body: { expectedVersion: number; device: { model: string; deviceKind: DeviceKind }; requestId: string }, idempotencyKey: string): Promise<{ version: number }> {
    return request(`/orders/${orderId}`, { method: "PATCH", body, idempotencyKey });
  },
  list(query: OrderQuery): Promise<PageResult<OrderListItem>> {
    return request<PageResult<OrderListItem>>("/orders", { query });
  },
  detail(orderId: number): Promise<OrderDetail> {
    return request<OrderDetail>(`/orders/${orderId}`);
  },
  timeline(orderId: number, query: { current?: number; size?: number; eventType?: number[]; action?: string }): Promise<PageResult<TimelineItem>> {
    return request<PageResult<TimelineItem>>(`/orders/${orderId}/timeline`, { query });
  },
  evaluateWarranty(orderId: number): Promise<WarrantyEvaluation> {
    return request<WarrantyEvaluation>(`/orders/${orderId}/warranty-evaluations`, { method: "POST", body: {} });
  },
  decideWarranty(
    orderId: number,
    body: { decision: WarrantyDecision; reason: string; expectedVersion: number; requestId: string; approvalId?: number; evidenceAttachmentIds?: number[] },
    idempotencyKey: string
  ): Promise<WarrantyDecisionResult> {
    return request<WarrantyDecisionResult>(`/orders/${orderId}/warranty-decisions`, { method: "POST", body, idempotencyKey });
  },
  reviewNoFault(orderId: number, decision: "APPROVED" | "REJECTED", comment: string): Promise<{ approvalId: number }> {
    return request("/approvals", { method: "POST", body: { bizType: 1, bizId: orderId, decision, comment } });
  },
  approveWarrantyWaiver(orderId: number, comment: string): Promise<{ approvalId: number }> {
    return request<{ approvalId: number }>("/approvals", {
      method: "POST", body: { bizType: 4, bizId: orderId, decision: "APPROVED", comment }
    });
  },
  quotes(orderId: number, query: { current?: number; size?: number }): Promise<PageResult<QuoteVersion>> {
    return request<PageResult<QuoteVersion>>(`/orders/${orderId}/quotes`, { query });
  },
  action(
    orderId: number,
    body: { action: string; expectedVersion: number; payload: Record<string, unknown>; requestId: string },
    idempotencyKey: string
  ): Promise<ActionResponse> {
    return request<ActionResponse>(`/orders/${orderId}/actions`, {
      method: "POST",
      body,
      idempotencyKey
    });
  },
  /** 本单故障部件（`ROUND-2` / 2.1）。 */
  faultParts(orderId: number): Promise<FaultPartItem[]> {
    return request<FaultPartItem[]>(`/orders/${orderId}/fault-parts`);
  },
  /** 标记故障部件（幂等，返回最新清单）。 */
  markFaultPart(
    orderId: number,
    body: { partId: string; partName: string; deviceKind: string; note?: string | null }
  ): Promise<FaultPartItem[]> {
    return request<FaultPartItem[]>(`/orders/${orderId}/fault-parts`, { method: "POST", body });
  },
  /** 取消标记（幂等）。 */
  unmarkFaultPart(orderId: number, partId: string): Promise<FaultPartItem[]> {
    return request<FaultPartItem[]>(`/orders/${orderId}/fault-parts/${encodeURIComponent(partId)}`, {
      method: "DELETE"
    });
  }
};

/** 故障部件（结构部件 ↔ 工单）。 */
export interface FaultPartItem {
  partId: string;
  partName: string;
  deviceKind: string;
  note: string | null;
  createdBy: string;
  createdAt: string;
}

export interface PartQuery extends Query {
  current?: number;
  size?: number;
  keyword?: string;
  status?: number;
  deviceKind?: DeviceKind;
  category?: string;
  orderId?: number;
  settlement?: boolean;
}

/** 配件与库存。 */
export const partApi = {
  receive(body: Record<string, string>, idempotencyKey: string): Promise<{ partId: number; qtyOnHand: string; receiptNo: string }> {
    return request("/parts/receipts", { method: "POST", body, idempotencyKey });
  },
  list(query: PartQuery): Promise<PageResult<PartItem>> {
    return request<PageResult<PartItem>>("/parts", { query });
  },
  async stocks(ids: number[]): Promise<Map<number, PartStockView>> {
    if (!ids.length) return new Map();
    const rows = await request<PartStockView[]>("/parts/stocks", { query: { ids: ids.join(",") } });
    return new Map(rows.map((row) => [row.partId, row]));
  },
  stock(partId: number): Promise<PartStockView> {
    return request<PartStockView>(`/parts/${partId}/stock`);
  }
};

/** 主数据。 */
export interface DeviceModelMatch {
  count: number;
  deviceKind: DeviceKind | null;
}

export const masterDataApi = {
  deviceModelMatch(brand: string, model: string): Promise<DeviceModelMatch> {
    return request("/devices/model-match", { query: { brand, model } });
  },
  customers(query: { current?: number; size?: number; keyword?: string; phone?: string }): Promise<PageResult<CustomerItem>> {
    return request<PageResult<CustomerItem>>("/customers", { query });
  },
  devices(query: {
    current?: number;
    size?: number;
    sn?: string;
    customerId?: number;
    brand?: string;
  }): Promise<PageResult<DeviceItem>> {
    return request<PageResult<DeviceItem>>("/devices", { query });
  }
};

/** 报告。 */
export const reportApi = {
  detail(reportId: number): Promise<ReportDetail> {
    return request<ReportDetail>(`/reports/${reportId}`);
  },
  /** 返回完整 HTML 文档（只读快照渲染）；用 sandbox iframe 展示，绝不 v-html 注入主文档。 */
  content(reportId: number): Promise<string> {
    return request<string>(`/reports/${reportId}/content`, { rawText: true });
  },
  issue(orderId: number, reportId: number, idempotencyKey: string): Promise<unknown> {
    return request<unknown>(`/orders/${orderId}/reports/${reportId}/issue`, {
      method: "POST",
      body: {},
      idempotencyKey
    });
  }
};

/**
 * 附件（`T-P310`）。
 *
 * <p>**下载不走 `<a href>`**：令牌在 `sessionStorage`，直连 URL 不带 `Authorization`，
 * 而"把令牌拼进 URL"会把凭据写进历史与 Referer（明确禁止）。因此统一用 `requestBlob` 取回再触发保存。
 */
export const attachmentApi = {
  upload(file: File, bizType: number, bizId?: number): Promise<AttachmentUploadResult> {
    const form = new FormData();
    form.append("file", file);
    form.append("bizType", String(bizType));
    if (bizId !== undefined && bizId !== null) {
      form.append("bizId", String(bizId));
    }
    return request<AttachmentUploadResult>("/attachments", { method: "POST", body: form });
  },
  fetch(attachmentId: number, inline = false): Promise<{ blob: Blob; fileName: string }> {
    return requestBlob(`/attachments/${attachmentId}${inline ? "?inline=true" : ""}`);
  }
};
