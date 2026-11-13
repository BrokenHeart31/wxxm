<script setup lang="ts">
/**
 * PromptBar · AI 助手输入条（移植自 React Bits，Vue 3 重写）。
 *
 * <p><b>它解决什么</b>：助手输入不是"一个大 textarea + 一个按钮"。真正要同时表达：
 * 这次问什么、用哪个模型、带了哪些附件、正在生成还是可以发送。把这些挤进一个卡片里，
 * 输入区就不能只是输入区。
 *
 * <p><b>本轮对上游做的裁剪（按项目实际能力）</b>：
 * <ul>
 *   <li>去掉语音听写与文件上传：助手接口不支持附件，伪造入口比没有入口更糟；</li>
 *   <li>保留 `@` / `/` 菜单：`/` 是提示词模板（纯文本插入，后端无需改动）；</li>
 *   <li>保留 effort 滑杆但默认不传：当前后端没有 effort 参数，传空数组即隐藏；</li>
 *   <li>模型选择接的是 `assistantApi.models()` 的真实探测结果，不可用项禁用。</li>
 * </ul>
 *
 * <p><b>状态诚实</b>：`busy` 时发送键变成"停止"，箭头↔方块做形变；父组件取消后必须回传
 * `busy=false`，否则会留下一个按不动的方块。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { reducedMotionNow } from "@/utils/motionPref";
import AppIcon from "./AppIcon.vue";

export interface PromptBarSource {
  key: string;
  name: string;
  description?: string;
  icon?: string;
  attach?: boolean;
}
export interface PromptBarCommand {
  key: string;
  name: string;
  description?: string;
}
export interface PromptBarModel {
  key: string;
  name: string;
  tag?: string;
  disabled?: boolean;
}
export interface PromptBarPayload {
  attachments: string[];
  model: string;
  effort: string;
}

const props = withDefaults(
  defineProps<{
    modelValue?: string;
    placeholder?: string;
    sources?: PromptBarSource[];
    commands?: PromptBarCommand[];
    models?: PromptBarModel[];
    defaultModel?: string;
    efforts?: string[];
    defaultEffort?: string;
    busy?: boolean;
    disabled?: boolean;
    background?: string;
    color?: string;
    menuBackground?: string;
    sparkColor?: string;
    sparkBoost?: number;
    width?: number | string;
    radius?: number;
    maxRows?: number;
    morphDuration?: number;
    squash?: number;
    tilt?: number;
    pressScale?: number;
    /** 输入框 id，便于外部 <label for> 关联。 */
    inputId?: string;
    ariaLabel?: string;
    /** 输入框下方的说明（安全边界、快捷键等）。 */
    hint?: string;
    /** 允许空内容发送（例如"按工单背景分析"这类由服务端补全上下文的入口）。 */
    allowEmpty?: boolean;
    /** `busy` 时能否取消。false 时发送键变成禁用的"生成中"转轮，而不是一个按了没反应的停止键。 */
    stoppable?: boolean;
  }>(),
  {
    modelValue: "",
    placeholder: "问点什么…",
    sources: () => [],
    commands: () => [],
    models: () => [],
    defaultModel: "",
    efforts: () => [],
    defaultEffort: "",
    busy: false,
    disabled: false,
    background: "#ffffff",
    color: "#0f1a1b",
    menuBackground: "#ffffff",
    sparkColor: "#12b79b",
    sparkBoost: 1,
    width: 520,
    radius: 14,
    maxRows: 6,
    morphDuration: 240,
    squash: 0.12,
    tilt: 8,
    pressScale: 0.96,
    inputId: "",
    ariaLabel: "助手提问",
    hint: "",
    allowEmpty: false,
    stoppable: true
  }
);

const emit = defineEmits<{
  "update:modelValue": [value: string];
  send: [text: string, payload: PromptBarPayload];
  stop: [];
  attach: [];
  dictate: [];
  "update:model": [value: string];
  "effort-change": [value: string];
}>();

const ARROW_UP = [12, 4.5, 18.5, 11, 14.25, 11, 14.25, 19.5, 9.75, 19.5, 9.75, 11, 5.5, 11];
const SQUARE = [12, 6, 18, 6, 18, 12, 18, 18, 6, 18, 6, 12, 6, 6];
const LINE = 22;
const EDGE = 11;

const rootRef = ref<HTMLElement | null>(null);
const inputRef = ref<HTMLTextAreaElement | null>(null);
const rowRefs = ref<HTMLElement[]>([]);
const sparkRef = ref<HTMLCanvasElement | null>(null);

const draft = ref(props.modelValue);
const attachments = ref<string[]>([]);
const modelKey = ref(props.defaultModel);
const plusOpen = ref(false);
const modelOpen = ref(false);
const effortOpen = ref(false);
const dismissed = ref(false);
const active = ref(0);
const pressed = ref(false);
const listening = ref(false);

const effortIndex = ref(
  props.efforts.indexOf(props.defaultEffort) >= 0
    ? props.efforts.indexOf(props.defaultEffort)
    : Math.floor((props.efforts.length - 1) / 2)
);

const model = computed(() => props.models.find((item) => item.key === modelKey.value) ?? props.models[0] ?? null);
const level = computed(() => props.efforts[effortIndex.value] ?? "");
const maxed = computed(() => props.efforts.length > 1 && effortIndex.value === props.efforts.length - 1);

interface Token {
  kind: "at" | "slash";
  query: string;
  start: number;
}

function parseToken(value: string): Token | null {
  const match = /(^|\s)([@/])([\w-]*)$/.exec(value);
  if (!match) return null;
  return {
    kind: match[2] === "@" ? "at" : "slash",
    query: (match[3] ?? "").toLowerCase(),
    start: match.index + (match[1] ?? "").length
  };
}

const token = computed(() => (dismissed.value ? null : parseToken(draft.value)));
const open = computed<"at" | "slash" | "model" | "effort" | null>(() => {
  if (plusOpen.value) return "at";
  if (token.value) return token.value.kind;
  if (modelOpen.value) return "model";
  if (effortOpen.value) return "effort";
  return null;
});
const query = computed(() => (plusOpen.value ? "" : (token.value?.query ?? "")));

interface Row {
  key: string;
  name: string;
  description?: string;
  tag?: string;
  icon?: string;
  attach?: boolean;
  disabled?: boolean;
}

const list = computed<Row[]>(() => {
  if (open.value === "at") {
    return props.sources
      .filter((source) => source.name.toLowerCase().includes(query.value))
      .map((source) => ({ ...source }));
  }
  if (open.value === "slash") {
    return props.commands
      .filter((command) => command.name.replace(/^\//, "").toLowerCase().startsWith(query.value))
      .map((command) => ({ ...command }));
  }
  if (open.value === "model") {
    return props.models.map((item) => ({ key: item.key, name: item.name, tag: item.tag, disabled: item.disabled }));
  }
  return [];
});
const cursor = computed(() => Math.min(active.value, Math.max(0, list.value.length - 1)));
const canSend = computed(
  () =>
    (props.allowEmpty || draft.value.trim().length > 0 || attachments.value.length > 0) &&
    !props.disabled
);
const armed = computed(() => props.busy || canSend.value);

const rootStyle = computed(
  () =>
    ({
      "--pb-bg": props.background,
      "--pb-ink": props.color,
      "--pb-menu": props.menuBackground,
      "--pb-w": typeof props.width === "number" ? `${props.width}px` : props.width,
      "--pb-radius": `${props.radius}px`,
      "--pb-spark": props.sparkColor,
      "--pb-press": String(props.pressScale)
    }) as Record<string, string>
);

/* ------------------------------- 发送键形变 ------------------------------- */
const glyph = ref(props.busy ? 1 : 0);
const glyphDir = ref(props.busy ? 1 : -1);
let glyphRaf = 0;

const mix = (a: number, b: number, t: number) => a + (b - a) * t;
function pathAt(a: number[], b: number[], t: number): string {
  let d = "";
  for (let i = 0; i < a.length; i += 2) {
    d += `${i ? "L" : "M"}${mix(a[i]!, b[i]!, t).toFixed(2)} ${mix(a[i + 1]!, b[i + 1]!, t).toFixed(2)}`;
  }
  return `${d}Z`;
}

const glyphPath = computed(() => pathAt(ARROW_UP, SQUARE, glyph.value));
const glyphStyle = computed(() => {
  const goo = reduced() ? 0 : Math.sin(glyph.value * Math.PI);
  if (!goo) return {};
  const sx = 1 - props.squash * goo;
  return { transform: `rotate(${glyphDir.value * props.tilt * goo}deg) scale(${sx}, ${1 / sx})` };
});

function reduced(): boolean {
  return reducedMotionNow();
}

function animateGlyph(target: number): void {
  cancelAnimationFrame(glyphRaf);
  const from = glyph.value;
  if (from === target) return;
  glyphDir.value = target > from ? 1 : -1;
  if (reduced() || props.morphDuration <= 0) {
    glyph.value = target;
    return;
  }
  const started = performance.now();
  const step = (now: number) => {
    const k = Math.min(1, (now - started) / props.morphDuration);
    const eased = k < 0.5 ? 4 * k * k * k : 1 - (2 - 2 * k) ** 3 / 2;
    glyph.value = from + (target - from) * eased;
    if (k < 1) glyphRaf = requestAnimationFrame(step);
  };
  glyphRaf = requestAnimationFrame(step);
}

/* ------------------------------- 输入与菜单 ------------------------------- */
let selfFocus = false;

function focusInput(): void {
  // 由工具按钮主动聚焦时不要再触发 "focus = 关闭菜单"，否则菜单刚打开就被自己关掉
  selfFocus = true;
  inputRef.value?.focus({ preventScroll: true });
  selfFocus = false;
}

function onInputFocus(): void {
  if (!selfFocus) closeMenus();
}

function closeMenus(): void {
  plusOpen.value = false;
  modelOpen.value = false;
  effortOpen.value = false;
}

function autoGrow(): void {
  const el = inputRef.value;
  if (!el) return;
  el.style.height = "0px";
  const max = LINE * props.maxRows;
  el.style.height = `${Math.min(el.scrollHeight, max)}px`;
  el.style.overflowY = el.scrollHeight > max ? "auto" : "hidden";
}

function pick(row: Row): void {
  if (open.value === "model") {
    if (row.disabled) return;
    modelKey.value = row.key;
    emit("update:model", row.key);
    modelOpen.value = false;
    focusInput();
    return;
  }
  const head = token.value ? draft.value.slice(0, token.value.start) : draft.value;
  if (row.attach) {
    draft.value = head;
    emit("attach");
  } else if (open.value === "at") {
    draft.value = `${head}@${row.name} `;
  } else {
    draft.value = `${head}${row.name} `;
  }
  plusOpen.value = false;
  dismissed.value = false;
  focusInput();
}

function send(): void {
  if (!canSend.value || props.busy) return;
  const text = draft.value.trim();
  emit("send", text, {
    attachments: [...attachments.value],
    model: model.value?.key ?? "",
    effort: level.value
  });
  draft.value = "";
  attachments.value = [];
  dismissed.value = false;
  closeMenus();
  focusInput();
}

function toggleListen(): void {
  if (listening.value) {
    listening.value = false;
    return;
  }
  listening.value = true;
  emit("dictate");
}

function onKeydown(event: KeyboardEvent): void {
  if (open.value && list.value.length) {
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      const step = event.key === "ArrowDown" ? 1 : list.value.length - 1;
      active.value = (cursor.value + step) % list.value.length;
      return;
    }
    if ((event.key === "Enter" && !event.shiftKey) || event.key === "Tab") {
      event.preventDefault();
      const row = list.value[cursor.value];
      if (row) pick(row);
      return;
    }
  }
  if (event.key === "Escape") {
    if (open.value) {
      event.preventDefault();
      dismissed.value = true;
      closeMenus();
    }
    return;
  }
  if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    send();
  }
}

function setEffort(index: number): void {
  const next = Math.max(0, Math.min(props.efforts.length - 1, index));
  if (next === effortIndex.value) return;
  effortIndex.value = next;
  emit("effort-change", props.efforts[next] ?? "");
}

function effortFromPointer(event: PointerEvent): void {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect();
  const k = (event.clientX - rect.left - EDGE) / Math.max(1, rect.width - 2 * EDGE);
  setEffort(Math.round(k * (props.efforts.length - 1)));
}

function onEffortKey(event: KeyboardEvent): void {
  const step =
    event.key === "ArrowRight" || event.key === "ArrowUp" ? 1 : event.key === "ArrowLeft" || event.key === "ArrowDown" ? -1 : 0;
  if (step) {
    event.preventDefault();
    setEffort(effortIndex.value + step);
  } else if (event.key === "Home") {
    event.preventDefault();
    setEffort(0);
  } else if (event.key === "End") {
    event.preventDefault();
    setEffort(props.efforts.length - 1);
  } else if (event.key === "Escape") {
    effortOpen.value = false;
    focusInput();
  }
}

const stepAt = (index: number) =>
  `calc(${EDGE}px + (100% - ${EDGE * 2}px) * ${index / Math.max(1, props.efforts.length - 1)})`;
const fillAt = (index: number) =>
  index === props.efforts.length - 1 ? "100%" : `calc(${stepAt(index)} + 7px)`;

const glowStyle = computed(() => {
  const row = rowRefs.value[cursor.value];
  if (!open.value || open.value === "effort" || !row) return { opacity: "0" };
  return { top: `${row.offsetTop}px`, height: `${row.offsetHeight}px`, opacity: "1" };
});

/* ------------------------------- 打字火花（仅在最高档位） ------------------------------- */
let sparkRaf = 0;
let sparkCleanup: (() => void) | null = null;
const typing = { energy: 0 };

function stopSparks(): void {
  cancelAnimationFrame(sparkRaf);
  sparkRaf = 0;
  sparkCleanup?.();
  sparkCleanup = null;
}

function startSparks(): void {
  const canvas = sparkRef.value;
  if (!canvas || !maxed.value || reduced()) return;
  const ctx = canvas.getContext("2d");
  if (!ctx) return;
  let width = 0;
  let height = 0;
  let last = performance.now();
  let due = 0;
  let speed = 1;
  let pulse = 0;
  const parts: { x: number; y: number; r: number; vy: number; sway: number; phase: number; life: number; span: number }[] = [];

  const resize = () => {
    const rect = canvas.getBoundingClientRect();
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    width = rect.width;
    height = rect.height;
    canvas.width = Math.round(width * dpr);
    canvas.height = Math.round(height * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  };
  const spawn = (burst: boolean) => {
    parts.push({
      x: Math.random() * width,
      y: burst ? height * (0.2 + Math.random() * 0.8) : height + 3,
      r: 0.9 + Math.random() * 1.1,
      vy: -(7 + Math.random() * 9),
      sway: (Math.random() - 0.5) * 10,
      phase: Math.random() * Math.PI * 2,
      life: burst ? Math.random() * 1.2 : 0,
      span: 2.4 + Math.random() * 2.4
    });
  };
  const tick = (now: number) => {
    const dt = Math.min(0.05, (now - last) / 1000);
    last = now;
    typing.energy *= Math.exp(-dt / 0.8);
    pulse *= Math.exp(-dt / 0.16);
    if (typing.energy > 0.4) pulse = Math.max(pulse, typing.energy);
    const energy = typing.energy * props.sparkBoost;
    speed += (1 + energy * 6 - speed) * (1 - Math.exp(-dt / 0.15));
    due += dt;
    while (due > 0.14) {
      due -= 0.14;
      if (parts.length < 30) spawn(false);
    }
    ctx.clearRect(0, 0, width, height);
    ctx.fillStyle = props.sparkColor;
    ctx.shadowColor = props.sparkColor;
    ctx.shadowBlur = 6 + energy * 10 + pulse * 6;
    for (let i = parts.length - 1; i >= 0; i -= 1) {
      const p = parts[i]!;
      p.life += dt;
      if (p.life > p.span) {
        parts.splice(i, 1);
        continue;
      }
      const k = p.life / p.span;
      const twinkle = 0.7 + 0.3 * Math.sin((now / 160) * (1 + energy) + p.phase);
      p.y += p.vy * dt * speed;
      if (p.y < -4) {
        p.y = height + 3;
        p.x = Math.random() * width;
      }
      const edge = Math.min(1, Math.max(0, p.y / 14), Math.max(0, (height - p.y) / 14));
      ctx.globalAlpha = Math.min(1, Math.sin(k * Math.PI) * (0.9 + energy * 0.25) * twinkle) * edge;
      ctx.beginPath();
      ctx.arc(
        p.x + Math.sin((now / 900) * (1 + energy * 0.8) + p.phase) * p.sway,
        p.y,
        p.r * twinkle * (1 + energy * 0.35),
        0,
        Math.PI * 2
      );
      ctx.fill();
    }
    sparkRaf = requestAnimationFrame(tick);
  };
  resize();
  for (let i = 0; i < 26; i += 1) spawn(true);
  const observer = new ResizeObserver(resize);
  observer.observe(canvas);
  sparkCleanup = () => observer.disconnect();
  sparkRaf = requestAnimationFrame(tick);
}

watch(maxed, (value) => {
  stopSparks();
  if (value) void nextTick(startSparks);
});

/* ------------------------------- 生命周期 ------------------------------- */
watch(
  () => props.busy,
  (busy) => animateGlyph(busy ? 1 : 0)
);

watch(
  () => props.modelValue,
  (value) => {
    if (value !== draft.value) draft.value = value;
  }
);

watch(draft, (value) => {
  emit("update:modelValue", value);
  void nextTick(autoGrow);
});

watch(
  () => props.defaultModel,
  (value) => {
    if (value && value !== modelKey.value) modelKey.value = value;
  }
);

function onDocumentPointerDown(event: PointerEvent): void {
  if (!rootRef.value?.contains(event.target as Node)) closeMenus();
}

onMounted(() => {
  autoGrow();
  document.addEventListener("pointerdown", onDocumentPointerDown);
  if (maxed.value) startSparks();
});

onBeforeUnmount(() => {
  document.removeEventListener("pointerdown", onDocumentPointerDown);
  cancelAnimationFrame(glyphRaf);
  stopSparks();
});

defineExpose({ focus: focusInput, clear: () => (draft.value = "") });
</script>

<template>
  <div
    ref="rootRef"
    class="prompt-bar"
    :data-busy="busy ? '' : undefined"
    :data-max="maxed ? '' : undefined"
    :data-disabled="disabled ? '' : undefined"
    :style="rootStyle"
  >
    <div
      v-if="open"
      class="prompt-bar__menu"
      :class="`prompt-bar__menu--${open}`"
      :role="open === 'effort' ? 'dialog' : 'listbox'"
      :aria-label="open === 'at' ? '可引用项' : open === 'slash' ? '命令' : open === 'model' ? '模型来源' : '思考强度'"
    >
      <template v-if="open === 'effort'">
        <div class="prompt-bar__effort-head">
          <span class="prompt-bar__effort-title">强度</span>
          <span class="prompt-bar__effort-level">{{ level }}</span>
          <AppIcon name="info" :size="13" class="prompt-bar__effort-help" />
        </div>
        <div class="prompt-bar__effort-ends"><span>更快</span><span>更准</span></div>
        <div
          class="prompt-bar__effort-track"
          role="slider"
          tabindex="0"
          aria-label="思考强度"
          :aria-valuemin="0"
          :aria-valuemax="Math.max(0, efforts.length - 1)"
          :aria-valuenow="effortIndex"
          :aria-valuetext="level"
          :style="{ '--pb-effort-x': stepAt(effortIndex), '--pb-effort-fill': fillAt(effortIndex) }"
          @pointerdown="(event) => { if (event.button !== 0) return; (event.currentTarget as HTMLElement).focus({ preventScroll: true }); effortFromPointer(event); }"
          @pointermove="(event) => { if (event.buttons & 1) effortFromPointer(event); }"
          @keydown="onEffortKey"
        >
          <span class="prompt-bar__effort-fill" />
          <i v-for="(label, index) in efforts" :key="label" class="prompt-bar__effort-dot" :style="{ left: stepAt(index) }" />
          <span class="prompt-bar__effort-thumb" />
        </div>
      </template>

      <template v-else>
        <span class="prompt-bar__glow" :style="glowStyle" aria-hidden="true" />
        <button
          v-for="(row, index) in list"
          :key="row.key"
          :ref="(el) => { rowRefs[index] = el as HTMLElement; }"
          type="button"
          role="option"
          :aria-selected="index === cursor"
          :aria-disabled="row.disabled || undefined"
          class="prompt-bar__row"
          :class="{ 'prompt-bar__row--off': row.disabled }"
          @mousedown.prevent
          @pointerenter="active = index"
          @click="pick(row)"
        >
          <span v-if="open === 'at' && row.icon" class="prompt-bar__row-icon">
            <AppIcon :name="row.icon" :size="14" />
          </span>
          <span class="prompt-bar__row-name">{{ row.name }}</span>
          <span v-if="row.description" class="prompt-bar__row-desc">{{ row.description }}</span>
          <template v-if="open === 'model'">
            <span v-if="row.tag" class="prompt-bar__row-tag">{{ row.tag }}</span>
            <span class="prompt-bar__row-check" :data-on="row.key === model?.key ? '' : undefined">
              <AppIcon name="check" :size="12" />
            </span>
          </template>
        </button>
        <div v-if="list.length === 0" class="prompt-bar__empty">没有匹配“{{ query }}”</div>
      </template>
    </div>

    <div class="prompt-bar__field" @click="focusInput" @click.self="closeMenus">
      <canvas ref="sparkRef" class="prompt-bar__sparks" aria-hidden="true" />

      <div v-if="attachments.length > 0" class="prompt-bar__chips">
        <span v-for="(file, index) in attachments" :key="`${file}-${index}`" class="prompt-bar__chip">
          <AppIcon name="file" :size="12" />
          <span class="prompt-bar__chip-name">{{ file }}</span>
          <button
            type="button"
            class="prompt-bar__chip-x"
            :aria-label="`移除 ${file}`"
            @click="attachments = attachments.filter((_, i) => i !== index)"
          >
            <AppIcon name="x" :size="10" />
          </button>
        </span>
      </div>

      <textarea
        :id="inputId || undefined"
        ref="inputRef"
        class="prompt-bar__input"
        rows="1"
        :value="draft"
        :placeholder="listening ? '正在听…' : placeholder"
        :aria-label="ariaLabel"
        :disabled="disabled"
        spellcheck="false"
        @input="
          (event) => {
            draft = (event.target as HTMLTextAreaElement).value;
            typing.energy = Math.min(1.6, typing.energy + 0.22);
            dismissed = false;
            closeMenus();
            active = 0;
          }
        "
        @focus="onInputFocus"
        @keydown="onKeydown"
      />

      <div class="prompt-bar__bar">
        <button
          v-if="sources.length > 0"
          type="button"
          class="prompt-bar__tool"
          aria-label="引用"
          :aria-expanded="plusOpen"
          :data-on="plusOpen ? '' : undefined"
          @mousedown.prevent
          @click="modelOpen = false; effortOpen = false; active = 0; plusOpen = !plusOpen; focusInput()"
        >
          <AppIcon name="plus" :size="15" />
        </button>

        <button
          v-if="models.length > 0"
          type="button"
          class="prompt-bar__pick"
          aria-label="选择模型来源"
          :aria-expanded="modelOpen"
          :data-on="modelOpen ? '' : undefined"
          @mousedown.prevent
          @click="plusOpen = false; effortOpen = false; active = Math.max(0, models.findIndex((item) => item.key === model?.key)); modelOpen = !modelOpen; focusInput()"
        >
          <span>{{ model?.name ?? "模型" }}</span>
          <AppIcon name="chevronDown" :size="12" />
        </button>

        <button
          v-if="efforts.length > 0"
          type="button"
          class="prompt-bar__pick"
          aria-label="思考强度"
          :aria-expanded="effortOpen"
          :data-on="effortOpen ? '' : undefined"
          :data-max="maxed ? '' : undefined"
          @mousedown.prevent
          @click="plusOpen = false; modelOpen = false; effortOpen = !effortOpen; focusInput()"
        >
          <AppIcon name="sparkle" :size="12" />
          <span>{{ level }}</span>
        </button>

        <span class="prompt-bar__spacer" />

        <button
          v-if="listening"
          type="button"
          class="prompt-bar__tool"
          aria-label="停止听写"
          data-on=""
          @click="toggleListen"
        >
          <span class="prompt-bar__eq" aria-hidden="true"><i /><i /><i /></span>
        </button>

        <button
          type="button"
          class="prompt-bar__send"
          :disabled="busy ? !stoppable : !armed"
          :aria-label="busy ? (stoppable ? '停止生成' : '正在生成') : '发送'"
          :data-armed="armed ? '' : undefined"
          :data-pressed="pressed ? '' : undefined"
          @mousedown.prevent
          @pointerdown="(event) => { if (event.button === 0 && armed) pressed = true; }"
          @pointerup="pressed = false"
          @pointercancel="pressed = false"
          @pointerleave="pressed = false"
          @click="busy ? stoppable && emit('stop') : send()"
        >
          <span v-if="busy && !stoppable" class="prompt-bar__spin" aria-hidden="true" />
          <svg
            v-else
            class="prompt-bar__glyph"
            viewBox="0 0 24 24"
            aria-hidden="true"
            fill="currentColor"
            stroke="currentColor"
            stroke-width="2"
            stroke-linejoin="round"
            :style="glyphStyle"
          >
            <path :d="glyphPath" />
          </svg>
        </button>
      </div>
    </div>

    <p v-if="hint" class="prompt-bar__hint">{{ hint }}</p>
  </div>
</template>
<style scoped>
.prompt-bar {
  --pb-muted: color-mix(in srgb, var(--pb-ink) 55%, transparent);
  --pb-hover: color-mix(in srgb, var(--pb-ink) 7%, transparent);
  --pb-edge: color-mix(in srgb, var(--pb-ink) 12%, transparent);
  --pb-ease-out: cubic-bezier(0.23, 1, 0.32, 1);
  position: relative;
  width: min(var(--pb-w), 100%);
  color: var(--pb-ink);
  font-family: inherit;
  font-size: var(--text-sm, 13px);
  line-height: 22px;
}

.prompt-bar__menu {
  position: absolute;
  right: 0;
  bottom: calc(100% + 8px);
  left: 0;
  z-index: 5;
  padding: 4px;
  border: 1px solid var(--pb-edge);
  border-radius: 12px;
  background: var(--pb-menu);
  box-shadow: 0 18px 44px -22px rgba(15, 26, 27, 0.4), 0 2px 6px rgba(15, 26, 27, 0.06);
  transform-origin: bottom center;
  animation: prompt-bar-pop 180ms var(--pb-ease-out) both;
}
.prompt-bar__menu--model { right: auto; width: 220px; transform-origin: bottom left; }
.prompt-bar__menu--effort { right: auto; width: 248px; padding: 12px 14px 14px; transform-origin: bottom left; }

@keyframes prompt-bar-pop {
  from { opacity: 0; transform: translateY(4px) scale(0.98); }
}

.prompt-bar__glow {
  position: absolute;
  right: 4px;
  left: 4px;
  border-radius: 8px;
  background: var(--pb-hover);
  opacity: 0;
  pointer-events: none;
  transition: top 220ms var(--pb-ease-out), height 220ms var(--pb-ease-out), opacity 150ms ease;
}

.prompt-bar__row {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 34px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  outline: none;
  -webkit-tap-highlight-color: transparent;
}
.prompt-bar__row--off { opacity: 0.45; cursor: not-allowed; }
.prompt-bar__row-icon { display: inline-flex; flex: none; justify-content: center; width: 18px; color: var(--pb-muted); }
.prompt-bar__row-name { flex: none; font-size: 12.5px; font-weight: var(--weight-medium, 500); }
.prompt-bar__row-desc {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  color: var(--pb-muted);
  font-size: 11.5px;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.prompt-bar__row-tag { flex: none; margin-left: auto; color: var(--pb-muted); font-size: 10.5px; }
.prompt-bar__row-check { display: inline-flex; flex: none; justify-content: center; width: 16px; opacity: 0; }
.prompt-bar__row-check[data-on] { opacity: 1; }
.prompt-bar__empty { display: flex; align-items: center; height: 34px; padding: 0 8px; color: var(--pb-muted); font-size: 11.5px; }

.prompt-bar__field {
  position: relative;
  isolation: isolate;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px 9px;
  border-radius: var(--pb-radius);
  background: var(--pb-bg);
  box-shadow: inset 0 0 0 1px var(--pb-edge);
  cursor: text;
  transition: box-shadow 220ms var(--pb-ease-out);
}
.prompt-bar__field:focus-within {
  box-shadow:
    inset 0 0 0 1px color-mix(in srgb, var(--pb-spark) 55%, transparent),
    0 0 0 3px color-mix(in srgb, var(--pb-spark) 12%, transparent);
}
.prompt-bar__field::before {
  content: "";
  position: absolute;
  inset: 0;
  z-index: -1;
  border-radius: inherit;
  background: radial-gradient(140% 120% at 0% 100%, color-mix(in srgb, var(--pb-spark) 20%, transparent), transparent 62%);
  opacity: 0;
  pointer-events: none;
  transition: opacity 500ms ease;
}
.prompt-bar__field[data-max]::before { opacity: 1; }
.prompt-bar[data-disabled] .prompt-bar__field { opacity: 0.62; cursor: not-allowed; }

.prompt-bar__sparks {
  position: absolute;
  inset: 0;
  z-index: -1;
  width: 100%;
  height: 100%;
  border-radius: inherit;
  pointer-events: none;
}

.prompt-bar__chips { display: flex; flex-wrap: wrap; gap: 6px; }
.prompt-bar__chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 4px 0 7px;
  border-radius: 7px;
  background: var(--pb-hover);
  font-size: 11.5px;
  animation: prompt-bar-pop 200ms var(--pb-ease-out) both;
}
.prompt-bar__chip-name { max-width: 144px; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.prompt-bar__chip-x {
  display: inline-grid;
  place-items: center;
  width: 17px;
  height: 17px;
  padding: 0;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: inherit;
  opacity: 0.6;
  cursor: pointer;
  outline: none;
  transition: opacity 120ms ease, background-color 120ms ease;
}
.prompt-bar__chip-x:hover { background: color-mix(in srgb, var(--pb-ink) 10%, transparent); opacity: 1; }

.prompt-bar__input {
  display: block;
  width: 100%;
  max-height: none;
  padding: 2px 2px 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 13px;
  line-height: 22px;
  resize: none;
  outline: none;
  overflow-y: hidden;
  overflow-wrap: anywhere;
}
.prompt-bar__input::placeholder { color: color-mix(in srgb, var(--pb-ink) 42%, transparent); }
.prompt-bar__input:disabled { cursor: not-allowed; }
@media (pointer: coarse) { .prompt-bar__input { font-size: 16px; } }

.prompt-bar__bar { display: flex; align-items: center; gap: 3px; }
.prompt-bar__spacer { flex: 1 1 auto; }

.prompt-bar__tool,
.prompt-bar__pick,
.prompt-bar__send {
  flex: none;
  border: 0;
  font: inherit;
  cursor: pointer;
  outline: none;
  user-select: none;
  -webkit-user-select: none;
  -webkit-tap-highlight-color: transparent;
  touch-action: manipulation;
}

.prompt-bar__tool {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border-radius: 7px;
  background: transparent;
  color: color-mix(in srgb, var(--pb-ink) 58%, transparent);
  transition: background-color 150ms ease, color 150ms ease, transform 160ms var(--pb-ease-out);
}
.prompt-bar__tool:active { transform: scale(0.94); }

.prompt-bar__pick {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 7px;
  border-radius: 7px;
  background: transparent;
  color: color-mix(in srgb, var(--pb-ink) 68%, transparent);
  font-size: 11.5px;
  font-weight: var(--weight-medium, 500);
  transition: background-color 150ms ease, color 150ms ease;
}

.prompt-bar__tool[data-on],
.prompt-bar__pick[data-on] { background: var(--pb-hover); color: var(--pb-ink); }

@media (hover: hover) and (pointer: fine) {
  .prompt-bar__tool:hover,
  .prompt-bar__pick:hover { background: var(--pb-hover); color: var(--pb-ink); }
}

.prompt-bar__pick[data-max] { color: var(--pb-spark); }

.prompt-bar__effort-head { display: flex; align-items: center; gap: 8px; font-size: 12.5px; line-height: 18px; }
.prompt-bar__effort-title { color: var(--pb-muted); }
.prompt-bar__effort-level { font-weight: var(--weight-medium, 500); }
.prompt-bar__effort-help { margin-left: auto; color: var(--pb-muted); }
.prompt-bar__effort-ends { display: flex; justify-content: space-between; margin-top: 10px; color: var(--pb-muted); font-size: 11.5px; line-height: 16px; }

.prompt-bar__effort-track {
  position: relative;
  height: 20px;
  margin-top: 8px;
  border-radius: 10px;
  background: var(--pb-hover);
  cursor: pointer;
  outline: none;
  touch-action: none;
  user-select: none;
  -webkit-user-select: none;
}
.prompt-bar__effort-fill {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  width: var(--pb-effort-fill);
  border-radius: 10px;
  background: color-mix(in srgb, var(--pb-ink) 16%, transparent);
  transition: width 220ms var(--pb-ease-out), background-color 300ms ease;
}
.prompt-bar__effort-dot {
  position: absolute;
  top: 50%;
  width: 4px;
  height: 4px;
  margin: -2px 0 0 -2px;
  border-radius: 50%;
  background: color-mix(in srgb, var(--pb-ink) 30%, transparent);
}
.prompt-bar__effort-thumb {
  position: absolute;
  top: -3px;
  left: var(--pb-effort-x);
  width: 13px;
  height: 26px;
  margin-left: -6.5px;
  border-radius: 7px;
  background: var(--pb-ink);
  box-shadow: 0 2px 6px rgba(15, 26, 27, 0.24);
  transition: left 220ms var(--pb-ease-out), background-color 300ms ease;
}
.prompt-bar[data-max] .prompt-bar__effort-fill { background: color-mix(in srgb, var(--pb-spark) 32%, transparent); }
.prompt-bar[data-max] .prompt-bar__effort-thumb { background: var(--pb-spark); }

.prompt-bar__eq { display: flex; align-items: center; gap: 2.5px; height: 13px; }
.prompt-bar__eq i {
  display: block;
  width: 2.5px;
  height: 100%;
  border-radius: 999px;
  background: currentColor;
  transform-origin: center;
  animation: prompt-bar-eq 900ms ease-in-out infinite;
}
.prompt-bar__eq i:nth-child(2) { animation-delay: 150ms; }
.prompt-bar__eq i:nth-child(3) { animation-delay: 300ms; }
@keyframes prompt-bar-eq {
  0%, 100% { transform: scaleY(0.35); }
  50% { transform: scaleY(1); }
}

.prompt-bar__send {
  position: relative;
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border-radius: 8px;
  background: color-mix(in srgb, var(--pb-ink) 10%, var(--pb-bg));
  color: color-mix(in srgb, var(--pb-ink) 50%, var(--pb-bg));
  transition: background-color 200ms ease, color 200ms ease, transform 160ms var(--pb-ease-out);
}
.prompt-bar__send:disabled { cursor: default; }
.prompt-bar__send[data-armed] { background: var(--pb-ink); color: var(--pb-bg); }
.prompt-bar__send[data-pressed] { transform: scale(var(--pb-press)); }
.prompt-bar__glyph { display: block; width: 15px; height: 15px; transform-origin: 50% 50%; }
.prompt-bar__spin {
  width: 14px;
  height: 14px;
  border: 2px solid currentColor;
  border-right-color: transparent;
  border-radius: 50%;
  animation: prompt-bar-spin 700ms linear infinite;
}
@keyframes prompt-bar-spin { to { transform: rotate(360deg); } }

.prompt-bar__hint {
  margin: 6px 2px 0;
  color: var(--pb-muted);
  font-size: 10.5px;
  line-height: 1.5;
}

@media (prefers-reduced-motion: reduce) {
  .prompt-bar__menu,
  .prompt-bar__chip { animation: none; }
  .prompt-bar__glow { transition: opacity 150ms ease; }
  .prompt-bar__effort-fill,
  .prompt-bar__effort-thumb { transition: background-color 300ms ease; }
  .prompt-bar__tool:active,
  .prompt-bar__send[data-pressed] { transform: none; }
}
</style>
