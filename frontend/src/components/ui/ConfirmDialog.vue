<script setup lang="ts">
import AppButton from "./AppButton.vue";
import AppModal from "./AppModal.vue";

withDefaults(
  defineProps<{
    open: boolean;
    title: string;
    message: string;
    confirmLabel?: string;
    cancelLabel?: string;
    tone?: "danger" | "primary";
    loading?: boolean;
  }>(),
  { confirmLabel: "确认", cancelLabel: "取消", tone: "danger", loading: false }
);
const emit = defineEmits<{ confirm: []; cancel: [] }>();
</script>

<template>
  <AppModal :open="open" :title="title" size="sm" :close-on-backdrop="!loading" @close="emit('cancel')">
    <p class="confirm-message">{{ message }}</p>
    <!--
      默认插槽：危险操作往往需要补充信息（拒绝原因、关闭结论、退款审批 id）。
      没有这个插槽时，调用方传进来的表单会被静默丢弃 —— 用户只能看到一个"空确认框"，
      点确认后因缺参数被后端拒绝，且不知道该怎么补。这是 T-P303 E2E 抓到的真实缺陷。
    -->
    <slot />
    <template #footer>
      <AppButton variant="secondary" :disabled="loading" @click="emit('cancel')">{{ cancelLabel }}</AppButton>
      <AppButton :variant="tone" :loading="loading" @click="emit('confirm')">{{ confirmLabel }}</AppButton>
    </template>
  </AppModal>
</template>

<style scoped>
.confirm-message { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: var(--leading-normal); white-space: pre-line; }
</style>
