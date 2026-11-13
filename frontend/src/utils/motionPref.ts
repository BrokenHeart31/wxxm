/**
 * 每帧可安全调用的"是否减少动效"判断。
 *
 * <p>为什么单独一个文件：`motion/gsap.ts` 的同名函数每次都会读 localStorage，
 * 适合初始化，不适合 rAF 循环（60 次/秒读存储 + 新建 MediaQueryList）。
 * 这里只缓存一个 MediaQueryList，站内开关走 `html[data-reduced-motion]`，
 * 因此"系统偏好"与"用户开关"都能实时生效，且没有分配。
 */
let query: MediaQueryList | null = null;

export function reducedMotionNow(): boolean {
  if (typeof window === "undefined") {
    return true;
  }
  if (!query && typeof window.matchMedia === "function") {
    query = window.matchMedia("(prefers-reduced-motion: reduce)");
  }
  return (query?.matches ?? false) || document.documentElement.dataset.reducedMotion === "true";
}
