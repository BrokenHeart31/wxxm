/**
 * 全局滚动锁（引用计数）。
 *
 * 弹窗与抽屉可能叠加（例如抽屉里再开确认框）：直接写 body.style.overflow 会让
 * "后关闭的那个"把滚动锁提前释放。用计数保证最后一个浮层关闭时才恢复滚动。
 */
let lockCount = 0;
let previousOverflow = "";

export function lockBodyScroll(): void {
  if (typeof document === "undefined") return;
  if (lockCount === 0) {
    previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
  }
  lockCount += 1;
}

export function unlockBodyScroll(): void {
  if (typeof document === "undefined") return;
  lockCount = Math.max(0, lockCount - 1);
  if (lockCount === 0) {
    document.body.style.overflow = previousOverflow;
    previousOverflow = "";
  }
}

/** 仅供测试重置内部计数（生产代码不要调用）。 */
export function resetBodyScrollForTests(): void {
  lockCount = 0;
  previousOverflow = "";
  if (typeof document !== "undefined") {
    document.body.style.overflow = "";
  }
}
