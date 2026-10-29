<script setup lang="ts">
/**
 * 售后事件面板（`T-P302` + `T-P211`）：创建、列表、流转。
 *
 * <p>**这是"工单终态后的唯一出口"**，所以界面必须把三件事说清楚：
 * <ol>
 *   <li>原单**不会**被改状态（售后是独立事件，`A-I1`）——页面上直接写出来，避免客服误以为"工单被重开"；</li>
 *   <li>退款是**双人动作**：创建需要 `finance:refund`，关闭还需要一笔已通过的审批（由财务在审批端点完成）；</li>
 *   <li>返修的 `CLOSE` 会**派生一张新工单**（`related_order_id` 指回原单），并给出新单号便于跳转。</li>
 * </ol>
 */
import { computed, onMounted, reactive, ref } from "vue";
import AppButton from "../ui/AppButton.vue";
import FormField from "../ui/FormField.vue";
import ConfirmDialog from "../ui/ConfirmDialog.vue";
import EmptyState from "../ui/EmptyState.vue";
import LoadingState from "../ui/LoadingState.vue";
import { afterSalesApi, type AfterSalesCaseView, type CaseType } from "../../api/write";
import { errorMessage } from "../../api/errors";
import { newIdempotencyKey, newRequestId } from "../../utils/ids";
import { formatDateTime, formatMoney } from "../../utils/format";
import { useUiStore } from "../../stores/ui";

const props = defineProps<{
  orderId: number;
  canCreate: boolean;
  canHandle: boolean;
  canRefund: boolean;
  orderTerminal: boolean;
  paidAmount: string | null;
}>();

const emit = defineEmits<{ refresh: [] }>();
const ui = useUiStore();

const cases = ref<AfterSalesCaseView[]>([]);
const loading = ref(true);
const loadError = ref<string | null>(null);
const submitting = ref(false);
const error = ref<string | null>(null);

const formOpen = ref(false);
const draft = reactive<{ type: CaseType; reason: string; refundAmount: string }>({
  type: "COMPLAINT",
  reason: "",
  refundAmount: ""
});

const acting = ref<AfterSalesCaseView | null>(null);
const actionKind = ref<"START" | "WAIT" | "RESUME" | "CLOSE" | "REJECT" | null>(null);
const actionOpen = ref(false);
const actionReason = ref("");
const actionNote = ref("");
const actionApprovalId = ref("");

const typeOptions: Array<{ value: CaseType; label: string }> = [
  { value: "REWORK", label: "返修（关闭时派生新工单）" },
  { value: "REFUND", label: "退款（需财务权限 + 审批）" },
  { value: "COMPLAINT", label: "投诉" },
  { value: "DISPUTE", label: "质保争议" }
];

const needsRefundPermission = computed(() => draft.type === "REFUND");
const activeCases = computed(() => cases.value.filter((item) => item.isActive));

async function load(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    cases.value = await afterSalesApi.listByOrder(props.orderId);
  } catch (caught) {
    loadError.value = errorMessage(caught);
  } finally {
    loading.value = false;
  }
}

onMounted(load);

function openForm(): void {
  draft.type = "COMPLAINT";
  draft.reason = "";
  draft.refundAmount = "";
  error.value = null;
  formOpen.value = true;
}

async function createCase(): Promise<void> {
  if (!draft.reason.trim()) {
    error.value = "请填写事件原因";
    return;
  }
  if (draft.type === "REFUND") {
    if (!draft.refundAmount.trim()) {
      error.value = "退款事件必须填写金额";
      return;
    }
    const amount = Number(draft.refundAmount);
    const paid = Number(props.paidAmount ?? "0");
    if (!Number.isFinite(amount) || amount <= 0) {
      error.value = "退款金额必须大于 0";
      return;
    }
    if (Number.isFinite(paid) && amount > paid) {
      error.value = `退款金额不得超过实收 ${formatMoney(props.paidAmount)}`;
      return;
    }
  }
  submitting.value = true;
  error.value = null;
  try {
    const created = await afterSalesApi.create(
      {
        orderId: props.orderId,
        type: draft.type,
        reason: draft.reason.trim(),
        refundAmount: draft.type === "REFUND" ? draft.refundAmount.trim() : undefined,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    formOpen.value = false;
    ui.pushToast("success", `售后事件 ${created.caseNo} 已创建`, "原工单状态不会被改变");
    await load();
    emit("refresh");
  } catch (caught) {
    error.value = `创建售后事件失败：${errorMessage(caught)}`;
  } finally {
    submitting.value = false;
  }
}

function askAction(target: AfterSalesCaseView, kind: "START" | "WAIT" | "RESUME" | "CLOSE" | "REJECT"): void {
  acting.value = target;
  actionKind.value = kind;
  actionReason.value = "";
  actionNote.value = "";
  actionApprovalId.value = "";
  error.value = null;
  actionOpen.value = true;
}

async function runAction(): Promise<void> {
  const target = acting.value;
  const kind = actionKind.value;
  if (!target || !kind) {
    return;
  }
  if (kind === "REJECT" && !actionReason.value.trim()) {
    error.value = "拒绝必须填写原因";
    return;
  }
  if (kind === "CLOSE" && !actionNote.value.trim()) {
    error.value = "关闭必须填写结论";
    return;
  }
  if (kind === "CLOSE" && target.type === "REFUND" && !actionApprovalId.value.trim()) {
    error.value = "关闭退款事件必须填写已通过的审批 id（由财务在审批端点创建）";
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    const result = await afterSalesApi.act(
      target.caseId,
      {
        action: kind,
        reason: kind === "REJECT" ? actionReason.value.trim() : undefined,
        closeNote: kind === "CLOSE" ? actionNote.value.trim() : undefined,
        approvalId: kind === "CLOSE" && target.type === "REFUND" ? Number(actionApprovalId.value) : undefined,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    actionOpen.value = false;
    const extra = result.newOrderId ? `，已派生新工单 #${result.newOrderId}` : "";
    ui.pushToast("success", `事件 ${target.caseNo} → ${result.statusLabel}${extra}`);
    await load();
    emit("refresh");
  } catch (caught) {
    error.value = `流转失败：${errorMessage(caught)}`;
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section class="card aftersales" aria-label="售后事件">
    <div class="card-header">
      <div>
        <h2 class="card-title">售后事件</h2>
        <p class="card-subtitle">
          已交付/已取消单的返修、退款、投诉、质保争议。事件独立流转，<strong>不改变原工单状态</strong>。
        </p>
      </div>
      <AppButton
        v-if="canCreate"
        variant="primary"
        size="sm"
        :disabled="!orderTerminal || submitting"
        @click="openForm"
      >
        新建售后事件
      </AppButton>
    </div>

    <p v-if="!orderTerminal" class="hint hint--warn">
      只有已交付或已取消的工单才能开售后事件；当前工单尚未到终态。
    </p>
    <p v-else-if="!canCreate" class="hint">当前角色无创建权限（需 `after_sales:create`）。</p>
    <p v-if="activeCases.length > 0" class="hint">
      活跃事件 {{ activeCases.length }} 起：同一工单同类型同时只允许一条活跃事件。
    </p>

    <p v-if="error" class="form-error" role="alert">{{ error }}</p>

    <form v-if="formOpen" class="as-form" @submit.prevent="createCase">
      <div class="as-form__row">
        <FormField label="事件类型" for-id="as-type" required>
          <select id="as-type" v-model="draft.type">
            <option v-for="option in typeOptions" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
        </FormField>
        <FormField
          v-if="needsRefundPermission"
          label="退款金额"
          for-id="as-amount"
          required
          :hint="paidAmount ? `不得超过实收 ${formatMoney(paidAmount)}` : '本单无实收记录，无法退款'"
        >
          <input id="as-amount" v-model="draft.refundAmount" type="text" inputmode="decimal" placeholder="0.00" />
        </FormField>
      </div>
      <FormField label="事件原因" for-id="as-reason" required hint="1~500 字，会写入事件记录，不可修改">
        <textarea id="as-reason" v-model="draft.reason" rows="3" maxlength="500" placeholder="客户反馈更换后屏幕仍有闪烁" />
      </FormField>
      <p v-if="needsRefundPermission && !canRefund" class="hint hint--warn">
        退款事件还需要 `finance:refund` 权限；当前角色没有，提交会被后端拒绝（403）。
      </p>
      <div class="as-form__foot">
        <AppButton variant="secondary" size="sm" :disabled="submitting" @click="formOpen = false">取消</AppButton>
        <AppButton type="submit" variant="primary" size="sm" :loading="submitting">创建事件</AppButton>
      </div>
    </form>

    <LoadingState v-if="loading" label="加载售后事件" />
    <p v-else-if="loadError" class="form-error" role="alert">{{ loadError }}</p>
    <EmptyState v-else-if="cases.length === 0" title="暂无售后事件" description="该工单交付后没有返修/退款/投诉记录。" />
    <ul v-else class="as-list">
      <li v-for="item in cases" :key="item.caseId" class="as-item" :class="{ 'as-item--active': item.isActive }">
        <div class="as-item__head">
          <span class="as-no mono">{{ item.caseNo }}</span>
          <span class="as-type">{{ item.typeLabel }}</span>
          <span class="as-status" :class="item.isActive ? 'is-active' : 'is-closed'">{{ item.statusLabel }}</span>
          <span v-if="item.refundAmount" class="as-amount mono">退款 {{ formatMoney(item.refundAmount) }}</span>
          <span class="as-time">{{ formatDateTime(item.openedAt) }}</span>
        </div>
        <p class="as-reason">{{ item.reason }}</p>
        <p v-if="item.newOrderId" class="as-link">已派生新工单 #{{ item.newOrderId }}</p>
        <div v-if="item.isActive && canHandle" class="as-actions">
          <AppButton v-if="item.status === 'OPEN'" variant="secondary" size="sm" @click="askAction(item, 'START')">受理</AppButton>
          <AppButton v-if="item.status === 'PROCESSING'" variant="secondary" size="sm" @click="askAction(item, 'WAIT')">转待客户</AppButton>
          <AppButton v-if="item.status === 'WAIT_CUSTOMER'" variant="secondary" size="sm" @click="askAction(item, 'RESUME')">客户已回复</AppButton>
          <AppButton v-if="item.status === 'PROCESSING' || item.status === 'WAIT_CUSTOMER'" variant="primary" size="sm" @click="askAction(item, 'CLOSE')">关闭</AppButton>
          <AppButton v-if="item.status === 'OPEN' || item.status === 'PROCESSING'" variant="danger" size="sm" @click="askAction(item, 'REJECT')">拒绝</AppButton>
        </div>
      </li>
    </ul>

    <ConfirmDialog
      :open="actionOpen"
      :title="actionKind === 'CLOSE' ? '关闭售后事件' : actionKind === 'REJECT' ? '拒绝售后事件' : '流转售后事件'"
      :message="acting ? `事件 ${acting.caseNo}（${acting.typeLabel}）` : ''"
      :confirm-label="actionKind === 'CLOSE' ? '确认关闭' : actionKind === 'REJECT' ? '确认拒绝' : '确认'"
      :tone="actionKind === 'REJECT' ? 'danger' : 'primary'"
      :loading="submitting"
      @confirm="runAction"
      @cancel="actionOpen = false"
    >
      <FormField v-if="actionKind === 'REJECT'" label="拒绝原因" for-id="as-reject" required>
        <textarea id="as-reject" v-model="actionReason" rows="2" maxlength="500" />
      </FormField>
      <FormField v-if="actionKind === 'CLOSE'" label="关闭结论" for-id="as-close" required>
        <textarea id="as-close" v-model="actionNote" rows="2" maxlength="500" placeholder="已更换配件并回访，客户确认正常" />
      </FormField>
      <FormField
        v-if="actionKind === 'CLOSE' && acting?.type === 'REFUND'"
        label="退款审批 id"
        for-id="as-approval"
        required
        hint="必须是一条已通过的审批（biz_type=3，biz_id=本事件）"
      >
        <input id="as-approval" v-model="actionApprovalId" type="text" inputmode="numeric" />
      </FormField>
      <p v-if="actionKind === 'CLOSE' && acting?.type === 'REWORK'" class="hint">
        关闭返修事件会同时创建一张新工单（状态已受理，`related_order_id` 指向本单）。
      </p>
    </ConfirmDialog>
  </section>
</template>

<style scoped>
.aftersales { padding: var(--space-4) var(--space-5); display: flex; flex-direction: column; gap: var(--space-3); }
.hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.hint--warn { color: var(--color-warning-text); }
.form-error { color: var(--color-danger); font-size: var(--text-sm); }
.as-form { display: flex; flex-direction: column; gap: var(--space-3); border-top: var(--border-width) solid var(--color-border); padding-top: var(--space-4); }
.as-form__row { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-3); }
.as-form__foot { display: flex; justify-content: flex-end; gap: var(--space-2); }
.as-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--space-2); }
.as-item { border: var(--border-width) solid var(--color-border); border-radius: var(--radius-md); padding: var(--space-3); display: flex; flex-direction: column; gap: var(--space-2); }
.as-item--active { border-color: var(--color-primary-border); background: var(--color-primary-subtle); }
.as-item__head { display: flex; flex-wrap: wrap; gap: var(--space-2); align-items: center; font-size: var(--text-xs); }
.as-no { font-weight: var(--weight-medium); }
.as-type { color: var(--color-text-secondary); }
.as-status { padding: 1px var(--space-2); border-radius: var(--radius-full); border: var(--border-width) solid var(--color-border); }
.as-status.is-active { color: var(--color-warning-text); border-color: var(--color-warning-border); }
.as-status.is-closed { color: var(--color-text-tertiary); }
.as-amount { color: var(--color-text-secondary); }
.as-time { margin-left: auto; color: var(--color-text-tertiary); }
.as-reason { margin: 0; font-size: var(--text-sm); }
.as-link { margin: 0; font-size: var(--text-xs); color: var(--color-primary-text); }
.as-actions { display: flex; flex-wrap: wrap; gap: var(--space-2); }
@media (max-width: 720px) {
  .as-form__row { grid-template-columns: 1fr; }
}
</style>
