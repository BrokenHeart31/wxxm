<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { orderApi } from "@/api/endpoints";
import { errorMessage } from "@/api/errors";
import type { AttachmentItem, OrderDetail } from "@/api/types";
import { newIdempotencyKey } from "@/utils/ids";
import { actorLabel } from "@/utils/format";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import AppModal from "@/components/ui/AppModal.vue";

/**
 * 按未发现故障结案（`NFF_CLOSE`，30 → 60）的确认弹窗。
 *
 * <p>**为什么此前一直不开放**：该动作需要 `payload.approvalId`，而系统里没有任何"读审批"的能力，
 * 前端只能伪造一个 id 或让用户手填 —— 两条都不可接受（`R37`）。
 * `ADR-0061` 给工单详情补了只读 `nffApproval`，本弹窗才第一次有**真实凭据**可用。
 *
 * <p>**边界**：页面只展示"已能读到"的六条前置中的五条 + 审批；`N5`（无已耗配件 / 无未结预留）与
 * `N6`（报价已作废）的最终判定仍在服务端，失败会返回 `4104`/`4105` 并原样展示，不静默成功。
 */
const props = defineProps<{
  open: boolean;
  order: OrderDetail | null;
  evidenceAttachments: AttachmentItem[];
}>();

const emit = defineEmits<{ close: []; submitted: [] }>();

const ui = useUiStore();
const submitting = ref(false);
const error = ref<string | null>(null);

const diagnosis = computed(() => props.order?.currentDiagnosis ?? null);
const approval = computed(() => props.order?.nffApproval ?? null);

const checks = computed(() => {
  const order = props.order;
  if (!order) {
    return [];
  }
  return [
    { label: "未发现故障", ok: diagnosis.value?.result === "NFF", detail: diagnosis.value?.faultType ?? "—" },
    { label: "无需质检", ok: diagnosis.value?.qcRequired === 0, detail: "" },
    {
      label: "本版诊断已附故障证据",
      ok: props.evidenceAttachments.length > 0,
      detail: `${props.evidenceAttachments.length} 张`
    },
    {
      label: "无有效报价",
      ok: order.quoteStatusCode === 0,
      detail: order.quoteStatusCode === 0 ? "" : "当前报价仍有效"
    },
    { label: "主管已批准结案", ok: approval.value !== null, detail: "" }
  ];
});

const canSubmit = computed(
  () => !submitting.value && checks.value.length > 0 && checks.value.every((item) => item.ok) && !!diagnosis.value && !!approval.value
);

watch(
  () => props.open,
  (open) => {
    if (open) {
      error.value = null;
    }
  }
);

async function submit(): Promise<void> {
  if (!props.order || !diagnosis.value || !approval.value || !canSubmit.value) {
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    await orderApi.action(
      props.order.orderId,
      {
        action: "NFF_CLOSE",
        expectedVersion: props.order.version,
        payload: {
          diagnosisRevisionId: diagnosis.value.revisionId,
          approvalId: approval.value.approvalId
        },
        requestId: newIdempotencyKey()
      },
      newIdempotencyKey()
    );
    ui.pushToast("success", "已结案", "工单进入待交付，报价与配件预留已同步处理。");
    emit("submitted");
    emit("close");
  } catch (ex) {
    error.value = errorMessage(ex, { operation: "未发现故障结案", write: true });
  } finally {
    submitting.value = false;
  }
}

function close(): void {
  if (submitting.value) {
    return;
  }
  emit("close");
}
</script>

<template>
  <AppModal
    :open="open"
    title="按未发现故障结案"
    description="未发现故障，结案后免收费、免质检，工单转为待交付。"
    size="md"
    :close-on-backdrop="false"
    @close="close"
  >
    <div v-if="order" class="nff">
      <section class="nff__check" aria-label="结案条件">
        <p class="nff__check-title">结案条件</p>
        <ul>
          <li v-for="item in checks" :key="item.label" :class="{ 'is-ok': item.ok, 'is-no': !item.ok }">
            <AppIcon :name="item.ok ? 'check' : 'x'" :size="14" />
            <span class="nff__label">{{ item.label }}</span>
            <span v-if="item.detail" class="nff__detail mono">{{ item.detail }}</span>
          </li>
        </ul>
      </section>

      <dl v-if="approval" class="nff__approval">
        <div><dt>审批人</dt><dd>{{ actorLabel(approval.approver, approval.approverName, approval.approverActive) }}</dd></div>
        <div><dt>审批时间</dt><dd>{{ approval.approvedAt ?? "—" }}</dd></div>
        <div><dt>审批意见</dt><dd>{{ approval.comment || "（无）" }}</dd></div>
        <div><dt>审批编号</dt><dd class="mono">#{{ approval.approvalId }}</dd></div>
      </dl>
      <details v-if="approval" class="nff__note">
        <summary>技术详情</summary>
        <span class="mono">审批人标识 {{ approval.approver }}</span>
      </details>

      <p class="nff__note">已使用配件的工单无法按未发现故障结案。</p>

      <div v-if="error" class="nff__error" role="alert">
        <AppIcon name="alert" :size="16" />
        <span>{{ error }}</span>
      </div>
    </div>

    <template #footer>
      <AppButton variant="secondary" :disabled="submitting" @click="close">取消</AppButton>
      <AppButton variant="danger" :loading="submitting" :disabled="!canSubmit" @click="submit">
        确认结案
      </AppButton>
    </template>
  </AppModal>
</template>

<style scoped>
.nff { display: flex; flex-direction: column; gap: var(--space-4); }
.nff__check { padding: var(--space-4); border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface-sunken); }
.nff__check-title { font-size: var(--text-xs); color: var(--color-text-secondary); font-weight: var(--weight-medium); }
.nff__check ul { margin-top: var(--space-2); display: flex; flex-direction: column; gap: var(--space-1); }
.nff__check li { display: flex; align-items: center; gap: var(--space-2); font-size: var(--text-xs); }
.nff__check li.is-ok { color: var(--color-success); }
.nff__check li.is-no { color: var(--color-danger); }
.nff__label { flex: 1; }
.nff__detail { color: var(--color-text-tertiary); font-size: 10px; }
.nff__approval { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-3); margin: 0; }
.nff__approval dt { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.nff__approval dd { margin: var(--space-1) 0 0; color: var(--color-text); font-size: var(--text-sm); }
.nff__note { color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; }
.nff__error { display: flex; align-items: flex-start; gap: var(--space-2); padding: var(--space-3) var(--space-4); border: 1px solid var(--color-danger-border); border-radius: var(--radius-sm); background: var(--color-danger-soft); color: var(--color-danger); font-size: var(--text-sm); }
@media (max-width: 720px) { .nff__approval { grid-template-columns: 1fr; } }
</style>
