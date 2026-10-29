import { describe, expect, it } from "vitest";
import { can, canAll, canAny, missingPermissionMessage } from "@/utils/permission";

describe("permission helpers", () => {
  const perms = ["order:read", "part:read"];

  it("can() 只认完整权限码，不做前缀匹配", () => {
    expect(can(perms, "order:read")).toBe(true);
    expect(can(perms, "order:rea")).toBe(false);
    expect(can(perms, "order:read:self")).toBe(false);
    expect(can(null, "order:read")).toBe(false);
  });

  it("canAny / canAll 的分支语义", () => {
    expect(canAny(perms, ["part:read", "qc:inspect"])).toBe(true);
    expect(canAny(perms, [])).toBe(true);
    expect(canAll(perms, ["order:read", "part:read"])).toBe(true);
    expect(canAll(perms, ["order:read", "qc:inspect"])).toBe(false);
  });

  it("无权限文案列出全部缺失码", () => {
    expect(missingPermissionMessage(["a", "b"])).toContain("a / b");
  });
});
