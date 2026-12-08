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
 * NFF 异常结案（`NFF_CLOSE`，30 → 60）的确认弹窗。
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
    { label: "当前诊断结论为 NFF", ok: diagnosis.value?.result === "NFF", detail: diagnosis.value?.faultType ?? "—" },
    { label: "诊断不要求质检（qc_required=false）", ok: diagnosis.value?.qcRequired === 0, detail: "" },
    {
      label: "已绑定故障证据（≥ 1 张，且已改绑到当前诊断版本）",
      ok: props.evidenceAttachments.length > 0,
      detail: `${props.evidenceAttachments.length} 张`
    },
    {
      label: "报价未生成或已作废（N6）",
      ok: order.quoteStatusCode === 0,
      detail: order.quoteStatusCode === 0 ? "" : "当前报价仍有效"
    },
    { label: "已存在通过的 NFF 审批（主管）", ok: approval.value !== null, detail: approval.value?.approver ?? "" }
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
    title="NFF 异常结案"
    description="按「未发现故障」结案：不收费、不质检，但必须有主管审批与故障证据。"
    size="md"
    :close-on-backdrop="false"
    @close="close"
  >
    <div v-if="order" class="nff">
      <section class="nff__check" aria-label="NFF 结案前置条件">
        <p class="nff__check-title">前置条件（页面可读部分）</p>
        <ul>
          <li v-for="item in checks" :key="item.label" :class="{ 'is-ok': item.ok, 'is-no': !item.ok }">
            <AppIcon :name="item.ok ? 'check' : 'x'" :size="14" />
            <span class="nff__label">{{ item.label }}</span>
            <span v-if="item.detail" class="nff__detail mono">{{ item.detail }}</span>
          </li>
        </ul>
      </section>

      <dl v-if="approval" class="nff__approval">
        <div><dt>审批人</dt><dd>{{ actorLabel(approval.approver, approval.approverName, approval.approverActive) }}<span class="nff__raw mono">（{{ approval.approver }}）</span></dd></div>
        <div><dt>审批时间</dt><dd>{{ approval.approvedAt ?? "—" }}</dd></div>
        <div><dt>审批意见</dt><dd>{{ approval.comment || "（无）" }}</dd></div>
        <div><dt>审批 id</dt><dd class="mono">#{{ approval.approvalId }}</dd></div>
      </dl>

      <p class="nff__note">
        若本单已使用配件或报价仍未作废，提交时会被拒绝并说明原因；
        失败会返回 `4104` / `4105` 并写明原因，页面不会显示成功。
      </p>

      <div v-if="error" class="nff__error" role="alert">
        <AppIcon name="alert" :size="16" />
        <span>{{ error }}</span>
      </div>
    </div>

    <template #footer>
      <AppButton variant="secondary" :disabled="submitting" @click="close">取消</AppButton>
      <AppButton variant="danger" :loading="submitting" :disabled="!canSubmit" @click="submit">
        确认 NFF 结案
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
.nff__raw { color: var(--color-text-tertiary); font-size: 10px; }
.nff__note { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.nff__error { display: flex; align-items: flex-start; gap: var(--space-2); padding: var(--space-3) var(--space-4); border: 1px solid var(--color-danger-border); border-radius: var(--radius-sm); background: var(--color-danger-soft); color: var(--color-danger); font-size: var(--text-sm); }
@media (max-width: 720px) { .nff__approval { grid-template-columns: 1fr; } }
</style>
