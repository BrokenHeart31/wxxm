<script setup lang="ts">
/**
 * AnimatedList · 带弹性选中框的列表（移植自 React Bits，Vue 3 重写）。
 *
 * <p><b>解决什么问题</b>：命令面板、对话列表这类"每行都能选"的窄列表，
 * 用 `background: hover` 表达选中会闪、会跳、会和滚动打架。这里用**一条独立的选中框**
 * 在行之间做弹簧过渡（位移 + 高度同时插值），滚动时仍跟随目标行。
 *
 * <p><b>入场</b>：行进入视口中线才从上方/下方弹入，避免"一次全出来"的廉价感；
 * 已被看过的行（`animateOnce`）不再重播。reduced-motion 下退化为纯透明度过渡。
 *
 * <p><b>可访问性</b>：`role="listbox"` + `option` + `aria-activedescendant`；
 * ↑↓/Home/End 移动，Enter 选中；指针悬停同步选中。键盘事件绑在**列表自身**而不是 window，
 * 避免与页面其它快捷键抢事件。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from "vue";
import { reducedMotionNow } from "@/utils/motionPref";
import AppIcon from "./AppIcon.vue";

export interface AnimatedListItem {
  id?: string | number;
  /** AppIcon 名称；与 image 二选一。 */
  icon?: string;
  image?: string;
  title: string;
  description?: string;
  meta?: string;
}

const props = withDefaults(
  defineProps<{
    items?: AnimatedListItem[];
    selectedIndex?: number;
    selectOnHover?: boolean;
    enableKeyboard?: boolean;
    loop?: boolean;
    animation?: "pop" | "slide" | "fade" | "none";
    animateOnce?: boolean;
    stagger?: number;
    showGradients?: boolean;
    fadeSize?: number;
    displayScrollbar?: boolean;
    frame?: boolean;
    theme?: "light" | "dark";
    accentColor?: string;
    radius?: number;
    gap?: number;
    width?: number | string;
    maxHeight?: number | string;
    ariaLabel?: string;
    /** 列表自身是否可 Tab 聚焦（命令面板把焦点留给搜索框时设 false）。 */
    focusable?: boolean;
  }>(),
  {
    items: () => [],
    selectedIndex: -1,
    selectOnHover: true,
    enableKeyboard: true,
    loop: false,
    animation: "pop",
    animateOnce: false,
    stagger: 0.05,
    showGradients: true,
    fadeSize: 56,
    displayScrollbar: true,
    frame: false,
    theme: "light",
    accentColor: "",
    radius: 12,
    gap: 6,
    width: 420,
    maxHeight: 420,
    ariaLabel: "列表",
    focusable: true
  }
);

const emit = defineEmits<{
  "update:selectedIndex": [value: number];
  select: [item: AnimatedListItem, index: number];
}>();

const rootRef = ref<HTMLElement | null>(null);
const viewportRef = ref<HTMLElement | null>(null);
const indicatorRef = ref<HTMLElement | null>(null);
const itemRefs = ref<(HTMLElement | null)[]>([]);
const states = ref<string[]>([]);
const delays = ref<string[]>([]);
const scrollTop = ref(0);
const viewHeight = ref(0);
const scrollHeight = ref(0);

const selected = ref(props.selectedIndex);
const seen = new Set<number>();
const instanceId = useId();
let pointerNavigating = false;
let raf = 0;
let last = 0;
let boxes: { top: number; height: number }[] = [];
let entered = false;

const reduced = () => reducedMotionNow();

const mode = computed(() => {
  if (props.animation === "none") return "none";
  return reduced() ? "fade" : props.animation;
});

const size = (value: number | string) => (typeof value === "number" ? `${value}px` : value);

const rootStyle = computed(() => {
  const light = props.theme === "light";
  return {
    "--al-frame": light ? "rgba(247, 249, 249, 0.86)" : "rgba(38, 35, 46, 0.66)",
    "--al-frame-edge": light ? "rgba(15, 26, 27, 0.06)" : "rgba(255, 255, 255, 0.08)",
    "--al-tile": light ? "linear-gradient(180deg, #ffffff 0%, #fafcfc 100%)" : "linear-gradient(180deg, #3a3644 0%, #27242f 100%)",
    "--al-tile-edge": light ? "rgba(15, 26, 27, 0.07)" : "rgba(255, 255, 255, 0.07)",
    "--al-tile-highlight": light ? "rgba(255, 255, 255, 1)" : "rgba(255, 255, 255, 0.12)",
    "--al-ink": light ? "#0f1a1b" : "#f4f4f5",
    "--al-muted": light ? "rgba(15, 26, 27, 0.52)" : "rgba(244, 244, 245, 0.55)",
    "--al-thumb": light ? "rgba(15, 26, 27, 0.16)" : "rgba(255, 255, 255, 0.16)",
    "--al-ring": props.accentColor || (light ? "rgba(6, 106, 89, 0.32)" : "rgba(244, 244, 245, 0.3)"),
    "--al-ring-fill": props.accentColor
      ? `color-mix(in srgb, ${props.accentColor} 8%, transparent)`
      : light
        ? "rgba(6, 106, 89, 0.06)"
        : "rgba(244, 244, 245, 0.05)",
    "--al-radius": `${Math.max(0, props.radius)}px`,
    "--al-gap": `${Math.max(0, props.gap)}px`,
    "--al-width": size(props.width)
  } as Record<string, string>;
});

const maskImage = computed(() => {
  const top = props.showGradients ? Math.min(props.fadeSize, Math.max(0, scrollTop.value)) : 0;
  const bottom = props.showGradients
    ? Math.min(props.fadeSize, Math.max(0, scrollHeight.value - viewHeight.value - scrollTop.value))
    : 0;
  if (!top && !bottom) return undefined;
  return `linear-gradient(to bottom, transparent 0px, #000 ${top}px, #000 calc(100% - ${bottom}px), transparent 100%)`;
});

/** 选中框的入场状态跟随"目标行"的状态；此处必须用响应式状态而不是读 DOM dataset（同一 tick 内 DOM 还没更新）。 */
const ringState = computed(() => states.value[selected.value] ?? "below");

function measureBoxes(): void {
  boxes = itemRefs.value.map((el) => (el ? { top: el.offsetTop, height: el.offsetHeight } : { top: 0, height: 0 }));
}

function setState(index: number, state: string): void {
  if (states.value[index] === state) return;
  const next = [...states.value];
  next[index] = state;
  states.value = next;
}

function reveal(entrance: boolean): void {
  const viewport = viewportRef.value;
  if (!viewport || !entered) return;
  const animate = mode.value !== "none";
  const top = viewport.scrollTop;
  const view = viewport.clientHeight;
  let order = 0;
  itemRefs.value.forEach((el, index) => {
    const box = boxes[index];
    if (!el || !box) return;
    const start = box.top - top;
    const overlap = Math.min(view, start + box.height) - Math.max(0, start);
    const hidden =
      animate && overlap < Math.min(box.height, view) * 0.5 && !(props.animateOnce && seen.has(index));
    const state = hidden ? (start + box.height / 2 < view / 2 ? "above" : "below") : "in";
    if (state === states.value[index]) return;
    const delay = entrance && !hidden ? (order++ * Math.max(0, props.stagger)).toFixed(3) : "";
    const nextDelays = [...delays.value];
    nextDelays[index] = delay ? `${delay}s, ${delay}s, 0s` : "";
    delays.value = nextDelays;
    if (!hidden) seen.add(index);
    setState(index, state);
  });
}

const motion = { y: 0, h: 0, vy: 0, vh: 0, ty: 0, th: 0, ready: false };

function writeIndicator(): void {
  const indicator = indicatorRef.value;
  if (!indicator) return;
  indicator.style.transform = `translate3d(0, ${motion.y.toFixed(2)}px, 0)`;
  indicator.style.height = `${motion.h.toFixed(2)}px`;
}

function springFrame(now: number): void {
  raf = 0;
  const dt = Math.min(0.05, (now - last) / 1000 || 0);
  last = now;
  const omega = 30;
  const zeta = 0.78;
  const steps = Math.max(1, Math.ceil(dt / (1 / 240)));
  const h = dt / steps;
  for (let i = 0; i < steps; i++) {
    motion.vy += (omega * omega * (motion.ty - motion.y) - 2 * zeta * omega * motion.vy) * h;
    motion.vh += (omega * omega * (motion.th - motion.h) - 2 * zeta * omega * motion.vh) * h;
    motion.y += motion.vy * h;
    motion.h += motion.vh * h;
  }
  const moving =
    Math.abs(motion.ty - motion.y) > 0.05 ||
    Math.abs(motion.th - motion.h) > 0.05 ||
    Math.abs(motion.vy) + Math.abs(motion.vh) > 0.5;
  if (!moving) {
    motion.y = motion.ty;
    motion.h = motion.th;
    motion.vy = 0;
    motion.vh = 0;
  }
  writeIndicator();
  if (moving) raf = requestAnimationFrame(springFrame);
}

function place(snap: boolean): void {
  const indicator = indicatorRef.value;
  const el = itemRefs.value[selected.value];
  if (!indicator) return;
  if (!el) {
    indicator.style.opacity = "0";
    motion.ready = false;
    return;
  }
  indicator.style.opacity = "1";
  motion.ty = el.offsetTop;
  motion.th = el.offsetHeight;
  if (snap || reduced() || !motion.ready) {
    motion.y = motion.ty;
    motion.h = motion.th;
    motion.vy = 0;
    motion.vh = 0;
    motion.ready = true;
    writeIndicator();
    return;
  }
  if (!raf) {
    last = performance.now();
    raf = requestAnimationFrame(springFrame);
  }
}

function updateEdges(): void {
  const viewport = viewportRef.value;
  if (!viewport) return;
  scrollTop.value = viewport.scrollTop;
  viewHeight.value = viewport.clientHeight;
  scrollHeight.value = viewport.scrollHeight;
}

function sync(): void {
  itemRefs.value.length = props.items.length;
  measureBoxes();
  reveal(false);
}

function onScroll(): void {
  updateEdges();
  reveal(false);
}

function scrollIntoView(): void {
  const viewport = viewportRef.value;
  const el = itemRefs.value[selected.value];
  if (!viewport || !el) return;
  const offset = viewportRef.value?.querySelector<HTMLElement>(".animated-list__track")?.offsetTop ?? 0;
  const top = offset + el.offsetTop;
  const bottom = top + el.offsetHeight;
  const room = Math.max(0, (viewport.clientHeight - el.offsetHeight) / 2);
  const margin = Math.min(props.showGradients ? Math.max(12, props.fadeSize) : 12, room);
  if (top < viewport.scrollTop + margin) {
    viewport.scrollTo({ top: Math.max(0, top - margin), behavior: "smooth" });
  } else if (bottom > viewport.scrollTop + viewport.clientHeight - margin) {
    viewport.scrollTo({ top: bottom - viewport.clientHeight + margin, behavior: "smooth" });
  }
}

function choose(index: number): void {
  selected.value = index;
  const item = props.items[index];
  if (item) emit("select", item, index);
}

function hover(index: number): void {
  if (!pointerNavigating) selected.value = index;
}

function onPointerMove(event: PointerEvent): void {
  if (!pointerNavigating) return;
  pointerNavigating = false;
  const el = event.target instanceof Element ? event.target.closest<HTMLElement>("[data-index]") : null;
  if (el && rootRef.value?.contains(el) && props.selectOnHover) {
    selected.value = Number(el.dataset.index);
  }
}

function onKeydown(event: KeyboardEvent): void {
  if (!props.enableKeyboard || event.altKey || event.ctrlKey || event.metaKey) return;
  const count = props.items.length;
  if (!count) return;
  const index = selected.value;
  let next: number | null = null;
  if (event.key === "ArrowDown") next = index < 0 ? 0 : index + 1;
  else if (event.key === "ArrowUp") next = index < 0 ? count - 1 : index - 1;
  else if (event.key === "Home") next = 0;
  else if (event.key === "End") next = count - 1;
  else if (event.key === "Enter" && index >= 0 && index < count) {
    event.preventDefault();
    emit("select", props.items[index]!, index);
    return;
  }
  if (next === null) return;
  event.preventDefault();
  pointerNavigating = true;
  selected.value = props.loop ? (next + count) % count : Math.min(count - 1, Math.max(0, next));
}

watch(
  () => props.selectedIndex,
  (value) => {
    if (value !== selected.value) selected.value = value;
  }
);

watch(selected, (value) => {
  emit("update:selectedIndex", value);
  void nextTick(() => {
    place(false);
    scrollIntoView();
  });
});

watch(
  () => props.items,
  () => {
    seen.clear();
    void nextTick(() => {
      sync();
      place(true);
      updateEdges();
      reveal(true);
    });
  },
  { deep: false }
);

watch(
  () => [props.showGradients, props.fadeSize, props.maxHeight, props.gap],
  () => nextTick(updateEdges)
);

let resizeObserver: ResizeObserver | null = null;
let gate: IntersectionObserver | null = null;

onMounted(() => {
  const root = rootRef.value;
  const viewport = viewportRef.value;
  if (!root || !viewport) return;
  states.value = new Array(props.items.length).fill("below");
  delays.value = new Array(props.items.length).fill("");
  void nextTick(() => {
    sync();
    updateEdges();
    place(true);
  });

  if (typeof IntersectionObserver === "undefined") {
    entered = true;
  } else {
    gate = new IntersectionObserver(
      (entries, observer) => {
        if (!entries.some((entry) => entry.isIntersecting)) return;
        observer.disconnect();
        if (entered) return;
        entered = true;
        measureBoxes();
        reveal(true);
      },
      { rootMargin: "0px 0px -10% 0px" }
    );
    gate.observe(root);
  }

  resizeObserver = new ResizeObserver(() => {
    place(true);
    updateEdges();
    void nextTick(() => {
      measureBoxes();
      reveal(false);
    });
  });
  resizeObserver.observe(viewport);
  resizeObserver.observe(root);

  viewport.addEventListener("scroll", onScroll, { passive: true });
  root.addEventListener("pointermove", onPointerMove);
});

onBeforeUnmount(() => {
  cancelAnimationFrame(raf);
  raf = 0;
  gate?.disconnect();
  resizeObserver?.disconnect();
  viewportRef.value?.removeEventListener("scroll", onScroll);
  rootRef.value?.removeEventListener("pointermove", onPointerMove);
});
</script>

<template>
  <div
    ref="rootRef"
    class="animated-list"
    :class="{ 'animated-list--framed': frame }"
    :style="rootStyle"
  >
    <div
      ref="viewportRef"
      class="animated-list__viewport"
      :class="{ 'animated-list__viewport--bare': !displayScrollbar }"
      role="listbox"
      :tabindex="focusable ? 0 : -1"
      :aria-label="ariaLabel"
      :aria-activedescendant="selected >= 0 && selected < items.length ? `${instanceId}-${selected}` : undefined"
      :style="{
        maxHeight: size(maxHeight),
        maskImage,
        WebkitMaskImage: maskImage
      }"
      @keydown="onKeydown"
    >
      <div class="animated-list__track">
        <div
          v-for="(item, index) in items"
          :id="`${instanceId}-${index}`"
          :key="item.id ?? index"
          :ref="(el) => { itemRefs[index] = el as HTMLElement | null; }"
          class="animated-list__item"
          role="option"
          :aria-selected="index === selected"
          :data-index="index"
          :data-selected="index === selected ? '' : undefined"
          :data-state="states[index] ?? 'below'"
          :style="{ transitionDelay: delays[index] || undefined }"
          @pointerenter="selectOnHover && hover(index)"
          @click="choose(index)"
        >
          <slot name="item" :item="item" :index="index" :selected="index === selected">
            <span v-if="item.image || item.icon" class="animated-list__lead">
              <img v-if="item.image" :src="item.image" alt="" draggable="false" />
              <AppIcon v-else :name="item.icon!" :size="16" />
            </span>
            <span class="animated-list__text">
              <span class="animated-list__title">{{ item.title }}</span>
              <span v-if="item.description" class="animated-list__description">{{ item.description }}</span>
            </span>
            <span v-if="item.meta" class="animated-list__meta">{{ item.meta }}</span>
          </slot>
          <span class="animated-list__rim" aria-hidden="true" />
        </div>
        <span ref="indicatorRef" class="animated-list__indicator" aria-hidden="true">
          <span class="animated-list__ring" :data-state="ringState" />
        </span>
      </div>
    </div>
    <span v-if="frame" class="animated-list__frame-rim" aria-hidden="true" />
  </div>
</template>

<style scoped>
.animated-list {
  --al-spring: cubic-bezier(0.34, 1.4, 0.64, 1);
  position: relative;
  width: min(100%, var(--al-width));
  min-width: 0;
  max-width: 100%;
  box-sizing: border-box;
  border-radius: calc(var(--al-radius) + 12px);
  color: var(--al-ink);
  -webkit-tap-highlight-color: transparent;
}

.animated-list--framed {
  padding: 6px;
  background: var(--al-frame);
  -webkit-backdrop-filter: blur(18px) saturate(1.5);
  backdrop-filter: blur(18px) saturate(1.5);
}
.animated-list--framed::before {
  content: "";
  position: absolute;
  inset: 0;
  z-index: 3;
  border-radius: inherit;
  box-shadow: inset 0 0 0 1px var(--al-frame-edge);
  pointer-events: none;
}

.animated-list:has(> .animated-list__viewport:focus-visible) {
  outline: 2px solid var(--al-ring);
  outline-offset: 3px;
}

.animated-list__viewport {
  position: relative;
  box-sizing: border-box;
  padding: 2px;
  overflow-x: hidden;
  overflow-y: auto;
  overscroll-behavior: contain;
  border-radius: calc(var(--al-radius) + 6px);
  outline: none;
  scrollbar-width: thin;
  scrollbar-color: var(--al-thumb) transparent;
}
.animated-list__viewport::-webkit-scrollbar { width: 6px; }
.animated-list__viewport::-webkit-scrollbar-track { background: transparent; }
.animated-list__viewport::-webkit-scrollbar-thumb { border-radius: 3px; background: var(--al-thumb); }
.animated-list__viewport--bare { scrollbar-width: none; }
.animated-list__viewport--bare::-webkit-scrollbar { display: none; }

.animated-list__track {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: var(--al-gap);
}

.animated-list__item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 9px 12px 9px 9px;
  box-sizing: border-box;
  border-radius: var(--al-radius);
  background: var(--al-tile);
  box-shadow: 0 1px 0 var(--al-tile-highlight) inset, 0 4px 10px -6px rgba(15, 26, 27, 0.18);
  color: var(--al-ink);
  cursor: pointer;
  user-select: none;
  -webkit-user-select: none;
  will-change: transform, opacity;
  transition:
    transform 620ms var(--al-spring),
    opacity 300ms cubic-bezier(0.22, 1, 0.36, 1),
    filter 200ms ease;
}
.animated-list__item[data-state="above"] { opacity: 0; transform: translate3d(0, -12px, 0) scale(0.82); }
.animated-list__item[data-state="below"] { opacity: 0; transform: translate3d(0, 12px, 0) scale(0.82); }
.animated-list__item[data-state="in"] { opacity: 1; transform: none; }

@media (hover: hover) {
  .animated-list__item:hover { filter: brightness(0.985); }
}
.animated-list__item:active { filter: brightness(0.96); }

.animated-list__lead {
  display: grid;
  place-items: center;
  flex: none;
  width: 30px;
  height: 30px;
  overflow: hidden;
  border-radius: max(7px, calc(var(--al-radius) - 5px));
  border: 1px solid var(--al-tile-edge);
  background: rgba(6, 106, 89, 0.06);
  color: var(--al-muted);
}
.animated-list__lead img { display: block; width: 100%; height: 100%; object-fit: cover; }

.animated-list__text { display: flex; flex: 1; flex-direction: column; gap: 1px; min-width: 0; }
.animated-list__title {
  overflow: hidden;
  font-size: var(--text-sm, 13px);
  font-weight: var(--weight-medium, 500);
  line-height: 1.35;
  letter-spacing: -0.005em;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.animated-list__description {
  overflow: hidden;
  font-size: var(--text-xs, 12px);
  line-height: 1.4;
  color: var(--al-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.animated-list__meta {
  flex: none;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--al-muted);
}

.animated-list__rim {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  box-shadow: inset 0 0 0 1px var(--al-tile-edge);
  pointer-events: none;
}

.animated-list__indicator {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  z-index: 2;
  height: 0;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.2s ease;
}
.animated-list__ring {
  position: absolute;
  inset: 0;
  border-radius: var(--al-radius);
  background: var(--al-ring-fill);
  box-shadow: inset 0 0 0 1px var(--al-ring);
  transition:
    transform 520ms var(--al-spring),
    opacity 260ms ease;
}
.animated-list__ring[data-state="above"] { opacity: 0; transform: translate3d(0, -10px, 0) scale(0.86); }
.animated-list__ring[data-state="below"] { opacity: 0; transform: translate3d(0, 10px, 0) scale(0.86); }
.animated-list__ring[data-state="in"] { opacity: 1; transform: none; }

@media (prefers-reduced-motion: reduce) {
  .animated-list__item { transition: opacity 240ms ease; }
  .animated-list__item[data-state="above"],
  .animated-list__item[data-state="below"] { transform: none; }
  .animated-list__ring { transition: opacity 200ms ease; }
  .animated-list__ring[data-state="above"],
  .animated-list__ring[data-state="below"] { transform: none; }
}
</style>
