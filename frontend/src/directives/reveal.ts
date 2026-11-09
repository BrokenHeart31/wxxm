/**
 * `v-reveal`：滚动进入视口时揭示元素。
 *
 * <p>为什么不用 GSAP ScrollTrigger 做全部元素：列表页可能有上百个卡片，
 * 每个都建 ScrollTrigger 会拖慢滚动。这里用一个共享 IntersectionObserver，
 * 只负责"加一个 class"，真正的过渡交给 CSS（可被 reduced-motion 整体关闭）。
 *
 * <p>用法：
 *   <div v-reveal>…</div>                 // 默认上移淡入
 *   <div v-reveal="'fade'">…</div>        // 只淡入
 *   <div v-reveal="{ index: 2 }">…</div>  // 指定 stagger 序号
 *   <div v-reveal="{ once: false }">…</div>// 离开视口后再进仍播放
 */
import type { Directive, DirectiveBinding } from "vue";

type RevealValue =
  | string
  | number
  | {
      index?: number;
      once?: boolean;
    }
  | undefined;

interface RevealState {
  once: boolean;
  revealedOnce: boolean;
}

const states = new WeakMap<HTMLElement, RevealState>();
let observer: IntersectionObserver | null = null;
let autoIndex = 0;

function resolveMount(el: HTMLElement, binding: DirectiveBinding<RevealValue>): void {
  const value = binding.value;
  let index = autoIndex++;
  let once = true;
  let kind: string | null = null;

  if (typeof value === "number") {
    index = value;
  } else if (typeof value === "string") {
    kind = value;
  } else if (value && typeof value === "object") {
    index = value.index ?? index;
    once = value.once ?? true;
  }

  el.setAttribute("data-reveal", kind ?? el.getAttribute("data-reveal") ?? "up");
  el.style.setProperty("--reveal-index", String(index % 8));
  states.set(el, { once, revealedOnce: false });

  const reveal = (): void => {
    const state = states.get(el);
    if (!state) {
      return;
    }
    el.classList.add("is-revealed");
    state.revealedOnce = true;
  };

  if (!("IntersectionObserver" in window)) {
    reveal();
    return;
  }

  if (!observer) {
    observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          const target = entry.target as HTMLElement;
          const state = states.get(target);
          if (!state) {
            continue;
          }
          if (entry.isIntersecting) {
            target.classList.add("is-revealed");
            state.revealedOnce = true;
            if (state.once) {
              observer?.unobserve(target);
            }
          } else if (!state.once && state.revealedOnce) {
            target.classList.remove("is-revealed");
          }
        }
      },
      { rootMargin: "0px 0px -8% 0px", threshold: 0.08 }
    );
  }

  // 首屏元素不要等滚动：下一帧直接进入，避免"打开页面先看到空白"
  requestAnimationFrame(() => {
    const rect = el.getBoundingClientRect();
    if (rect.top < window.innerHeight * 0.92 && rect.bottom > 0) {
      reveal();
    } else {
      observer?.observe(el);
    }
  });
}

export const reveal: Directive<HTMLElement, RevealValue> = {
  mounted(el, binding) {
    resolveMount(el, binding);
  },
  unmounted(el) {
    observer?.unobserve(el);
    states.delete(el);
  }
};

/** 根节点标记：只有在 JS 就绪时才启用"初态隐藏"，避免脚本失败导致内容永久不可见。 */
export function enableRevealMode(): void {
  if (document.documentElement.classList.contains("reveal-ready")) {
    return;
  }
  document.documentElement.classList.add("reveal-ready");
}
