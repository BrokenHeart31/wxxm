<script setup lang="ts">
/**
 * 主按钮。
 *
 * <p><b>本轮变化</b>：底座换成 `StarBorder`——边框上有一颗沿轮廓匀速跑的光点，
 * 悬停时从指针落点起亮、点击时向两侧扩散一圈。底色/尺寸/语义仍由本组件负责，
 * 因此全站既有调用无需改动即可获得新交互。
 *
 * <p><b>为什么 `link` 不用</b>：文字链接没有"边框"，画一圈光会变成噪声；
 * 且链接需要保持行内排版与下划线语义。
 *
 * <p><b>性能</b>：默认 `hover="reveal"`，不悬停就完全不跑帧；数据页几十个按钮同时静止。
 */
import { computed } from "vue";
import AppIcon from "./AppIcon.vue";
import StarBorder from "./StarBorder.vue";

/** 两个根（有光 / 无光的链接）必须显式转发 attrs，否则 @click、class、aria 会静默丢失。 */
defineOptions({ inheritAttrs: false });

type Variant = "primary" | "secondary" | "ghost" | "danger" | "link";
type Size = "sm" | "md" | "lg";

const props = withDefaults(
  defineProps<{
    variant?: Variant;
    size?: Size;
    type?: "button" | "submit" | "reset";
    disabled?: boolean;
    loading?: boolean;
    icon?: string;
    /** 图标放在文字右侧（用于“下一步/进入”类动作）。 */
    iconRight?: boolean;
    block?: boolean;
    /** 关掉轨道光（极少用：仅当父级 overflow 会裁掉辉光且不希望有任何外溢时）。 */
    star?: boolean;
    /** 轨道光行为：默认悬停才亮；`lap` 为常亮巡航。 */
    starHover?: "reveal" | "lap" | "brighten" | "none";
  }>(),
  {
    variant: "secondary",
    size: "md",
    type: "button",
    disabled: false,
    loading: false,
    icon: "",
    iconRight: false,
    block: false,
    star: true,
    starHover: "reveal"
  }
);

const classes = computed(() => [
  "btn",
  `btn--${props.variant}`,
  `btn--${props.size}`,
  { "btn--block": props.block, "btn--starred": props.star && props.variant !== "link" }
]);

/** 每个 variant 的轨道光配色：亮面按钮用深色光，暗面按钮用浅色光，保证对比度。 */
const starPalette = computed(() => {
  switch (props.variant) {
    case "primary":
      return { color: "#c4fff2", trail: "#49e6c8", track: "rgba(255, 255, 255, 0.2)", theme: "dark" as const, glow: 0.72 };
    case "danger":
      return { color: "#ffe1dc", trail: "#ffa79b", track: "rgba(255, 255, 255, 0.22)", theme: "dark" as const, glow: 0.62 };
    case "ghost":
      return { color: "#0a9b83", trail: "#6fe3cb", track: "rgba(6, 106, 89, 0.16)", theme: "light" as const, glow: 0.38 };
    default:
      return { color: "#0a9b83", trail: "#0a7f6b", track: "rgba(6, 106, 89, 0.22)", theme: "light" as const, glow: 0.44 };
  }
});

const radius = computed(() => (props.size === "lg" ? 14 : 10));
const starOn = computed(() => props.star && props.variant !== "link" && !props.disabled);
</script>

<template>
  <StarBorder
    v-if="variant !== 'link'"
    v-bind="$attrs"
    as="button"
    :type="type"
    :class="classes"
    :disabled="disabled || loading"
    :aria-busy="loading || undefined"
    :color="starPalette.color"
    :trail-color="starPalette.trail"
    :border-color="starPalette.track"
    :theme="starPalette.theme"
    :glow="starPalette.glow"
    :radius="radius"
    :hover="starOn ? starHover : 'reveal'"
    :inert="!starOn"
    :click-pulse="starOn"
    :duration="4.2"
    :trail-length="0.34"
    :stars="1"
    :thickness="1.1"
    :sparkle="variant === 'primary'"
  >
    <span v-if="loading" class="btn__spinner" aria-hidden="true" />
    <AppIcon v-else-if="icon && !iconRight" :name="icon" :size="size === 'sm' ? 14 : 16" />
    <span class="btn__label"><slot /></span>
    <AppIcon v-if="icon && iconRight && !loading" :name="icon" :size="size === 'sm' ? 14 : 16" class="btn__trail" />
  </StarBorder>

  <button
    v-else
    v-bind="$attrs"
    :type="type"
    :class="classes"
    :disabled="disabled || loading"
    :aria-busy="loading || undefined"
  >
    <span v-if="loading" class="btn__spinner" aria-hidden="true" />
    <AppIcon v-else-if="icon && !iconRight" :name="icon" :size="size === 'sm' ? 14 : 16" />
    <span class="btn__label"><slot /></span>
    <AppIcon v-if="icon && iconRight && !loading" :name="icon" :size="size === 'sm' ? 14 : 16" class="btn__trail" />
  </button>
</template>

<style scoped>
.btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  height: var(--control-height);
  padding: 0 var(--space-5);
  border: var(--border-width) solid transparent;
  border-radius: var(--radius-md);
  font-family: var(--font-sans);
  font-size: var(--text-sm);
  font-weight: var(--weight-medium);
  line-height: 1;
  white-space: nowrap;
  text-decoration: none;
  transition:
    background-color var(--duration-fast) var(--ease-standard),
    border-color var(--duration-fast) var(--ease-standard),
    color var(--duration-fast) var(--ease-standard),
    box-shadow var(--duration-fast) var(--ease-standard),
    transform var(--duration-instant) var(--ease-standard);
}
.btn:active:not(:disabled) { transform: translateY(0.5px) scale(0.995); }
.btn:disabled { opacity: 0.52; cursor: not-allowed; }
.btn__trail { transition: transform var(--duration-base) var(--ease-standard); }
.btn:hover .btn__trail { transform: translateX(2px); }

.btn--sm { height: var(--control-height-sm); padding: 0 var(--space-3); font-size: var(--text-xs); }
.btn--md { height: var(--control-height); }
.btn--lg { height: var(--control-height-lg); padding: 0 var(--space-6); font-size: var(--text-base); border-radius: var(--radius-lg); }
.btn--block { width: 100%; }

/* 主按钮：实色保证对比度；光点负责"活"，不再用扫光（扫光会溢出到卡片外） */
.btn--primary {
  background: var(--color-primary);
  color: var(--color-primary-contrast);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.18),
    0 1px 2px rgba(4, 40, 34, 0.28),
    0 10px 24px -14px rgba(8, 128, 109, 0.9);
}
.btn--primary:hover:not(:disabled) {
  background: var(--color-primary-hover);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.22),
    0 12px 30px -14px rgba(8, 128, 109, 0.95);
}
.btn--primary:active:not(:disabled) { background: var(--color-primary-active); }

.btn--secondary {
  background: var(--color-surface);
  border-color: var(--color-border-strong);
  color: var(--color-text);
  box-shadow: var(--shadow-xs);
}
.btn--secondary:hover:not(:disabled) {
  background: var(--color-surface-sunken);
  border-color: var(--paper-400);
  box-shadow: var(--shadow-sm);
}

.btn--ghost { background: transparent; color: var(--color-text-secondary); }
.btn--ghost:hover:not(:disabled) { background: var(--color-surface-sunken); color: var(--color-text); }

.btn--danger {
  background: var(--color-danger);
  color: #fff;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.14), 0 10px 22px -14px rgba(176, 42, 32, 0.9);
}
.btn--danger:hover:not(:disabled) { background: #97231a; }

.btn--link {
  height: auto;
  padding: 0;
  border-radius: 0;
  color: var(--color-primary);
}
.btn--link:hover:not(:disabled) { color: var(--color-primary-hover); text-decoration: underline; }

.btn__spinner {
  width: 14px;
  height: 14px;
  border: 2px solid currentColor;
  border-right-color: transparent;
  border-radius: 50%;
  animation: btn-spin 620ms linear infinite;
  flex: 0 0 auto;
}
@keyframes btn-spin { to { transform: rotate(360deg); } }

@media (prefers-reduced-motion: reduce) {
  .btn__spinner { animation-duration: 1.4s; }
  .btn__trail { transition: none; }
}
</style>
