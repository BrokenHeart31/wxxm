<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { orderApi } from "@/api/endpoints";
import { ApiError, errorMessage } from "@/api/errors";
import type { AttachmentItem, OrderDetail } from "@/api/types";
import { formatMoney } from "@/utils/format";
import { newIdempotencyKey } from "@/utils/ids";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import AppModal from "@/components/ui/AppModal.vue";
import FormField from "@/components/ui/FormField.vue";
import AttachmentPanel from "@/components/domain/AttachmentPanel.vue";

/**
 * 交付（`DELIVER`，60 → 70）的确认弹窗。
 *
 * <p>**为什么不用通用动作抽屉**：交付的四个载荷里，`signatureAttachmentId` 必须来自"已绑定本单的
 * `biz_type=3` 附件"，`paidAmount` 必须 ≥ 服务端算出的应收。这两条都无法在纯文本表单里可靠完成，
 * 硬塞进抽屉只会让用户手填一个 id —— 那正是 `R37` 之前"交付不可用"的真实原因。
 *
 * <p>**前端不重算应收**：`receivableAmount` 直接取详情接口下发值（服务端派生，`C-02`）。
 * 前端只做"输入 < 应收"的即时提示，最终判定仍由后端 `4103` 决定。
 */
const props = defineProps<{
  open: boolean;
  order: OrderDetail | null;
  signatureAttachments: AttachmentItem[];
  canUpload: boolean;
}>();

const emit = defineEmits<{ close: []; submitted: []; refresh: [] }>();

const ui = useUiStore();
const receiverName = ref("");
const receiverPhone = ref("");
const paidAmount = ref("");
const signatureId = ref<number | null>(null);
const submitting = ref(false);
const error = ref<string | null>(null);
const fieldErrors = ref<Record<string, string>>({});

const localSignatures = ref<AttachmentItem[]>([]);

const receivable = computed(() => Number(props.order?.receivableAmount ?? "0"));

const signatures = computed(() => {
  const merged = [...props.signatureAttachments];
  for (const item of localSignatures.value) {
    if (!merged.some((existing) => existing.attachmentId === item.attachmentId)) {
      merged.push(item);
    }
  }
  return merged.sort((a, b) => a.attachmentId - b.attachmentId);
});

const paidNumber = computed(() => {
  const value = Number(paidAmount.value);
  return Number.isFinite(value) ? value : Number.NaN;
});

const shortfall = computed(() =>
  Number.isFinite(paidNumber.value) && paidNumber.value < receivable.value
    ? Math.round((receivable.value - paidNumber.value) * 100) / 100
    : null
);

const canSubmit = computed(
  () =>
    !submitting.value &&
    receiverName.value.trim().length > 0 &&
    receiverPhone.value.trim().length > 0 &&
    signatureId.value !== null &&
    Number.isFinite(paidNumber.value) &&
    paidNumber.value >= receivable.value
);

watch(
  () => props.open,
  (open) => {
    if (!open) {
      return;
    }
    error.value = null;
    fieldErrors.value = {};
    receiverName.value = props.order?.receiverName ?? "";
    receiverPhone.value = "";
    // 预填应收：交付时最常见的就是"按应收收款"，但仍可改成实收更高金额
    paidAmount.value = props.order?.receivableAmount ?? "0.00";
    signatureId.value = props.signatureAttachments[0]?.attachmentId ?? null;
    localSignatures.value = [];
  }
);

function onSignatureUploaded(item: AttachmentItem): void {
  localSignatures.value.push(item);
  signatureId.value = item.attachmentId;
  // 详情里的附件列表要同步（父组件刷新后即可从服务端读到）
  emit("refresh");
}

function validate(): boolean {
  const errors: Record<string, string> = {};
  if (!receiverName.value.trim()) {
    errors.receiverName = "请填写签收人姓名";
  }
  if (!receiverPhone.value.trim()) {
    errors.receiverPhone = "请填写签收人电话";
  } else if (!/^\d{6,20}$/.test(receiverPhone.value.trim())) {
    errors.receiverPhone = "电话只能是 6~20 位数字";
  }
  if (signatureId.value === null) {
    errors.signatureId = "请上传或选择一张签名附件（这是交付的强制证据）";
  }
  if (!Number.isFinite(paidNumber.value)) {
    errors.paidAmount = "请填写实收金额";
  } else if (paidNumber.value < receivable.value) {
    errors.paidAmount = `实收不能小于应收 ${formatMoney(props.order?.receivableAmount)}`;
  }
  fieldErrors.value = errors;
  return Object.keys(errors).length === 0;
}

async function submit(): Promise<void> {
  if (!props.order || !validate()) {
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    await orderApi.action(
      props.order.orderId,
      {
        action: "DELIVER",
        expectedVersion: props.order.version,
        payload: {
          receiverName: receiverName.value.trim(),
          receiverPhone: receiverPhone.value.trim(),
          signatureAttachmentId: signatureId.value,
          paidAmount: paidNumber.value.toFixed(2)
        },
        requestId: newIdempotencyKey()
      },
      newIdempotencyKey()
    );
    ui.pushToast("success", "已交付", "签收信息已保存，质保期开始计算。");
    emit("submitted");
    emit("close");
  } catch (ex) {
    // 4103 会带 data.receivableAmount：后端认为应收更高时，用它覆盖前端预填值
    if (ex instanceof ApiError && ex.code === 4103) {
      const data = ex.data as Record<string, unknown> | null;
      const serverReceivable = data?.receivableAmount;
      if (typeof serverReceivable === "string") {
        paidAmount.value = serverReceivable;
      }
      error.value = typeof serverReceivable === "string" ? `登记交付未完成。应收金额为 ${serverReceivable}，请核对实收金额。` : errorMessage(ex, { operation: "登记交付", write: true });
    } else {
      error.value = errorMessage(ex, { operation: "登记交付", write: true, permission: "请联系有交付权限的人员核对签收和收款信息。" });
    }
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

/** 提交前展示的前置条件（由服务端下发，页面不自行推断）。 */
const preconditions = computed(() => {
  const order = props.order;
  if (!order) {
    return [];
  }
  return [
    { label: "工单处于待交付（S60）", ok: order.statusCode === 60 },
    { label: "应收金额已确定", ok: order.receivableAmount !== null },
    { label: `已绑定签名附件（${props.signatureAttachments.length} 张）`, ok: props.signatureAttachments.length > 0 }
  ];
});

</script>

<template>
  <AppModal
    :open="open"
    title="确认交付"
    description="填写签收人与实收金额，完成后工单结束并开始计算质保。"
    size="lg"
    :close-on-backdrop="false"
    @close="close"
  >
    <div v-if="order" class="deliver">
      <section class="deliver__check" aria-label="交付前置条件">
        <p class="deliver__check-title">提交前检查</p>
        <ul>
          <li v-for="item in preconditions" :key="item.label" :class="{ 'is-ok': item.ok, 'is-no': !item.ok }">
            <AppIcon :name="item.ok ? 'check' : 'x'" :size="14" />
            <span>{{ item.label }}</span>
          </li>
        </ul>
        <p class="deliver__check-note">
          若仍有未满足的条件（如配件未结清），提交时会给出具体原因。
        </p>
      </section>

      <div v-if="error" class="deliver__error" role="alert">
        <AppIcon name="alert" :size="16" />
        <span>{{ error }}</span>
      </div>

      <div class="deliver__grid">
        <FormField label="签收人姓名" for-id="deliver-name" required :error="fieldErrors.receiverName">
          <input id="deliver-name" v-model="receiverName" class="input" maxlength="64" autocomplete="off" placeholder="例如 张三" />
        </FormField>
        <FormField label="签收人电话" for-id="deliver-phone" required :error="fieldErrors.receiverPhone" hint="用于后续质保回访，出网一律脱敏显示">
          <input id="deliver-phone" v-model="receiverPhone" class="input" inputmode="numeric" maxlength="20" placeholder="仅数字" />
        </FormField>
      </div>

      <div class="deliver__grid">
        <FormField
          label="应收金额（只读）"
          for-id="deliver-receivable"
          hint="按已确认报价与检测费计算；保修期内为 0"
        >
          <input id="deliver-receivable" class="input input--readonly" :value="formatMoney(order.receivableAmount)" readonly />
        </FormField>
        <FormField
          label="实收金额"
          for-id="deliver-paid"
          required
          :error="fieldErrors.paidAmount"
          :hint="shortfall === null ? '不得小于应收；多收请如实填写' : `还差 ${shortfall} 元`"
        >
          <input id="deliver-paid" v-model="paidAmount" class="input" inputmode="decimal" />
        </FormField>
      </div>

      <FormField label="签名附件" for-id="deliver-signature" required :error="fieldErrors.signatureId">
        <div class="deliver__sign">
          <label v-if="signatures.length > 0" class="visually-hidden" for="deliver-signature">选择签名附件</label>
          <select v-if="signatures.length > 0" id="deliver-signature" v-model="signatureId" class="input">
            <option v-for="item in signatures" :key="item.attachmentId" :value="item.attachmentId">
              {{ item.fileName }}（#{{ item.attachmentId }}）
            </option>
          </select>
          <p v-else class="deliver__sign-empty">
            {{ canUpload ? '请上传客户签收凭证。' : '请联系有上传权限的同事补充客户签收凭证。' }}
          </p>
          <AttachmentPanel
            :biz-type="3"
            :owner-id="order.orderId"
            :attachments="signatures"
            :can-upload="canUpload"
            embedded
            title="交付签名"
            description="客户签收单/签字照片，单文件 ≤ 10MB，仅 JPG / PNG / WebP / PDF。"
            empty-text="尚未上传签名"
            @uploaded="onSignatureUploaded"
          />
        </div>
      </FormField>
    </div>

    <template #footer>
      <AppButton variant="secondary" :disabled="submitting" @click="close">取消</AppButton>
      <AppButton variant="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
        确认交付
      </AppButton>
    </template>
  </AppModal>
</template>

<style scoped>
.deliver { display: flex; flex-direction: column; gap: var(--space-5); }
.deliver__check { padding: var(--space-4); border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface-sunken); }
.deliver__check-title { font-size: var(--text-xs); color: var(--color-text-secondary); font-weight: var(--weight-medium); }
.deliver__check ul { margin-top: var(--space-2); display: flex; flex-direction: column; gap: var(--space-1); }
.deliver__check li { display: flex; align-items: center; gap: var(--space-2); font-size: var(--text-xs); }
.deliver__check li.is-ok { color: var(--color-success); }
.deliver__check li.is-no { color: var(--color-danger); }
.deliver__check-note { margin-top: var(--space-3); color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.deliver__error { display: flex; align-items: flex-start; gap: var(--space-2); padding: var(--space-3) var(--space-4); border: 1px solid var(--color-danger-border); border-radius: var(--radius-sm); background: var(--color-danger-soft); color: var(--color-danger); font-size: var(--text-sm); }
.deliver__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); }
.deliver__sign { display: flex; flex-direction: column; gap: var(--space-3); }
.deliver__sign-empty { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.input { width: 100%; height: 38px; padding: 0 var(--space-3); border: 1px solid var(--color-border-strong); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-text); }
.input:focus { outline: none; border-color: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
.input--readonly { background: var(--color-surface-sunken); color: var(--color-text-secondary); }
@media (max-width: 720px) { .deliver__grid { grid-template-columns: 1fr; } }
</style>
