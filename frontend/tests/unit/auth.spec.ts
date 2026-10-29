import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { useAuthStore } from "@/stores/auth";
import { getTokens, setTokens } from "@/api/session";

vi.mock("@/api/endpoints", () => ({
  authApi: {
    login: vi.fn(),
    me: vi.fn(),
    logout: vi.fn(),
    refresh: vi.fn()
  }
}));

import { authApi } from "@/api/endpoints";

const mockedLogin = vi.mocked(authApi.login);
const mockedMe = vi.mocked(authApi.me);
const mockedLogout = vi.mocked(authApi.logout);

describe("auth store", () => {
  beforeEach(() => {
    sessionStorage.clear();
    setActivePinia(createPinia());
    vi.clearAllMocks();
  });

  it("登录后写入 sessionStorage 令牌并生成会话用户", async () => {
    mockedLogin.mockResolvedValue({
      accessToken: "a",
      refreshToken: "r",
      expiresIn: 1800,
      user: { id: 1, username: "admin", realName: "管理员", branchId: 1, roles: ["ADMIN"], perms: ["order:read"] }
    });
    const auth = useAuthStore();
    await auth.login("admin", "secret");

    expect(getTokens()).toEqual({ accessToken: "a", refreshToken: "r" });
    expect(auth.displayName).toBe("管理员");
    expect(auth.hasPerm("order:read")).toBe(true);
    expect(auth.hasPerm("part:read")).toBe(false);
  });

  it("bootstrap 用 /auth/me 的实时权限并兼容 roles 对象", async () => {
    setTokens({ accessToken: "a", refreshToken: "r" });
    mockedMe.mockResolvedValue({
      ptype: "STAFF",
      id: 9,
      username: "tech01",
      realName: null,
      branchId: 1,
      roles: [{ code: "TECH", name: "技师" }],
      perms: ["order:read", "diagnosis:write"]
    });
    const auth = useAuthStore();
    expect(await auth.bootstrap()).toBe(true);
    expect(auth.roles).toEqual(["TECH"]);
    expect(auth.displayName).toBe("tech01");
    expect(auth.hasAnyPerm(["order:read", "qc:inspect"])).toBe(true);
  });

  it("bootstrap 失败时清空令牌且不保留半登录状态", async () => {
    setTokens({ accessToken: "a", refreshToken: "r" });
    mockedMe.mockRejectedValue(new Error("expired"));
    const auth = useAuthStore();
    expect(await auth.bootstrap()).toBe(false);
    expect(getTokens()).toBeNull();
    expect(auth.user).toBeNull();
  });

  it("登出即使接口失败也清本地会话", async () => {
    mockedLogout.mockRejectedValue(new Error("network"));
    setTokens({ accessToken: "a", refreshToken: "r" });
    const auth = useAuthStore();
    await auth.logout();
    expect(getTokens()).toBeNull();
    expect(auth.user).toBeNull();
  });
});
