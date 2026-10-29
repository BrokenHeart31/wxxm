import { ref } from "vue";
import { defineStore } from "pinia";

export type ToastTone = "success" | "danger" | "warning" | "info";

export interface Toast {
  id: number;
  tone: ToastTone;
  title: string;
  message?: string;
}

const SIDEBAR_KEY = "wxxm.ui.sidebarCollapsed";

/** UI 偏好与全局提示。偏好写 localStorage（非敏感），令牌绝不写这里。 */
export const useUiStore = defineStore("ui", () => {
  const sidebarCollapsed = ref(readCollapsed());
  const mobileNavOpen = ref(false);
  const toasts = ref<Toast[]>([]);
  let seq = 1;

  function readCollapsed(): boolean {
    if (typeof window === "undefined") {
      return false;
    }
    try {
      return window.localStorage.getItem(SIDEBAR_KEY) === "1";
    } catch {
      return false;
    }
  }

  function toggleSidebar(): void {
    sidebarCollapsed.value = !sidebarCollapsed.value;
    if (typeof window !== "undefined") {
      try {
        window.localStorage.setItem(SIDEBAR_KEY, sidebarCollapsed.value ? "1" : "0");
      } catch {
        // 隐私模式下 localStorage 可能不可写；偏好丢失不影响功能
      }
    }
  }

  function setMobileNav(open: boolean): void {
    mobileNavOpen.value = open;
  }

  function pushToast(tone: ToastTone, title: string, message?: string): number {
    const id = seq++;
    toasts.value = [...toasts.value, { id, tone, title, message }];
    window.setTimeout(() => dismissToast(id), 5200);
    return id;
  }

  function dismissToast(id: number): void {
    toasts.value = toasts.value.filter((toast) => toast.id !== id);
  }

  return {
    sidebarCollapsed,
    mobileNavOpen,
    toasts,
    toggleSidebar,
    setMobileNav,
    pushToast,
    dismissToast
  };
});
