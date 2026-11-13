<script setup lang="ts">
/**
 * StarBorder · 按钮轨道光（移植自 React Bits，Vue 3 重写）。
 *
 * <p><b>为什么自己画 canvas</b>：CSS 渐变只能做"整圈旋转"，做不到"光点沿不规则轮廓匀速跑、
 * 带尾迹与辉光、点击从落点向外扩散"。canvas 逐帧描边可以，且不引入任何动画库。
 *
 * <p><b>性能取舍</b>：
 * <ul>
 *   <li>默认 `hover="reveal"`——不悬停/不聚焦时**完全停帧**（rAF 归零），
 *       避免数据页几十个按钮同时跑动画；需要常亮巡航时显式传 `hover="lap"`；</li>
 *   <li>`IntersectionObserver` 离开视口即停；`ResizeObserver` 只在尺寸变化时重算画布；</li>
 *   <li>DPR 上限 2，画布只在按钮外扩 48px（辉光bleed），不无限放大。</li>
 * </ul>
 *
 * <p><b>它不是什么</b>：不负责按钮的底色/边框/字号——那些属于调用方（如 AppButton）。
 * 它只画"边框上的光"，因此可以套在 button / a / div 上，不破坏既有样式与语义。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { reducedMotionNow } from "@/utils/motionPref";

type HoverMode = "lap" | "brighten" | "reveal" | "none";

const props = withDefaults(
  defineProps<{
    /** 渲染标签：button / a / div。路由链接请包一层。 */
    as?: string;
    /** 星光颜色；缺省按主题取。 */
    color?: string;
    /** 尾迹衰减到的颜色；缺省同 color。 */
    trailColor?: string;
    /** 跑完一圈的秒数（按周长换算速度，不同尺寸观感一致）。 */
    duration?: number;
    thickness?: number;
    radius?: number;
    trailLength?: number;
    stars?: number;
    glow?: number;
    sparkle?: boolean;
    direction?: "clockwise" | "counterclockwise";
    hover?: HoverMode;
    clickPulse?: boolean;
    theme?: "dark" | "light";
    /** 是否由本组件绘制底色与文字色（默认 false，交给调用方）。 */
    paint?: boolean;
    backgroundColor?: string;
    textColor?: string;
    /** 静止状态的轨道描边色。 */
    borderColor?: string;
    type?: "button" | "submit" | "reset";
    disabled?: boolean;
    /** 完全不绘制（用于"按钮仍是可点的，但这次不要光"的场景）。 */
    inert?: boolean;
  }>(),
  {
    as: "button",
    color: "",
    trailColor: "",
    duration: 4,
    thickness: 1,
    radius: 12,
    trailLength: 0.3,
    stars: 1,
    glow: 0.6,
    sparkle: false,
    direction: "clockwise",
    hover: "reveal",
    clickPulse: true,
    theme: "light",
    paint: false,
    backgroundColor: "",
    textColor: "",
    borderColor: "",
    type: "button",
    disabled: false,
    inert: false
  }
);

const emit = defineEmits<{ click: [event: MouseEvent] }>();

const THEMES = {
  dark: { surface: "#0c0c0f", text: "#fafafa", track: "rgba(255, 255, 255, 0.14)", light: "#ffffff" },
  light: { surface: "#ffffff", text: "#18181b", track: "rgba(24, 24, 27, 0.12)", light: "#18181b" }
} as const;

const HOVERS: HoverMode[] = ["lap", "brighten", "reveal", "none"];
const BLEED = 48;
const LAP = 0.9;
const TAU = Math.PI * 2;
const WHITE: [number, number, number] = [255, 255, 255];

const clamp = (value: number, min: number, max: number) => Math.min(max, Math.max(min, value));
const wrap = (value: number, total: number) => ((value % total) + total) % total;
const ease = (t: number) => (t < 0.5 ? 4 * t * t * t : 1 - (2 - 2 * t) ** 3 / 2);
const mix = (a: number[], b: number[], t: number): [number, number, number] => [
  a[0] + (b[0] - a[0]) * t,
  a[1] + (b[1] - a[1]) * t,
  a[2] + (b[2] - a[2]) * t
];
const rgba = (rgb: number[], alpha: number) =>
  `rgba(${Math.round(rgb[0])}, ${Math.round(rgb[1])}, ${Math.round(rgb[2])}, ${clamp(alpha, 0, 1).toFixed(3)})`;

let colorContext: CanvasRenderingContext2D | null = null;

function toRgb(color: string): [number, number, number] {
  colorContext = colorContext ?? document.createElement("canvas").getContext("2d");
  if (!colorContext) return WHITE;
  colorContext.fillStyle = "#000000";
  colorContext.fillStyle = color;
  const value = String(colorContext.fillStyle);
  if (value.startsWith("#")) {
    const hex = parseInt(value.slice(1, 7), 16);
    return [(hex >> 16) & 255, (hex >> 8) & 255, hex & 255];
  }
  const parts = value.match(/[\d.]+/g)?.map(Number) ?? WHITE;
  return [parts[0] ?? 255, parts[1] ?? 255, parts[2] ?? 255];
}

interface Segment {
  length: number;
  x: number;
  y: number;
  dx: number;
  dy: number;
  angle: number | null;
}
interface Shape {
  r: number;
  segments: Segment[];
  total: number;
}
interface Point {
  x: number;
  y: number;
  nx: number;
  ny: number;
}

function outline(width: number, height: number, radius: number): Shape {
  const r = Math.max(0, Math.min(radius, width / 2, height / 2));
  const arc = (Math.PI * r) / 2;
  const across = Math.max(0, width - 2 * r);
  const down = Math.max(0, height - 2 * r);
  const segments: Segment[] = [
    { length: across, x: r, y: 0, dx: 1, dy: 0, angle: null },
    { length: arc, x: width - r, y: r, dx: 0, dy: 0, angle: -Math.PI / 2 },
    { length: down, x: width, y: r, dx: 0, dy: 1, angle: null },
    { length: arc, x: width - r, y: height - r, dx: 0, dy: 0, angle: 0 },
    { length: across, x: width - r, y: height, dx: -1, dy: 0, angle: null },
    { length: arc, x: r, y: height - r, dx: 0, dy: 0, angle: Math.PI / 2 },
    { length: down, x: 0, y: height - r, dx: 0, dy: -1, angle: null },
    { length: arc, x: r, y: r, dx: 0, dy: 0, angle: Math.PI }
  ];
  return {
    r,
    segments,
    total: Math.max(
      1,
      segments.reduce((sum, segment) => sum + segment.length, 0)
    )
  };
}

function pointAt(shape: Shape, distance: number, point: Point): Point {
  let s = wrap(distance, shape.total);
  for (const segment of shape.segments) {
    if (segment.length > 0 && s <= segment.length) {
      if (segment.angle === null) {
        point.x = segment.x + segment.dx * s;
        point.y = segment.y + segment.dy * s;
        point.nx = segment.dy;
        point.ny = -segment.dx;
      } else {
        const angle = segment.angle + s / shape.r;
        point.nx = Math.cos(angle);
        point.ny = Math.sin(angle);
        point.x = segment.x + point.nx * shape.r;
        point.y = segment.y + point.ny * shape.r;
      }
      return point;
    }
    s -= segment.length;
  }
  return point;
}

function project(shape: Shape, px: number, py: number): number {
  let best = Infinity;
  let found = 0;
  let offset = 0;
  shape.segments.forEach((segment) => {
    if (segment.length > 0) {
      let s = 0;
      let x = 0;
      let y = 0;
      if (segment.angle === null) {
        s = clamp((px - segment.x) * segment.dx + (py - segment.y) * segment.dy, 0, segment.length);
        x = segment.x + segment.dx * s;
        y = segment.y + segment.dy * s;
      } else {
        let angle = wrap(Math.atan2(py - segment.y, px - segment.x) - segment.angle, TAU);
        if (angle > Math.PI / 2) angle = angle > Math.PI * 1.25 ? 0 : Math.PI / 2;
        s = angle * shape.r;
        x = segment.x + Math.cos(segment.angle + angle) * shape.r;
        y = segment.y + Math.sin(segment.angle + angle) * shape.r;
      }
      const distance = (px - x) ** 2 + (py - y) ** 2;
      if (distance < best) {
        best = distance;
        found = offset + s;
      }
    }
    offset += segment.length;
  });
  return found;
}

const palette = computed(() => THEMES[props.theme] ?? THEMES.light);
const light = computed(() => props.color || palette.value.light);
const painted = computed(() => props.paint || Boolean(props.backgroundColor) || Boolean(props.textColor));

const rootStyle = computed(() => ({
  "--sb-radius": `${Math.max(0, props.radius)}px`,
  "--sb-thickness": `${Math.max(0.5, props.thickness)}px`,
  "--sb-track": props.borderColor || palette.value.track,
  "--sb-surface": props.backgroundColor || palette.value.surface,
  "--sb-text": props.textColor || palette.value.text
}));

interface Settings {
  light: boolean;
  color: string;
  trailColor: string;
  duration: number;
  thickness: number;
  radius: number;
  trailLength: number;
  stars: number;
  glow: number;
  sparkle: boolean;
  direction: 1 | -1;
  hover: HoverMode;
  clickPulse: boolean;
}

function readSettings(): Settings {
  const color = light.value;
  return {
    light: props.theme === "light",
    color,
    trailColor: props.trailColor || color,
    duration: Math.max(0.3, props.duration),
    thickness: Math.max(0.5, props.thickness),
    radius: Math.max(0, props.radius),
    trailLength: clamp(props.trailLength, 0, 1),
    stars: clamp(Math.round(props.stars), 1, 6),
    glow: clamp(props.glow, 0, 1),
    sparkle: props.sparkle,
    direction: props.direction === "counterclockwise" ? -1 : 1,
    hover: HOVERS.includes(props.hover) ? props.hover : "reveal",
    clickPulse: props.clickPulse
  };
}

const rootRef = ref<HTMLElement | null>(null);
const canvasRef = ref<HTMLCanvasElement | null>(null);
const wakeRef = ref<(() => void) | null>(null);

let teardown: (() => void) | null = null;

onMounted(() => {
  const root = rootRef.value;
  const canvas = canvasRef.value;
  const ctx = canvas?.getContext("2d");
  if (!root || !canvas || !ctx) return;

  const point: Point = { x: 0, y: 0, nx: 0, ny: -1 };
  const state = {
    width: 0,
    height: 0,
    dpr: 1,
    phase: 0,
    velocity: 0,
    motion: 0,
    lap: -1,
    time: 0,
    reveal: 0,
    boost: 0,
    flash: 0,
    emit: 0,
    hovered: false,
    focused: false,
    pointerX: 0,
    pointerY: 0,
    visible: true
  };
  const pulses: { origin: number; age: number }[] = [];
  const dust: {
    x: number;
    y: number;
    vx: number;
    vy: number;
    age: number;
    life: number;
    size: number;
    seed: number;
  }[] = [];
  const colors = { key: "", head: WHITE as number[], tail: WHITE as number[] };
  let raf = 0;
  let last = performance.now();
  let alive = true;
  /**
   * 懒初始化：`hover="reveal"` 的按钮在第一次被悬停/聚焦前不分配画布。
   * 数据页一屏几十个按钮，每个 2x 画布要 ~400KB；不悬停就不该付这笔内存。
   */
  let ready = props.hover !== "reveal";

  let resizePending = false;
  const applyMeasure = () => {
    state.width = root.offsetWidth;
    state.height = root.offsetHeight;
    state.dpr = Math.min(window.devicePixelRatio || 1, 2);
    canvas.width = Math.max(1, Math.round((state.width + BLEED * 2) * state.dpr));
    canvas.height = Math.max(1, Math.round((state.height + BLEED * 2) * state.dpr));
  };

  const measure = () => {
    resizePending = true;
    if (ready) wake();
  };

  const local = (event: PointerEvent | MouseEvent): [number, number] => {
    const rect = root.getBoundingClientRect();
    const scaleX = rect.width ? state.width / rect.width : 1;
    const scaleY = rect.height ? state.height / rect.height : 1;
    return [(event.clientX - rect.left) * scaleX, (event.clientY - rect.top) * scaleY];
  };

  const shapeFor = (s: Settings) =>
    outline(
      Math.max(1, state.width - s.thickness),
      Math.max(1, state.height - s.thickness),
      s.radius - s.thickness / 2
    );

  const stroke = (x1: number, y1: number, x2: number, y2: number, width: number, style: string | CanvasGradient) => {
    ctx.lineWidth = width;
    ctx.strokeStyle = style;
    ctx.beginPath();
    ctx.moveTo(x1, y1);
    ctx.lineTo(x2, y2);
    ctx.stroke();
  };

  const drawTrail = (
    s: Settings,
    shape: Shape,
    head: number,
    length: number,
    sign: number,
    intensity: number,
    tip = true
  ) => {
    if (length < 0.5 || intensity <= 0) return;
    const steps = clamp(Math.ceil(length / 2), 2, 90);
    pointAt(shape, head, point);
    let px = point.x;
    let py = point.y;
    for (let i = 1; i <= steps; i++) {
      pointAt(shape, head - sign * length * (i / steps), point);
      const u = 1 - (i - 0.5) / steps;
      const fade = u * u * intensity;
      let tone = mix(colors.tail, colors.head, u);
      if (!s.light) tone = mix(tone, WHITE, u ** 6 * 0.65);
      ctx.lineCap = tip && i === 1 ? "round" : "butt";
      stroke(px, py, point.x, point.y, 2 + 6 * s.glow, rgba(tone, fade * (s.light ? 0.1 : 0.2) * s.glow));
      stroke(px, py, point.x, point.y, s.thickness, rgba(tone, fade));
      px = point.x;
      py = point.y;
    }
  };

  const drawHead = (s: Settings, x: number, y: number, intensity: number, twinkle: number) => {
    if (intensity <= 0) return;
    const tone = colors.head;
    const reach = (12 + 40 * s.glow) * (s.light ? 0.6 : 1);
    const bloom = ctx.createRadialGradient(x, y, 0, x, y, reach);
    const strength = (s.light ? 0.08 : 0.4) * s.glow * intensity;
    bloom.addColorStop(0, rgba(tone, strength));
    bloom.addColorStop(0.2, rgba(tone, strength * 0.4));
    bloom.addColorStop(0.5, rgba(tone, strength * 0.1));
    bloom.addColorStop(1, rgba(tone, 0));
    ctx.fillStyle = bloom;
    ctx.fillRect(x - reach, y - reach, reach * 2, reach * 2);
    if (!s.sparkle) return;

    const size = (1 + s.thickness * 0.6) * (s.light ? 0.85 : 1);
    const core = ctx.createRadialGradient(x, y, 0, x, y, size * 2.2);
    core.addColorStop(0, rgba(s.light ? tone : WHITE, intensity));
    core.addColorStop(s.light ? 0.3 : 0.4, rgba(s.light ? tone : mix(tone, WHITE, 0.5), intensity * 0.9));
    core.addColorStop(s.light ? 0.55 : 1, rgba(tone, s.light ? intensity * 0.12 : 0));
    core.addColorStop(1, rgba(tone, 0));
    ctx.fillStyle = core;
    ctx.beginPath();
    ctx.arc(x, y, size * 2.2, 0, TAU);
    ctx.fill();

    const spike = (3 + 4 * s.glow + s.thickness * 1.5) * twinkle;
    const center = s.light ? tone : WHITE;
    const horizontal = ctx.createLinearGradient(x - spike, y, x + spike, y);
    horizontal.addColorStop(0, rgba(tone, 0));
    horizontal.addColorStop(0.5, rgba(center, intensity * 0.95));
    horizontal.addColorStop(1, rgba(tone, 0));
    stroke(x - spike, y, x + spike, y, s.light ? 0.75 : 1, horizontal);
    const vertical = ctx.createLinearGradient(x, y - spike, x, y + spike);
    vertical.addColorStop(0, rgba(tone, 0));
    vertical.addColorStop(0.5, rgba(center, intensity * 0.95));
    vertical.addColorStop(1, rgba(tone, 0));
    stroke(x, y - spike, x, y + spike, s.light ? 0.75 : 1, vertical);
  };

  const spawnDust = (x: number, y: number, nx: number, ny: number, speed: number) => {
    if (dust.length > 48) return;
    const push = 3 + Math.random() * 10;
    const drift = (Math.random() - 0.5) * 8;
    dust.push({
      x: x + nx * (Math.random() * 3 - 1),
      y: y + ny * (Math.random() * 3 - 1),
      vx: nx * push - ny * drift - speed * -ny * 0.04,
      vy: ny * push + nx * drift - speed * nx * 0.04,
      age: 0,
      life: 0.35 + Math.random() * 0.5,
      size: 0.45 + Math.random() * 0.7,
      seed: Math.random() * TAU
    });
  };

  const draw = (base: Settings, shape: Shape) => {
    const s: Settings =
      state.boost > 0.001 ? { ...base, glow: Math.min(1.5, base.glow + 0.4 * state.boost) } : base;
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.clearRect(0, 0, canvas.width, canvas.height);
    if (state.width < 2 || state.height < 2) return;
    const offset = (BLEED + s.thickness / 2) * state.dpr;
    ctx.setTransform(state.dpr, 0, 0, state.dpr, offset, offset);
    ctx.globalCompositeOperation = s.light ? "source-over" : "lighter";
    ctx.lineCap = "butt";

    const total = shape.total;
    const spacing = total / s.stars;
    const speed = Math.abs(state.motion);
    const sign = state.motion >= 0 ? 1 : -1;
    const span = s.trailLength * s.duration;
    const length = Math.min(speed * span, spacing * 0.92, total * 0.6);
    const intensity = state.reveal * (1 + 0.4 * state.boost + 0.6 * state.flash);

    const ring = state.flash * (s.light ? 0.26 : 0.46) + state.boost * state.reveal * (s.light ? 0.07 : 0.12);
    if (ring > 0.005) {
      ctx.lineWidth = s.thickness + 2 * s.glow;
      ctx.strokeStyle = rgba(colors.head, ring);
      ctx.beginPath();
      ctx.roundRect(
        0,
        0,
        Math.max(1, state.width - s.thickness),
        Math.max(1, state.height - s.thickness),
        Math.max(0, shape.r)
      );
      ctx.stroke();
    }

    const still = clamp(1 - speed / Math.max(1, (total / s.duration) * 0.6), 0, 1) * Math.min(1, intensity);
    const rest = (10 + 14 * s.glow + s.thickness * 2) * still;
    for (let i = 0; i < s.stars; i++) {
      const head = state.phase + i * spacing;
      drawTrail(s, shape, head, length, sign, Math.min(1, intensity));
      if (still > 0.01) {
        drawTrail(s, shape, head, rest, 1, still, false);
        drawTrail(s, shape, head, rest, -1, still, false);
      }
    }

    pulses.forEach((pulse) => {
      const progress = pulse.age / 0.65;
      const fade = (1 - progress) ** 2;
      const travel = (total / 2) * (1 - (1 - Math.min(1, pulse.age / 0.5)) ** 2);
      const tail = Math.min(travel, total * 0.16);
      [1, -1].forEach((way) => {
        const front = pulse.origin + way * travel;
        drawTrail(s, shape, front, tail, way, fade);
        pointAt(shape, front, point);
        drawHead(s, point.x, point.y, fade * 0.8, 0.8);
      });
    });

    for (let i = 0; i < s.stars; i++) {
      pointAt(shape, state.phase + i * spacing, point);
      const twinkle = 0.82 + 0.18 * Math.sin(state.time * 6.1 + i * 2.3) * Math.sin(state.time * 2.7 + i);
      drawHead(s, point.x, point.y, Math.min(1.3, intensity), twinkle);
    }

    dust.forEach((mote) => {
      const left = 1 - mote.age / mote.life;
      const shimmer = 0.45 + 0.55 * Math.sin(state.time * 20 + mote.seed);
      const alpha = left * shimmer * state.reveal * (s.light ? 0.35 : 0.9);
      if (alpha <= 0.01) return;
      ctx.fillStyle = rgba(s.light ? colors.head : mix(colors.tail, WHITE, 0.6), alpha);
      ctx.beginPath();
      ctx.arc(mote.x, mote.y, mote.size * (0.6 + 0.4 * left), 0, TAU);
      ctx.fill();
    });
  };

  const frame = (now: number) => {
    raf = 0;
    if (resizePending) {
      resizePending = false;
      applyMeasure();
    }
    if (!alive) return;
    // 禁用/静默：不画、不排帧，并且把上一次的残影擦掉（否则会留下一条静止的光）
    if (props.disabled || props.inert) {
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.clearRect(0, 0, canvas.width, canvas.height);
      return;
    }
    const s = readSettings();
    const reduced = reducedMotionNow();
    const dt = Math.min(0.05, Math.max(0.001, (now - last) / 1000));
    last = now;
    state.time += dt;

    const key = `${s.color}|${s.trailColor}`;
    if (key !== colors.key) {
      colors.key = key;
      colors.head = toRgb(s.color);
      colors.tail = toRgb(s.trailColor);
    }

    const shape = shapeFor(s);
    const total = shape.total;
    const spacing = total / s.stars;
    const engaged = state.hovered || state.focused;
    const cruise = reduced ? 0 : (s.direction * total) / s.duration;

    const revealTarget = s.hover === "reveal" && !engaged ? 0 : 1;
    state.reveal +=
      (revealTarget - state.reveal) * (1 - Math.exp(-dt / (revealTarget > state.reveal ? 0.16 : 0.45)));
    const boostTarget = s.hover === "brighten" && engaged ? 1 : 0;
    state.boost += (boostTarget - state.boost) * (1 - Math.exp(-dt / (boostTarget > state.boost ? 0.18 : 0.5)));
    state.flash *= Math.exp(-dt / 0.22);

    state.velocity += (cruise - state.velocity) * (1 - Math.exp(-dt / 0.45));
    let extra = 0;
    if (state.lap >= 0) {
      const before = ease(Math.min(1, state.lap / LAP));
      state.lap += dt;
      extra = (ease(Math.min(1, state.lap / LAP)) - before) * total * s.direction;
      if (state.lap >= LAP) state.lap = -1;
    }
    state.motion = state.velocity + extra / dt;
    state.phase = wrap(state.phase + state.velocity * dt + extra, total);

    const pace = Math.abs(state.motion) / Math.max(1, Math.abs(total / s.duration));
    if (s.sparkle && !reduced && state.reveal > 0.05) {
      state.emit += dt * (2 + 6 * Math.min(2, pace)) * s.stars;
      while (state.emit > 1) {
        state.emit -= 1;
        pointAt(shape, state.phase + Math.floor(Math.random() * s.stars) * spacing, point);
        spawnDust(point.x, point.y, point.nx, point.ny, state.motion);
      }
    }
    for (let i = dust.length - 1; i >= 0; i--) {
      const mote = dust[i]!;
      mote.age += dt;
      mote.x += mote.vx * dt;
      mote.y += mote.vy * dt;
      mote.vx *= Math.exp(-dt * 2.2);
      mote.vy *= Math.exp(-dt * 2.2);
      if (mote.age >= mote.life) dust.splice(i, 1);
    }
    for (let i = pulses.length - 1; i >= 0; i--) {
      pulses[i]!.age += dt;
      if (pulses[i]!.age >= 0.65) pulses.splice(i, 1);
    }

    draw(s, shape);

    const settling =
      Math.abs(revealTarget - state.reveal) > 0.002 ||
      Math.abs(boostTarget - state.boost) > 0.002 ||
      state.flash > 0.01 ||
      pulses.length > 0 ||
      dust.length > 0;
    const moving = Math.abs(state.motion) > 0.05 || cruise !== 0 || state.lap >= 0;
    const showing = state.reveal > 0.002 || revealTarget > 0;
    if (state.visible && (settling || (moving && showing) || state.hovered)) raf = requestAnimationFrame(frame);
  };

  const wake = () => {
    if (!ready || raf || !alive || !state.visible || props.disabled || props.inert) return;
    last = performance.now();
    raf = requestAnimationFrame(frame);
  };
  wakeRef.value = wake;

  /** 首次交互时把画布建起来（尺寸在下一帧量，避免 forced reflow 卡住悬停）。 */
  const ensure = () => {
    if (ready) return;
    ready = true;
    resizePending = true;
  };

  const onEnter = (event: PointerEvent) => {
    if (props.disabled || props.inert) return;
    ensure();
    // 首次悬停：先把尺寸量出来，否则"从指针落点亮起"会退化成从 0 号点亮起
    if (resizePending) {
      resizePending = false;
      applyMeasure();
    }
    const s = readSettings();
    [state.pointerX, state.pointerY] = local(event);
    state.hovered = true;
    if (s.hover === "reveal" && state.reveal < 0.15) {
      state.phase = project(shapeFor(s), state.pointerX - s.thickness / 2, state.pointerY - s.thickness / 2);
      state.velocity = 0;
    }
    if (s.hover === "lap" && state.lap < 0 && !reducedMotionNow()) state.lap = 0;
    wake();
  };
  const onLeave = () => {
    state.hovered = false;
    wake();
  };
  const pulse = (origin: number) => {
    if (!readSettings().clickPulse) return;
    pulses.push({ origin, age: 0 });
    if (pulses.length > 4) pulses.shift();
    state.flash = 1;
    wake();
  };
  const onDown = (event: PointerEvent) => {
    if (event.button !== 0 && event.pointerType === "mouse") return;
    if (props.disabled || props.inert) return;
    ensure();
    const s = readSettings();
    const [x, y] = local(event);
    pulse(project(shapeFor(s), x - s.thickness / 2, y - s.thickness / 2));
  };
  const onClick = (event: MouseEvent) => {
    if (event.detail === 0) pulse(state.phase);
    emit("click", event);
  };
  const onFocus = () => {
    ensure();
    state.focused = root.matches(":focus-visible");
    if (state.focused && readSettings().hover === "lap" && state.lap < 0 && !reducedMotionNow()) state.lap = 0;
    wake();
  };
  const onBlur = () => {
    state.focused = false;
    wake();
  };

  const resizeObserver = new ResizeObserver(measure);
  resizeObserver.observe(root);
  const visibility =
    typeof IntersectionObserver === "undefined"
      ? null
      : new IntersectionObserver((entries) => {
          state.visible = entries.some((entry) => entry.isIntersecting);
          if (state.visible) wake();
        });
  visibility?.observe(root);

  root.addEventListener("pointerenter", onEnter);
  root.addEventListener("pointerleave", onLeave);
  root.addEventListener("pointerdown", onDown);
  root.addEventListener("click", onClick);
  root.addEventListener("focus", onFocus);
  root.addEventListener("blur", onBlur);
  measure();

  teardown = () => {
    alive = false;
    wakeRef.value = null;
    cancelAnimationFrame(raf);
    resizeObserver.disconnect();
    visibility?.disconnect();
    root.removeEventListener("pointerenter", onEnter);
    root.removeEventListener("pointerleave", onLeave);
    root.removeEventListener("pointerdown", onDown);
    root.removeEventListener("click", onClick);
    root.removeEventListener("focus", onFocus);
    root.removeEventListener("blur", onBlur);
  };
});

onBeforeUnmount(() => {
  teardown?.();
  teardown = null;
});

watch(
  () => [
    props.color,
    props.trailColor,
    props.hover,
    props.duration,
    props.radius,
    props.thickness,
    props.glow,
    props.disabled,
    props.inert
  ],
  () => wakeRef.value?.()
);
</script>

<template>
  <component
    :is="as"
    ref="rootRef"
    class="star-border"
    :class="{ 'star-border--painted': painted }"
    :style="rootStyle"
    :type="as === 'button' ? type : undefined"
    :disabled="as === 'button' ? disabled : undefined"
    :aria-disabled="disabled || undefined"
    :data-star-hover="hover"
  >
    <canvas ref="canvasRef" class="star-border__light" aria-hidden="true" />
    <slot />
  </component>
</template>

<style scoped>
/*
 * 只负责「形状 + 光」，不写底色/内边距/字体：
 * 这些属于调用方（AppButton / 页面自己的类），否则 scoped 样式同权重相撞时
 * 会由打包顺序决定胜负——这类"看运气"的样式必须避免。
 */
.star-border {
  position: relative;
  isolation: isolate;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  margin: 0;
  border-radius: var(--sb-radius, 12px);
  text-decoration: none;
  -webkit-tap-highlight-color: transparent;
}

/* 静止轨道：不抢既有边框，只补一圈极细的内描边，作为光的"跑道" */
.star-border::before {
  content: "";
  position: absolute;
  inset: 0;
  z-index: -1;
  border-radius: inherit;
  box-shadow: inset 0 0 0 var(--sb-thickness, 1px) var(--sb-track);
  pointer-events: none;
}

.star-border__light {
  position: absolute;
  top: -48px;
  left: -48px;
  z-index: -1;
  width: calc(100% + 96px);
  height: calc(100% + 96px);
  pointer-events: none;
}

/* 独立使用（不套 AppButton）时才自绘表面 */
.star-border--painted {
  gap: 0.5rem;
  padding: 0.875rem 1.5rem;
  border: 0;
  background: var(--sb-surface);
  color: var(--sb-text);
  font: inherit;
  font-weight: 500;
  line-height: 1.25;
}

button.star-border,
a.star-border {
  cursor: pointer;
}

.star-border:focus-visible {
  outline: 2px solid var(--sb-track);
  outline-offset: 3px;
}

.star-border:disabled,
.star-border[aria-disabled="true"] {
  cursor: not-allowed;
}

@media (prefers-reduced-motion: reduce) {
  .star-border__light {
    display: none;
  }
}
</style>
