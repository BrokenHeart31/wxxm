import { request } from "./client";
import type { PageResult, RoleItem } from "./types";

/**
 * 系统管理（`P6` 第一轮）。
 *
 * 与后端 `com.wxxm.vo.admin.AdminViews` 一一对应；字段只增不减。
 * 所有写操作都返回"更新后的账户视图"，前端不需要二次拉取。
 */

export interface AdminUserView {
  id: number;
  username: string;
  realName: string | null;
  phoneMasked: string | null;
  branchId: number;
  branchName: string;
  status: number;
  statusLabel: string;
  roles: string[];
  roleNames: string[];
  lastLoginAt: string | null;
  lastLoginIp: string | null;
  createdAt: string | null;
  updatedAt: string | null;
  self: boolean;
}

export interface AdminRoleView {
  code: string;
  name: string;
  status: number;
  staffCount: number;
  permCount: number;
  permissions: string[];
  menus: string[];
}

export interface AdminBranchView {
  id: number;
  code: string;
  name: string;
  status: number;
  staffCount: number;
  roleCounts: Record<string, number>;
}

export interface AdminPermissionItem {
  code: string;
  name: string;
}

export interface AdminPermissionGroup {
  module: string;
  items: AdminPermissionItem[];
}

export interface AdminAuditView {
  id: number;
  occurredAt: string;
  actor: string;
  actorRoles: string | null;
  action: string;
  targetType: string | null;
  targetId: string | null;
  branchId: number | null;
  result: "OK" | "DENIED" | "FAILED" | string;
  traceId: string | null;
  ip: string | null;
  detail: Record<string, unknown>;
}

export interface AdminOverview {
  usersTotal: number;
  usersActive: number;
  usersDisabled: number;
  roles: number;
  branches: number;
  auditToday: number;
  cloudCallsToday: number;
  assistantConversations: number;
}

export interface AdminRuntime {
  dbSchema: string;
  dbUser: string;
  schemaVersion: string | null;
  storageProvider: string;
  storageRoot: string;
  storageWritable: boolean;
  scanProvider: string;
  embeddingProvider: string;
  embeddingModel: string;
  embeddingDimension: number;
  chatProvider: string;
  chatModel: string;
  cloudConfigured: boolean;
  cloudEnabled: boolean;
  routingMode: string;
  allowCloudFallback: boolean;
}

export interface AdminConfigItem {
  key: string;
  label: string;
  value: string;
  state: "READY" | "MISSING" | "WARNING" | "INFO" | string;
  sensitive: boolean;
  restartRequired: boolean;
  note: string | null;
}

export interface AdminSystemView {
  runtime: AdminRuntime;
  config: AdminConfigItem[];
  notices: string[];
}

export interface AdminUserQuery {
  keyword?: string;
  roleCode?: string;
  branchId?: number;
  status?: number;
  current?: number;
  size?: number;
}

export interface AdminAuditQuery {
  actor?: string;
  action?: string;
  result?: string;
  targetType?: string;
  from?: string;
  to?: string;
  current?: number;
  size?: number;
}

function queryString(params: object): Record<string, string | number | undefined> {
  const out: Record<string, string | number | undefined> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === "") {
      continue;
    }
    out[key] = value as string | number;
  }
  return out;
}

export const adminApi = {
  users(params: AdminUserQuery): Promise<PageResult<AdminUserView>> {
    return request<PageResult<AdminUserView>>("/admin/users", { query: queryString(params) });
  },
  user(id: number): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}`);
  },
  createUser(body: {
    username: string;
    realName: string;
    phone?: string;
    branchId: number;
    roleCodes: string[];
    password: string;
  }): Promise<AdminUserView> {
    return request<AdminUserView>("/admin/users", { method: "POST", body });
  },
  updateUser(id: number, body: { realName: string; phone?: string; branchId: number }): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}`, { method: "PATCH", body });
  },
  setStatus(id: number, enabled: boolean): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}/status`, { method: "PUT", body: { enabled } });
  },
  setRoles(id: number, roleCodes: string[]): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}/roles`, { method: "PUT", body: { roleCodes } });
  },
  resetPassword(id: number, newPassword: string): Promise<{ reset: boolean }> {
    return request<{ reset: boolean }>(`/admin/users/${id}/password-reset`, {
      method: "POST",
      body: { newPassword }
    });
  },

  roles(): Promise<AdminRoleView[]> {
    return request<AdminRoleView[]>("/admin/roles");
  },
  permissions(): Promise<AdminPermissionGroup[]> {
    return request<AdminPermissionGroup[]>("/admin/permissions");
  },

  branches(): Promise<AdminBranchView[]> {
    return request<AdminBranchView[]>("/admin/branches");
  },
  branchUsers(id: number): Promise<PageResult<AdminUserView>> {
    return request<PageResult<AdminUserView>>(`/admin/branches/${id}/users`, { query: { current: 1, size: 100 } });
  },

  auditLogs(params: AdminAuditQuery): Promise<PageResult<AdminAuditView>> {
    return request<PageResult<AdminAuditView>>("/admin/audit-logs", { query: queryString(params) });
  },

  overview(): Promise<AdminOverview> {
    return request<AdminOverview>("/admin/system/overview");
  },
  system(): Promise<AdminSystemView> {
    return request<AdminSystemView>("/admin/system/status");
  }
};

/** 角色码 -> 中文名（页面多处用到；缺失时回退到码本身）。 */
export function roleLabel(roles: RoleItem[] | undefined, code: string): string {
  return roles?.find((role) => role.code === code)?.name ?? code;
}
