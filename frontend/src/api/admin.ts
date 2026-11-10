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
  /**
   * 行版本（V18）：编辑资料/改角色时必须原样回传为 `expectedVersion`。
   * 与库内不一致 → 409（有人先改了），前端应刷新后重试而不是继续覆盖。
   */
  version: number;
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
  /** 未结束工单数（停用前置）。 */
  pendingOrders: number;
  /** 历史工单总数。 */
  totalOrders: number;
}

/** 角色授权变更预览（`T-P615`）。 */
export interface AdminRolePermissionPreview {
  roleCode: string;
  roleName: string;
  currentVersion: number;
  current: string[];
  next: string[];
  added: string[];
  removed: string[];
  affectedUsers: number;
  warnings: string[];
}

export interface AdminRolePermissionResult {
  roleCode: string;
  version: number;
  added: string[];
  removed: string[];
  affectedUsers: number;
  message: string;
}

/** 运行期配置项（`T-P616`）。 */
export interface AdminRuntimeConfig {
  key: string;
  group: string;
  label: string;
  description: string | null;
  valueType: "STRING" | "INT" | "BOOL" | "ENUM" | string;
  value: string;
  defaultValue: string | null;
  enumValues: string[];
  minValue: number | null;
  maxValue: number | null;
  version: number;
  restartRequired: boolean;
  source: "DB" | "ENV" | "DEFAULT" | string;
  updatedBy: string | null;
  updatedAt: string | null;
  editable: boolean;
  /** 部署配置里该键的值（ENV）；解释"环境变量为什么没生效"用。 */
  deploymentValue: string | null;
  /** 部署值与当前生效值是否不同（配置中心已接管时为 true）。 */
  deploymentDiffers: boolean;
}

export interface AdminConfigHistory {
  id: number;
  configKey: string;
  action: "UPDATE" | "ROLLBACK" | "RESET" | string;
  oldValue: string | null;
  newValue: string;
  oldVersion: number | null;
  newVersion: number;
  changedBy: string;
  changedAt: string | null;
  reason: string | null;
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

/** 系统管理首页（`ROUND-2` / 2.2）。 */
export interface AdminHomeCore {
  staffActive: number;
  branchName: string | null;
  ordersToday: number;
  exceptions: number;
}

export interface AdminManageItem {
  title: string;
  detail: string;
  tone: "info" | "warning" | "danger" | "neutral";
  route: string | null;
  actionLabel: string | null;
}

export interface AdminHealthItem {
  key: string;
  label: string;
  status: "ONLINE" | "OFFLINE" | "UNCONFIGURED" | "DISABLED";
  statusLabel: string;
  detail: string | null;
  route: string | null;
}

export interface AdminHome {
  core: AdminHomeCore;
  manage: AdminManageItem[];
  health: AdminHealthItem[];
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
  updateUser(
    id: number,
    body: { realName: string; phone?: string; branchId: number; expectedVersion: number }
  ): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}`, { method: "PATCH", body });
  },
  setStatus(id: number, enabled: boolean): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}/status`, { method: "PUT", body: { enabled } });
  },
  setRoles(id: number, roleCodes: string[], expectedVersion: number): Promise<AdminUserView> {
    return request<AdminUserView>(`/admin/users/${id}/roles`, {
      method: "PUT",
      body: { roleCodes, expectedVersion }
    });
  },
  resetPassword(id: number, newPassword: string): Promise<{ reset: boolean }> {
    return request<{ reset: boolean }>(`/admin/users/${id}/password-reset`, {
      method: "POST",
      body: { newPassword }
    });
  },
  /** 强制下线（只换代次，不停用账号）：对方下一次请求即 401。 */
  revokeSessions(id: number): Promise<{ revoked: boolean }> {
    return request<{ revoked: boolean }>(`/admin/users/${id}/revoke-sessions`, { method: "POST" });
  },

  roles(): Promise<AdminRoleView[]> {
    return request<AdminRoleView[]>("/admin/roles");
  },
  permissions(): Promise<AdminPermissionGroup[]> {
    return request<AdminPermissionGroup[]>("/admin/permissions");
  },
  /** 差异预览：不改库，返回 added/removed 与影响人数。 */
  previewRolePermissions(code: string, permCodes: string[]): Promise<AdminRolePermissionPreview> {
    return request<AdminRolePermissionPreview>(`/admin/roles/${code}/permissions/preview`, {
      method: "POST",
      body: { permCodes }
    });
  },
  updateRolePermissions(
    code: string,
    body: { permCodes: string[]; expectedVersion: number; reason: string }
  ): Promise<AdminRolePermissionResult> {
    return request<AdminRolePermissionResult>(`/admin/roles/${code}/permissions`, { method: "PUT", body });
  },

  branches(): Promise<AdminBranchView[]> {
    return request<AdminBranchView[]>("/admin/branches");
  },
  branchUsers(id: number): Promise<PageResult<AdminUserView>> {
    return request<PageResult<AdminUserView>>(`/admin/branches/${id}/users`, { query: { current: 1, size: 100 } });
  },
  createBranch(body: { code: string; name: string }): Promise<AdminBranchView> {
    return request<AdminBranchView>("/admin/branches", { method: "POST", body });
  },
  renameBranch(id: number, name: string): Promise<AdminBranchView> {
    return request<AdminBranchView>(`/admin/branches/${id}`, { method: "PATCH", body: { name } });
  },
  setBranchStatus(id: number, enabled: boolean, reason?: string): Promise<AdminBranchView> {
    return request<AdminBranchView>(`/admin/branches/${id}/status`, {
      method: "PUT",
      body: { enabled, reason }
    });
  },

  configs(): Promise<AdminRuntimeConfig[]> {
    return request<AdminRuntimeConfig[]>("/admin/config");
  },
  configHistory(key: string): Promise<AdminConfigHistory[]> {
    return request<AdminConfigHistory[]>(`/admin/config/${encodeURIComponent(key)}/history`);
  },
  updateConfig(key: string, body: { value: string; expectedVersion: number; reason: string }): Promise<AdminRuntimeConfig> {
    return request<AdminRuntimeConfig>(`/admin/config/${encodeURIComponent(key)}`, { method: "PUT", body });
  },
  rollbackConfig(key: string, body: { targetVersion: number; reason: string }): Promise<AdminRuntimeConfig> {
    return request<AdminRuntimeConfig>(`/admin/config/${encodeURIComponent(key)}/rollback`, {
      method: "POST",
      body
    });
  },

  auditLogs(params: AdminAuditQuery): Promise<PageResult<AdminAuditView>> {
    return request<PageResult<AdminAuditView>>("/admin/audit-logs", { query: queryString(params) });
  },

  overview(): Promise<AdminOverview> {
    return request<AdminOverview>("/admin/system/overview");
  },
  /** 系统管理首页（核心状态 / 管理事项 / 系统健康）。 */
  home(): Promise<AdminHome> {
    return request<AdminHome>("/admin/system/home");
  },
  system(): Promise<AdminSystemView> {
    return request<AdminSystemView>("/admin/system/status");
  }
};

/** 角色码 -> 中文名（页面多处用到；缺失时回退到码本身）。 */
export function roleLabel(roles: RoleItem[] | undefined, code: string): string {
  return roles?.find((role) => role.code === code)?.name ?? code;
}
