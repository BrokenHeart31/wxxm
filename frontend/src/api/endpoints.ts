import { postPublic, request, type Query } from "./client";
import type {
  ActionResponse,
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
  TokenPair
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

/** 工单。 */
export const orderApi = {
  list(query: OrderQuery): Promise<PageResult<OrderListItem>> {
    return request<PageResult<OrderListItem>>("/orders", { query });
  },
  detail(orderId: number): Promise<OrderDetail> {
    return request<OrderDetail>(`/orders/${orderId}`);
  },
  timeline(orderId: number, query: { current?: number; size?: number; eventType?: number[] }): Promise<PageResult<TimelineItem>> {
    return request<PageResult<TimelineItem>>(`/orders/${orderId}/timeline`, { query });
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
  }
};

export interface PartQuery extends Query {
  current?: number;
  size?: number;
  keyword?: string;
  status?: number;
}

/** 配件与库存。 */
export const partApi = {
  list(query: PartQuery): Promise<PageResult<PartItem>> {
    return request<PageResult<PartItem>>("/parts", { query });
  },
  stock(partId: number): Promise<PartStockView> {
    return request<PartStockView>(`/parts/${partId}/stock`);
  }
};

/** 主数据。 */
export const masterDataApi = {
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
