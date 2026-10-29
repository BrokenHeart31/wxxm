/** 前端权限判定：只用于显隐与交互，**后端授权仍是最终边界**。 */

export function can(perms: readonly string[] | null | undefined, code: string): boolean {
  return !!perms && perms.includes(code);
}

export function canAny(perms: readonly string[] | null | undefined, codes: readonly string[]): boolean {
  // 空权限列表 = 不要求权限（路由 meta.perms=[] 的约定）；与 canAll 的空集语义保持一致。
  return codes.length === 0 || (!!perms && codes.some((code) => perms.includes(code)));
}

export function canAll(perms: readonly string[] | null | undefined, codes: readonly string[]): boolean {
  return !!perms && codes.every((code) => perms.includes(code));
}

/** 缺少权限时的统一文案（页面用它渲染"无权限"态，而不是"加载失败"）。 */
export function missingPermissionMessage(codes: readonly string[]): string {
  return `当前账号缺少权限：${codes.join(" / ")}`;
}
