/**
 * 交互微动效（全部可关闭、全部可卸载）。
 *
 * <p>三个能力：
 * - `useCountUp`：数字滚动（Dashboard KPI）；reduced-motion 下直接显示终值。
 * - `useTilt`：卡片 3D 倾斜（精确指针设备）；触摸设备与 reduced-motion 直接跳过。
 * - `useMagnetic`：按钮/主 CTA 的磁吸位移，位移量受边界约束（1/3 规则）。
 */
import { onBeforeUnmount, onMounted, ref, watch, type Ref } from "vue";
import { ensureGsap, prefersReducedMotion } from "./gsap";

/** 数字滚动：返回展示字符串。`format` 保证千分位/小数与前缀一致。 */
export function useCountUp(
  target: Ref<number>,
  options: { duration?: number; format?: (value: number) => string; start?: boolean } = {}
): Ref<string> {
  const format = options.format ?? ((value: number) => Math.round(value).toLocaleString("zh-CN"));
  const display = ref(format(target.value));
  const gsap = ensureGsap();
  const state = { value: 0 };
  let tween: ReturnType<typeof gsap.to> | null = null;

  function run(to: number): void {
    if (prefersReducedMotion()) {
      state.value = to;
      display.value = format(to);
      return;
    }
    tween?.kill();
    tween = gsap.to(state, {
      value: to,
      duration: options.duration ?? 1.05,
      ease: "power2.out",
      overwrite: true,
      onUpdate: () => {
        display.value = format(state.value);
      }
    });
  }

  onMounted(() => {
    if (options.start === false) {
      return;
    }
    run(target.value);
  });

  // 首帧时接口还没回来（target=0），数据到达必须重新播放，否则数字永远停在 0。
  watch(target, (value) => run(value));

  onBeforeUnmount(() => {
    tween?.kill();
    tween = null;
  });

  return display;
}

/** 卡片倾斜：CSS 变量驱动，不改布局；指针离开回正。 */
export function useTilt(
  element: Ref<HTMLElement | null>,
  options: { max?: number; scale?: number } = {}
): void {
  const max = options.max ?? 4.5;
  let frame = 0;

  function onMove(event: PointerEvent): void {
    const node = element.value;
    if (!node || prefersReducedMotion() || event.pointerType === "touch") {
      return;
    }
    cancelAnimationFrame(frame);
    frame = requestAnimationFrame(() => {
      const rect = node.getBoundingClientRect();
      const px = (event.clientX - rect.left) / rect.width - 0.5;
      const py = (event.clientY - rect.top) / rect.height - 0.5;
      node.style.setProperty("--tilt-x", `${(-py * max).toFixed(2)}deg`);
      node.style.setProperty("--tilt-y", `${(px * max).toFixed(2)}deg`);
      node.style.setProperty("--tilt-lift", "1");
    });
  }

  function reset(): void {
    const node = element.value;
    if (!node) {
      return;
    }
    node.style.setProperty("--tilt-x", "0deg");
    node.style.setProperty("--tilt-y", "0deg");
    node.style.setProperty("--tilt-lift", "0");
  }

  onMounted(() => {
    const node = element.value;
    if (!node || prefersReducedMotion()) {
      return;
    }
    node.addEventListener("pointermove", onMove);
    node.addEventListener("pointerleave", reset);
  });

  onBeforeUnmount(() => {
    const node = element.value;
    cancelAnimationFrame(frame);
    node?.removeEventListener("pointermove", onMove);
    node?.removeEventListener("pointerleave", reset);
  });
}

/** 磁吸：按钮朝指针方向轻微移动（最多 4px），松开回到原处。 */
export function useMagnetic(element: Ref<HTMLElement | null>, strength = 0.22): void {
  function onMove(event: PointerEvent): void {
    const node = element.value;
    if (!node || prefersReducedMotion() || event.pointerType === "touch") {
      return;
    }
    const rect = node.getBoundingClientRect();
    const x = Math.max(-4, Math.min(4, (event.clientX - (rect.left + rect.width / 2)) * strength));
    const y = Math.max(-3, Math.min(3, (event.clientY - (rect.top + rect.height / 2)) * strength));
    node.style.transform = `translate3d(${x.toFixed(1)}px, ${y.toFixed(1)}px, 0)`;
  }

  function reset(): void {
    const node = element.value;
    if (!node) {
      return;
    }
    node.style.transform = "";
  }

  onMounted(() => {
    const node = element.value;
    node?.addEventListener("pointermove", onMove);
    node?.addEventListener("pointerleave", reset);
  });

  onBeforeUnmount(() => {
    const node = element.value;
    node?.removeEventListener("pointermove", onMove);
    node?.removeEventListener("pointerleave", reset);
  });
}
