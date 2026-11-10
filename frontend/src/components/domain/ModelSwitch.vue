<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import {
  assistantApi,
  type AssistantModelOption,
  type AssistantRoutingMode
} from "@/api/assistant";
import { errorMessage } from "@/api/errors";
import AppIcon from "@/components/ui/AppIcon.vue";

/**
 * 模型切换控件（`ROUND-2` / 三 / 3.1）。
 *
 * <p><b>它是什么</b>：助手对话窗口顶部的双选开关 —— 「本地模型」「DeepSeek API」。
 * 选中后**服务端真的调用不同的 Provider**（本地走 Ollama，云端走 DeepSeek），
 * 而不是只改一个界面标签。业务逻辑（工单上下文、知识检索、对话留档、权限）完全共用。
 *
 * <p><b>它不是什么</b>：不是设置页里的一个下拉框，也不是"看起来能切但后端不支持"的假开关。
 * 每个来源的在线状态由服务端探测（`GET /assistant/models`），不可用时按钮**禁用并说明原因**，
 * 且提供"重新检测"；绝不会在用户不知情时把请求发给另一个 Provider。
 *
 * <p><b>为什么切换不丢上下文</b>：切换只改下一次请求的 `mode`，不新建对话、不清空消息。
 * 历史消息仍带各自的 provider/model 徽标，因此"这条是谁生成的"始终可追溯。
 */
const props = defineProps<{
  /** 当前生效的路由模式（由父组件持有，切换时回写）。 */
  modelValue: AssistantRoutingMode;
  disabled?: boolean;
}>();

const emit = defineEmits<{
  "update:modelValue": [value: AssistantRoutingMode];
  /** 状态刷新完成（父组件可据此提示"云端未配置"）。 */
  loaded: [options: AssistantModelOption[]];
}>();

const options = ref<AssistantModelOption[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);
const hint = ref<string | null>(null);

/** 模式 ↔ Provider 的映射：本地 = LOCAL_ONLY，云端 = CLOUD_ONLY。 */
function modeOf(option: AssistantModelOption): AssistantRoutingMode {
  return option.cloud ? "CLOUD_ONLY" : "LOCAL_ONLY";
}

function optionOf(mode: AssistantRoutingMode): AssistantModelOption | undefined {
  return options.value.find((item) => modeOf(item) === mode);
}

const current = computed(() => optionOf(props.modelValue) ?? null);

const summary = computed(() => {
  const option = current.value;
  if (!option) {
    return null;
  }
  if (!option.selectable) {
    return option.detail ?? `${option.statusLabel}`;
  }
  return option.model ? `${option.label} · ${option.model}` : option.label;
});

async function load(silent = false) {
  if (!silent) {
    loading.value = true;
  }
  error.value = null;
  try {
    const data = await assistantApi.models();
    options.value = data.options;
    emit("loaded", data.options);
    // 首次进入：如果当前模式指向的来源不可用，落到服务端推荐的默认来源
    if (!optionOf(props.modelValue)?.selectable) {
      const preferred = data.options.find((item) => item.code === data.defaultCode);
      if (preferred && preferred.selectable) {
        emit("update:modelValue", modeOf(preferred));
      }
    }
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

function select(option: AssistantModelOption) {
  hint.value = null;
  if (props.disabled) {
    return;
  }
  if (!option.selectable) {
    // 不可用时解释原因，而不是让按钮"点了没反应"
    hint.value = option.cloud
      ? `云端模型暂不可用：${option.detail ?? option.statusLabel}。可继续使用本地模型。`
      : `本地模型暂不可用：${option.detail ?? option.statusLabel}。`;
    return;
  }
  if (modeOf(option) === props.modelValue) {
    return;
  }
  emit("update:modelValue", modeOf(option));
}

/** 重新探测（服务刚启动、刚填完 Key、网络刚恢复时用）。 */
async function retry() {
  hint.value = null;
  await load();
  if (current.value && !current.value.selectable) {
    hint.value = current.value.detail ?? `${current.value.statusLabel}`;
  }
}

onMounted(() => void load());

watch(
  () => props.modelValue,
  () => {
    hint.value = null;
  }
);
</script>

<template>
  <div class="switch" role="group" aria-label="模型来源">
    <div class="switch__segments">
      <button
        v-for="option in options"
        :key="option.code"
        type="button"
        class="switch__item"
        :class="{
          'switch__item--active': modeOf(option) === modelValue,
          'switch__item--off': !option.selectable
        }"
        :aria-pressed="modeOf(option) === modelValue"
        :disabled="disabled || loading"
        :title="option.selectable ? option.model ?? option.label : option.detail ?? option.statusLabel"
        @click="select(option)"
      >
        <span class="switch__dot" :data-status="option.status" aria-hidden="true"></span>
        <span class="switch__label">{{ option.cloud ? "DeepSeek API" : "本地模型" }}</span>
        <span class="switch__state">{{ option.statusLabel }}</span>
      </button>
      <span v-if="!options.length && loading" class="switch__loading">正在检测模型服务…</span>
      <span v-else-if="!options.length && error" class="switch__loading">模型状态读取失败</span>
    </div>

    <p v-if="summary && current?.selectable" class="switch__now">
      <AppIcon :name="current.cloud ? 'sparkle' : 'cpu'" :size="12" />
      当前：{{ summary }}
    </p>
    <p v-else-if="error" class="switch__err" role="alert">
      {{ error }}
      <button type="button" class="switch__retry" @click="retry">重试</button>
    </p>
    <p v-if="hint" class="switch__hint" role="status">
      {{ hint }}
      <button type="button" class="switch__retry" @click="retry">重新检测</button>
    </p>
    <p v-if="current?.cloud" class="switch__privacy">
      本次提问只发送脱敏后的工单摘要与授权范围内的知识片段，不含客户姓名、电话与序列号。
    </p>
  </div>
</template>

<style scoped>
.switch {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.switch__segments {
  display: inline-flex;
  align-items: stretch;
  gap: 2px;
  padding: 3px;
  border: var(--border-default);
  border-radius: var(--radius-md, 10px);
  background: var(--color-surface-sunken);
  width: fit-content;
  max-width: 100%;
  flex-wrap: wrap;
}
.switch__item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  cursor: pointer;
  transition: background-color 120ms ease, color 120ms ease;
}
.switch__item:hover:not(:disabled) {
  color: var(--color-text);
}
.switch__item--active {
  background: var(--color-surface);
  border-color: var(--color-border-strong, #c9ced6);
  color: var(--color-text);
  font-weight: var(--weight-medium);
  box-shadow: var(--shadow-xs);
}
.switch__item--off:not(.switch__item--active) {
  opacity: 0.62;
}
.switch__item:disabled {
  cursor: not-allowed;
}
.switch__item:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 1px;
}
.switch__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--color-text-tertiary);
  flex: 0 0 auto;
}
.switch__dot[data-status="ONLINE"] { background: var(--color-success, #1a9d5a); }
.switch__dot[data-status="OFFLINE"] { background: var(--color-danger, #d64545); }
.switch__dot[data-status="UNCONFIGURED"] { background: var(--color-warning, #c8871a); }
.switch__dot[data-status="DISABLED"] { background: var(--color-text-tertiary); }
.switch__state {
  color: var(--color-text-tertiary);
  font-size: 10px;
}
.switch__now {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 0;
  color: var(--color-text-tertiary);
  font-size: 11px;
}
.switch__loading { color: var(--color-text-tertiary); font-size: var(--text-xs); padding: 4px 8px; }
.switch__err,
.switch__hint {
  margin: 0;
  color: var(--color-warning);
  font-size: 11px;
  line-height: 1.6;
}
.switch__privacy {
  margin: 0;
  color: var(--color-text-tertiary);
  font-size: 10px;
  line-height: 1.6;
}
.switch__retry {
  margin-left: 6px;
  border: none;
  background: none;
  color: var(--color-primary);
  font-size: 11px;
  cursor: pointer;
  text-decoration: underline;
  padding: 0;
}
</style>
