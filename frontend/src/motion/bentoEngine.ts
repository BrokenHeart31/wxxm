/**
 * Bento 表面引擎（移植自 React Bits `<MagicBento />`，Vue 3 重写）。
 *
 * <p><b>为什么重写而不照搬</b>：原版是 React 组件，每个实例自带一套 rAF 循环，
 * 每张卡还有 4 组弹簧积分器（rx/ry/tx/ty）与一块粒子画布。运营总览一屏就有 10 张以上卡片，
 * 照搬会变成 10 套循环同时写样式，且 CSS 与 JS 各存一份主题色。
 * 本项目真正需要的只有"一个指针、N 个元素"，因此这里改成：
 * <ul>
 *   <li><b>一个全局 rAF</b> + 一个指针采样；</li>
 *   <li>每张卡只写 4 个自定义属性（`--bs-x/--bs-y/--bs-near/--bs-hot`），涟漪再写 4 个；</li>
 *   <li><b>颜色不进 JS</b>：边框光与聚光的色值由 CSS `--bento-glow-rgb` 决定，
 *       所以"按状态换色调"是纯 CSS 的事，切主题不需要重建任何实例。</li>
 * </ul>
 *
 * <p><b>停帧条件</b>：所有卡的 `near/hot` 都归零且没有涟漪时立刻停止 rAF。
 * 指针不动、或卡片不在视口内，就完全不参与计算——这是它敢铺满整页的前提。
 *
 * <p><b>降级</b>：`prefers-reduced-motion`（含站内开关）下不注入任何图层，卡片保留纯 CSS 表面；
 * 脚本失败时同理——只是少了光，信息一个字都不少。
 *
 * <p><b>使用限制</b>：本引擎会给容器加 `isolation: isolate`（负 z-index 图层需要它）。
 * 若容器内部存在依赖"逃出父层叠上下文"的 `position: fixed` 浮层，不要在该容器上使用。
 */

import { reducedMotionNow } from "@/utils/motionPref";

export interface BentoOptions {
  /** 聚光半径（px）。不传则读 CSS `--bento-spot-size`。 */
  spot?: number;
  /** 点击涟漪，默认开启。 */
  wave?: boolean;
}

export interface BentoController {
  update(options?: BentoOptions): void;
  detach(): void;
}

type Key = "x" | "y" | "near" | "hot" | "wx" | "wy" | "wr" | "wa";

const PROP: Record<Key, string> = {
  x: "--bs-x",
  y: "--bs-y",
  near: "--bs-near",
  hot: "--bs-hot",
  wx: "--bs-wx",
  wy: "--bs-wy",
  wr: "--bs-wr",
  wa: "--bs-wa"
};

const UNITLESS: Record<"near" | "hot" | "wa", true> = { near: true, hot: true, wa: true };

/** 边缘光向外衰减的距离（px）。超出这个距离的卡片不参与本帧计算。 */
const REACH = 150;
/** 滚动/移动中重算 rect 的最小间隔（ms）：避免每帧强制布局。 */
const MIN_GAP = 120;
/** 边框光 / 聚光的时间常数：进入快、退出慢，观感上更像"惯性"。 */
const TAU_NEAR_IN = 0.12;
const TAU_NEAR_OUT = 0.4;
const TAU_HOT_IN = 0.14;
const TAU_HOT_OUT = 0.32;
/** 掉帧时限制步长，避免一次性跳过整个衰减过程（表现为"闪一下"）。 */
const MAX_STEP = 1 / 30;
/** 涟漪时长（秒）。 */
const WAVE_SECONDS = 1.05;

interface Wave {
  t: number;
  duration: number;
  reach: number;
}

interface Target {
  el: HTMLElement;
  light: HTMLSpanElement;
  ring: HTMLSpanElement;
  rect: DOMRect | null;
  visible: boolean;
  hot: number;
  near: number;
  wave: Wave | null;
  waveEnabled: boolean;
  written: Record<Key, number>;
}

const targets = new Set<Target>();
const byElement = new WeakMap<HTMLElement, Target>();

let observer: IntersectionObserver | null = null;
let raf = 0;
let last = 0;
let lastMeasure = 0;
let dirty = true;
let listening = false;
let pointerX = 0;
let pointerY = 0;
let pointerInside = false;

function writeTo(target: Target, key: Key, value: number): void {
  const next = Math.round(value * 1000) / 1000;
  if (target.written[key] === next) {
    return;
  }
  target.written[key] = next;
  target.el.style.setProperty(PROP[key], key in UNITLESS ? String(next) : `${next}px`);
}

function measure(now: number): void {
  dirty = false;
  lastMeasure = now;
  for (const target of targets) {
    target.rect = target.visible ? target.el.getBoundingClientRect() : null;
  }
}

function frame(now: number): void {
  raf = 0;

  // 站内开关可能在运行中打开：此时不是"暂停"，而是把光收回并停帧。
  if (reducedMotionNow()) {
    for (const target of targets) {
      target.near = 0;
      target.hot = 0;
      target.wave = null;
      writeTo(target, "near", 0);
      writeTo(target, "hot", 0);
      writeTo(target, "wa", 0);
    }
    last = 0;
    return;
  }

  const dt = last === 0 ? 1 / 60 : Math.min(MAX_STEP, Math.max(0.001, (now - last) / 1000));
  last = now;

  // `lastMeasure === 0` 表示还没量过：必须量的第一次不能因为节流被跳过。
  if (dirty && (lastMeasure === 0 || now - lastMeasure >= MIN_GAP)) {
    measure(now);
  }

  let busy = false;

  for (const target of targets) {
    const rect = target.rect;
    if (!target.visible || !rect || rect.width < 2 || rect.height < 2) {
      continue;
    }

    // 指针到矩形的最短距离（在内部为 0）。用它同时决定"边框光强度"和"聚光是否点亮"。
    let distance = Number.POSITIVE_INFINITY;
    if (pointerInside) {
      const dx = Math.max(rect.left - pointerX, 0, pointerX - rect.right);
      const dy = Math.max(rect.top - pointerY, 0, pointerY - rect.bottom);
      distance = Math.hypot(dx, dy);
    }

    const nearTarget = distance === 0 ? 1 : distance < REACH ? 1 - distance / REACH : 0;
    target.near +=
      (nearTarget - target.near) * (1 - Math.exp(-dt / (nearTarget > target.near ? TAU_NEAR_IN : TAU_NEAR_OUT)));
    if (Math.abs(nearTarget - target.near) < 0.002) {
      target.near = nearTarget;
    } else {
      busy = true;
    }

    const hotTarget = distance === 0 ? 1 : 0;
    target.hot +=
      (hotTarget - target.hot) * (1 - Math.exp(-dt / (hotTarget > target.hot ? TAU_HOT_IN : TAU_HOT_OUT)));
    if (Math.abs(hotTarget - target.hot) < 0.002) {
      target.hot = hotTarget;
    } else {
      busy = true;
    }

    // 只有真正发光的卡片才写坐标：其余卡片停留在上一次的位置，靠 alpha=0 隐藏。
    if (target.near > 0 || target.hot > 0) {
      writeTo(target, "x", pointerX - rect.left);
      writeTo(target, "y", pointerY - rect.top);
    }
    writeTo(target, "near", target.near);
    writeTo(target, "hot", target.hot);

    const wave = target.wave;
    if (wave) {
      wave.t += dt;
      const progress = Math.min(1, wave.t / wave.duration);
      writeTo(target, "wr", wave.reach * (1 - Math.pow(1 - progress, 2.2)));
      writeTo(target, "wa", Math.pow(1 - progress, 1.3));
      if (progress >= 1) {
        target.wave = null;
        writeTo(target, "wa", 0);
      } else {
        busy = true;
      }
    }
  }

  if (busy && targets.size > 0) {
    raf = requestAnimationFrame(frame);
  } else {
    last = 0;
  }
}

function wake(): void {
  if (raf !== 0 || targets.size === 0 || reducedMotionNow()) {
    return;
  }
  raf = requestAnimationFrame(frame);
}

function startWave(target: Target, clientX: number, clientY: number): void {
  const rect = target.rect;
  if (!target.waveEnabled || !rect) {
    return;
  }
  const x = clientX - rect.left;
  const y = clientY - rect.top;
  const reach =
    Math.max(Math.hypot(x, y), Math.hypot(x - rect.width, y), Math.hypot(x, y - rect.height), Math.hypot(x - rect.width, y - rect.height)) +
    160;
  target.wave = { t: 0, duration: WAVE_SECONDS, reach };
  writeTo(target, "wx", x);
  writeTo(target, "wy", y);
  writeTo(target, "wr", 0);
  writeTo(target, "wa", 1);
  wake();
}

function targetFor(node: EventTarget | null): Target | null {
  if (!(node instanceof Element)) {
    return null;
  }
  const host = node.closest<HTMLElement>(".bento");
  return host ? (byElement.get(host) ?? null) : null;
}

function onPointerMove(event: PointerEvent): void {
  pointerX = event.clientX;
  pointerY = event.clientY;
  pointerInside = true;
  // 页面可能刚刚结束"滚动揭示"的位移、或卡片刚被展开，缓存矩形需要跟着失效。
  // 重算是节流的（MIN_GAP），所以这里只是举手，不会每次都强制布局。
  dirty = true;
  wake();
}

function onPointerOut(event: PointerEvent): void {
  if (event.relatedTarget) {
    return;
  }
  pointerInside = false;
  wake();
}

function onPointerDown(event: PointerEvent): void {
  const target = targetFor(event.target);
  if (!target) {
    return;
  }
  // 触摸场景下 rect 可能是滚动前的，先强制量一次（一次读取，代价可控）。
  if (dirty) {
    measure(performance.now());
  }
  startWave(target, event.clientX, event.clientY);
}

/** 键盘触发的 click 没有坐标（`detail === 0`），从卡片中心起涟漪。 */
function onClick(event: MouseEvent): void {
  if (event.detail !== 0) {
    return;
  }
  const target = targetFor(event.target);
  if (!target) {
    return;
  }
  if (dirty) {
    measure(performance.now());
  }
  const rect = target.rect;
  if (rect) {
    startWave(target, rect.left + rect.width / 2, rect.top + rect.height / 2);
  }
}

/** 手指抬起后没有 pointermove 来收尾，需要主动让光圈淡出（鼠标不受影响）。 */
function onPointerUp(event: PointerEvent): void {
  if (event.pointerType === "touch") {
    pointerInside = false;
    wake();
  }
}

function onScroll(): void {
  if (!pointerInside) {
    return;
  }
  dirty = true;
  wake();
}

function onResize(): void {
  dirty = true;
  wake();
}

function listen(): void {
  if (listening) {
    return;
  }
  listening = true;
  window.addEventListener("pointermove", onPointerMove, { passive: true });
  window.addEventListener("pointerdown", onPointerDown, { passive: true });
  window.addEventListener("pointerup", onPointerUp, { passive: true });
  window.addEventListener("pointercancel", onPointerUp, { passive: true });
  window.addEventListener("scroll", onScroll, { passive: true, capture: true });
  window.addEventListener("resize", onResize, { passive: true });
  document.addEventListener("pointerout", onPointerOut);
  document.addEventListener("click", onClick);
}

function unlisten(): void {
  if (!listening) {
    return;
  }
  listening = false;
  window.removeEventListener("pointermove", onPointerMove);
  window.removeEventListener("pointerdown", onPointerDown);
  window.removeEventListener("pointerup", onPointerUp);
  window.removeEventListener("pointercancel", onPointerUp);
  window.removeEventListener("scroll", onScroll, { capture: true });
  window.removeEventListener("resize", onResize);
  document.removeEventListener("pointerout", onPointerOut);
  document.removeEventListener("click", onClick);
}

function ensureObserver(): IntersectionObserver | null {
  // 测试环境（jsdom）与老引擎没有 IntersectionObserver：退化成"始终视为可见"，
  // 光效照常工作，只是不做视口裁剪。
  if (typeof IntersectionObserver === "undefined") {
    return null;
  }
  observer ??= new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        const target = byElement.get(entry.target as HTMLElement);
        if (!target) {
          continue;
        }
        target.visible = entry.isIntersecting;
        dirty = true;
      }
      wake();
    },
    { rootMargin: "240px" }
  );
  return observer;
}

/** 把一张卡片挂到引擎上；返回控制器用于更新参数或卸载。 */
export function attachBento(el: HTMLElement, options: BentoOptions = {}): BentoController {
  const noop: BentoController = { update: () => undefined, detach: () => undefined };
  if (typeof window === "undefined") {
    return noop;
  }

  // 减少动效：不注入图层，不留监听——这是"降级"而不是"关掉动画"。
  if (reducedMotionNow()) {
    return noop;
  }

  const light = document.createElement("span");
  light.className = "bento__light";
  light.setAttribute("aria-hidden", "true");
  const ring = document.createElement("span");
  ring.className = "bento__ring";
  ring.setAttribute("aria-hidden", "true");

  if (getComputedStyle(el).position === "static") {
    el.style.position = "relative";
  }
  el.classList.add("bento");
  el.append(light, ring);

  const target: Target = {
    el,
    light,
    ring,
    rect: null,
    visible: false,
    hot: 0,
    near: 0,
    wave: null,
    waveEnabled: options.wave !== false,
    written: { x: Number.NaN, y: Number.NaN, near: Number.NaN, hot: Number.NaN, wx: Number.NaN, wy: Number.NaN, wr: Number.NaN, wa: Number.NaN }
  };

  targets.add(target);
  byElement.set(el, target);
  listen();
  const io = ensureObserver();
  if (io) {
    io.observe(el);
  } else {
    target.visible = true;
  }
  dirty = true;
  wake();

  const applyOptions = (next: BentoOptions = {}): void => {
    target.waveEnabled = next.wave !== false;
    if (typeof next.spot === "number" && next.spot > 0) {
      el.style.setProperty("--bento-spot-size", `${Math.round(next.spot)}px`);
    } else {
      el.style.removeProperty("--bento-spot-size");
    }
  };
  applyOptions(options);

  return {
    update: applyOptions,
    detach: () => {
      observer?.unobserve(el);
      targets.delete(target);
      byElement.delete(el);
      el.classList.remove("bento");
      el.style.removeProperty("--bento-spot-size");
      light.remove();
      ring.remove();
      for (const key of Object.keys(PROP) as Key[]) {
        el.style.removeProperty(PROP[key]);
      }
      if (targets.size === 0) {
        unlisten();
        observer?.disconnect();
        observer = null;
        cancelAnimationFrame(raf);
        raf = 0;
        last = 0;
        // 全部卸载后回到初始态：下一次挂载必须重新量一次，不能沿用旧的节流时间戳。
        lastMeasure = 0;
        dirty = true;
        pointerInside = false;
      }
    }
  };
}
