import { computed, ref } from "vue";
import { defineStore } from "pinia";
import { authApi } from "@/api/endpoints";
import { clearTokens, getTokens, setTokens } from "@/api/session";
import type { LoginUser, MeResponse, StaffUser } from "@/api/types";

export interface SessionUser {
  id: number;
  ptype: "STAFF" | "CUSTOMER";
  name: string;
  username: string | null;
  branchId: number | null;
  roles: string[];
  perms: string[];
}

function normalizeMe(me: MeResponse): SessionUser {
  if (me.ptype === "CUSTOMER") {
    return {
      id: me.customerId,
      ptype: "CUSTOMER",
      name: me.name,
      username: null,
      branchId: null,
      roles: [],
      perms: me.perms ?? []
    };
  }
  const staff = me as StaffUser;
  return {
    id: staff.id,
    ptype: "STAFF",
    name: staff.realName || staff.username,
    username: staff.username,
    branchId: staff.branchId,
    roles: (staff.roles ?? []).map((role) => (typeof role === "string" ? role : role.code)),
    perms: staff.perms ?? []
  };
}

function normalizeLogin(user: LoginUser): SessionUser {
  return {
    id: user.id,
    ptype: "STAFF",
    name: user.realName || user.username,
    username: user.username,
    branchId: user.branchId,
    roles: user.roles ?? [],
    perms: user.perms ?? []
  };
}

/**
 * 会话状态。
 *
 * - 令牌只存 sessionStorage（`api/session`）；本 store 不持久化任何凭据；
 * - `bootstrap()` 每次刷新页面先调 `/auth/me` 取**实时**权限（后端每次查库）；
 * - 权限判定只用于 UI；后端 `@PreAuthorize` 仍是最终边界。
 */
export const useAuthStore = defineStore("auth", () => {
  const user = ref<SessionUser | null>(null);
  const loading = ref(false);
  const initialized = ref(false);

  const isAuthenticated = computed(() => !!user.value && !!getTokens());
  const isStaff = computed(() => user.value?.ptype === "STAFF");
  const perms = computed(() => user.value?.perms ?? []);
  const roles = computed(() => user.value?.roles ?? []);
  const displayName = computed(() => user.value?.name ?? "未登录");

  async function login(username: string, password: string): Promise<void> {
    loading.value = true;
    try {
      const response = await authApi.login(username, password);
      setTokens({ accessToken: response.accessToken, refreshToken: response.refreshToken });
      user.value = normalizeLogin(response.user);
      initialized.value = true;
    } finally {
      loading.value = false;
    }
  }

  /** 刷新页面后恢复会话；任何失败都清空本地令牌（不把过期令牌留在 storage）。 */
  async function bootstrap(): Promise<boolean> {
    if (initialized.value) {
      return !!user.value;
    }
    if (!getTokens()) {
      initialized.value = true;
      return false;
    }
    loading.value = true;
    try {
      const me = await authApi.me();
      user.value = normalizeMe(me);
      return true;
    } catch {
      clearTokens();
      user.value = null;
      return false;
    } finally {
      initialized.value = true;
      loading.value = false;
    }
  }

  async function logout(): Promise<void> {
    try {
      if (getTokens()) {
        await authApi.logout();
      }
    } catch {
      // 登出失败也必须清本地会话（服务端无状态令牌，本地清除即离开 UI）
    } finally {
      clearTokens();
      user.value = null;
      initialized.value = true;
    }
  }

  function hasPerm(code: string): boolean {
    return !!user.value?.perms.includes(code);
  }

  function hasAnyPerm(codes: readonly string[]): boolean {
    return codes.length === 0 || codes.some((code) => hasPerm(code));
  }

  function clear(): void {
    clearTokens();
    user.value = null;
  }

  return {
    user,
    loading,
    initialized,
    isAuthenticated,
    isStaff,
    perms,
    roles,
    displayName,
    login,
    bootstrap,
    logout,
    hasPerm,
    hasAnyPerm,
    clear
  };
});
