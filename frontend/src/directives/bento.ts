/**
 * `v-bento`：给任意容器套上 Bento 表面（边缘光 + 光标聚光 + 点击涟漪）。
 *
 * <p>**为什么是指令而不是组件**：本项目的容器已经有语义（`<section class="card">`、
 * `<article class="stat">`、`<details>`），换成 `<BentoCard>` 会把语义、类名与 e2e 选择器
 * 全部推倒重来。指令只追加两个 `aria-hidden` 的光效图层并写自定义属性，
 * DOM 结构、可访问性树、既有 CSS 一律不动。
 *
 * <p>用法：
 *   `<section class="card" v-bento>…</section>`
 *   `<section class="card" v-bento="{ spot: 420, wave: false }">…</section>`
 *
 * <p>色调不在这里传：调用方在自己的 scoped 样式里写 `--bento-glow-rgb: r, g, b` 即可，
 * 这样"状态色 → 辉光色"和"状态色 → 文字色"永远在同一处维护。
 */
import type { Directive } from "vue";
import { attachBento, type BentoController, type BentoOptions } from "@/motion/bentoEngine";

const controllers = new WeakMap<HTMLElement, BentoController>();

function sameOptions(a: BentoOptions | null | undefined, b: BentoOptions | null | undefined): boolean {
  return (a?.spot ?? 0) === (b?.spot ?? 0) && (a?.wave ?? true) === (b?.wave ?? true);
}

export const bento: Directive<HTMLElement, BentoOptions | undefined> = {
  mounted(el, binding) {
    controllers.set(el, attachBento(el, binding.value));
  },
  updated(el, binding) {
    // 内联对象字面量每次渲染都是新引用，不能按引用比较，否则会反复重建图层。
    if (sameOptions(binding.value, binding.oldValue)) {
      return;
    }
    const controller = controllers.get(el);
    if (controller) {
      controller.update(binding.value);
    } else {
      controllers.set(el, attachBento(el, binding.value));
    }
  },
  unmounted(el) {
    controllers.get(el)?.detach();
    controllers.delete(el);
  }
};
