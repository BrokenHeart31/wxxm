import type { Directive, DirectiveBinding } from "vue";
import { useAuthStore } from "@/stores/auth";

/**
 * 权限指令（AGENTS §8.5）：**只负责显隐**，后端授权仍是最终边界。
 *
 * 用法：`v-permission="'report:issue'"` 或 `v-permission="['order:read','order:update']"`（任一满足）。
 * 不用 `remove()`：权限变化/组件复用时可以恢复显示；用 display + aria-hidden 隐藏。
 */
function apply(el: HTMLElement, binding: DirectiveBinding<string | string[]>): void {
  const auth = useAuthStore();
  const codes = Array.isArray(binding.value) ? binding.value : [binding.value];
  const allowed = auth.hasAnyPerm(codes.filter((code) => !!code));
  if (allowed) {
    el.style.removeProperty("display");
    el.removeAttribute("aria-hidden");
  } else {
    el.style.display = "none";
    el.setAttribute("aria-hidden", "true");
  }
}

export const permission: Directive<HTMLElement, string | string[]> = {
  mounted(el, binding) {
    apply(el, binding);
  },
  updated(el, binding) {
    apply(el, binding);
  }
};
