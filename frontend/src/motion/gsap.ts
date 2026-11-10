/**
 * GSAP 统一入口（唯一注册点）。
 *
 * <p>为什么集中注册：插件重复注册会告警，且滚动触发器一旦在组件里各自 `new`，
 * 路由切换后极易残留（本轮验收明确要求"不得重复注册 / 明显内存泄漏"）。
 * 组件只从这里 import，卸载时用 `gsap.context()` 统一回收。
 */
import { gsap } from "gsap";
import { ScrollTrigger } from "gsap/ScrollTrigger";
import { Flip } from "gsap/Flip";

let registered = false;

export function ensureGsap(): typeof gsap {
  if (!registered && typeof window !== "undefined") {
    gsap.registerPlugin(ScrollTrigger, Flip);
    // 全局默认：动画结束不残留 transform，避免影响布局与截图
    gsap.defaults({ ease: "power3.out", duration: 0.5, overwrite: "auto" });
    registered = true;
  }
  return gsap;
}

/** 减少动态偏好：用户开关与 OS 偏好取或；所有"编排"必须先问这一句。 */
export function prefersReducedMotion(): boolean {
  if (typeof window === "undefined") {
    return false;
  }
  const manual = (() => {
    try {
      return window.localStorage.getItem("wxxm.ui.reducedMotion") === "1";
    } catch {
      return false;
    }
  })();
  return manual || (window.matchMedia ? window.matchMedia("(prefers-reduced-motion: reduce)").matches : false);
}

/** 低性能设备（核显/省电模式）判定：3D 与重动效降级。 */
export function isLowPowerDevice(): boolean {
  if (typeof navigator === "undefined") {
    return false;
  }
  const cores = navigator.hardwareConcurrency ?? 4;
  const memory = (navigator as Navigator & { deviceMemory?: number }).deviceMemory ?? 8;
  return cores <= 4 || memory <= 4;
}

export { gsap, ScrollTrigger, Flip };
