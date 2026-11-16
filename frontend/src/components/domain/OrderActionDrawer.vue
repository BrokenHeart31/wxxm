<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { orderApi } from "@/api/endpoints";
import { ApiError, NetworkError, errorMessage } from "@/api/errors";
import type { OrderDetail } from "@/api/types";
import { buildActionPayload, type ActionMeta } from "@/utils/orderStatus";
import { newIdempotencyKey, newRequestId } from "@/utils/ids";
import AppButton from "@/components/ui/AppButton.vue";
import AppDrawer from "@/components/ui/AppDrawer.vue";
import ConfirmDialog from "@/components/ui/ConfirmDialog.vue";
import FormField from "@/components/ui/FormField.vue";

const props = defineProps<{
  open: boolean;
  order: OrderDetail | null;
  action: ActionMeta | null;
}>();

const emit = defineEmits<{ close: []; submitted: []; refresh: [] }>();

const textValues = reactive<Record<string, string>>({});
const boolValues = reactive<Record<string, boolean>>({});
const error = ref<string | null>(null);
const submitting = ref(false);
const confirming = ref(false);
const stale = ref(false);

const fieldErrors = reactive<Record<string, string>>({});

function reset(): void {
  error.value = null;
  stale.value = false;
  submitting.value = false;
  confirming.value = false;
  for (const key of Object.keys(textValues)) {
    delete textValues[key];
  }
  for (const key of Object.keys(boolValues)) {
    delete boolValues[key];
  }
  for (const key of Object.keys(fieldErrors)) {
    delete fieldErrors[key];
  }
  const meta = props.action;
  const order = props.order;
  if (!meta || !order) {
    return;
  }
  for (const field of meta.fields) {
    if (field.kind === "checkbox") {
      boolValues[field.name] = false;
      continue;
    }
    switch (field.name) {
      case "diagnosisRevisionId":
        textValues[field.name] = order.currentDiagnosis ? String(order.currentDiagnosis.revisionId) : "";
        break;
      case "quoteVersionId":
        textValues[field.name] = order.currentQuoteSummary ? String(order.currentQuoteSummary.versionId) : "";
        break;
      case "snapshotHash":
        textValues[field.name] = order.currentQuoteSummary?.snapshotHash ?? "";
        break;
      case "cancelReasonCode":
        // 刻意不给默认值：撤销是破坏性操作，原因必须由操作人当场选定。
        // 预填一个"客户拒绝维修"会把"没想清楚"变成一条写进流水的事实。
        textValues[field.name] = "";
        break;
      default:
        textValues[field.name] = "";
    }
  }
}

watch(
  () => [props.open, props.action?.code, props.order?.orderId, props.order?.version],
  () => {
    if (props.open) {
      reset();
    }
  },
  { immediate: true }
);

const title = computed(() => props.action?.label ?? "执行操作");
const confirmMessage = computed(() => {
  const meta = props.action;
  if (!meta) return "";
  if (meta.code === "CONFIRM_QUOTE") {
    return "确认报价后订单进入维修中，报价内容将被冻结且不可修改。请确认客户已同意当前报价与金额。";
  }
  if (meta.code === "ROLLBACK_STEP") {
    return "回退会改变工单状态，并可能作废当前报价、释放已预留的配件。请填写回退原因，方便后续追溯。";
  }
  return `确定要执行「${meta.label}」吗？执行后工单状态会更新，并记入处理记录。`;
});

function validate(): boolean {
  const meta = props.action;
  if (!meta) return false;
  let ok = true;
  for (const field of meta.fields) {
    if (field.kind === "checkbox") {
      if (field.required && boolValues[field.name] !== true) {
        fieldErrors[field.name] = `请勾选${field.label}`;
        ok = false;
        continue;
      }
      delete fieldErrors[field.name];
      continue;
    }
    const value = (textValues[field.name] ?? "").trim();
    if (field.required && value === "") {
      fieldErrors[field.name] = `请填写${field.label}`;
      ok = false;
      continue;
    }
    if (field.kind === "number" && value !== "") {
      const parsed = Number(value);
      if (!Number.isInteger(parsed) || parsed <= 0) {
        fieldErrors[field.name] = "请输入正整数";
        ok = false;
        continue;
      }
    }
    delete fieldErrors[field.name];
  }
  return ok;
}

function buildPayload(): Record<string, unknown> {
  const payload = buildActionPayload(props.action, textValues, boolValues);
  // `PASS_QC` / `QC_RETURN` 的载荷必须带**本轮**质检记录 id（ADR-0059）：
  // 抽屉表单里没有这个字段，只能从详情下发的 `qcRounds[]` 取最后一轮。
  // 不补这一步时，点"质检通过"会被服务端判 400「payload.qcCheckId 必填」——
  // Round-4 桌面端实测踩到（见 docs/qa/round-4/ROUND-4-REPORT 的 R121）。
  if (props.action && (props.action.code === "PASS_QC" || props.action.code === "QC_RETURN")) {
    const rounds = props.order?.qcRounds ?? [];
    const latest = rounds.length > 0 ? rounds[rounds.length - 1] : null;
    if (latest?.qcCheckId) {
      payload.qcCheckId = latest.qcCheckId;
    }
  }
  return payload;
}

function requestSubmit(): void {
  error.value = null;
  if (!validate()) {
    return;
  }
  if (props.action?.confirm) {
    confirming.value = true;
    return;
  }
  void doSubmit();
}

async function doSubmit(): Promise<void> {
  const meta = props.action;
  const order = props.order;
  if (!meta || !order) return;
  submitting.value = true;
  error.value = null;
  stale.value = false;
  try {
    await orderApi.action(
      order.orderId,
      {
        action: meta.code,
        expectedVersion: order.version,
        payload: buildPayload(),
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    confirming.value = false;
    emit("submitted");
  } catch (ex) {
    confirming.value = false;
    if (ex instanceof ApiError) {
      stale.value = ex.isStaleVersion || ex.code === 4101 || ex.code === 4102;
      if (ex.isStaleVersion) {
        error.value = "订单已被其他操作修改。请刷新详情后重新确认版本，再执行一次。";
      } else if (ex.isIdempotencyInProgress) {
        error.value = "相同请求正在处理中，请等待 1 秒后重试。";
      } else {
        error.value = ex.message;
      }
    } else if (ex instanceof NetworkError) {
      error.value = ex.message;
    } else {
      error.value = errorMessage(ex);
    }
  } finally {
    submitting.value = false;
  }
}

function refreshOrder(): void {
  emit("refresh");
  emit("close");
}
</script>

<template>
  <AppDrawer :open="open" :title="title" description="确认后立即生效，并记入这张工单的处理记录。" @close="emit('close')">
    <div v-if="!action" class="drawer-empty">未选择动作</div>
    <form v-else class="action-form" @submit.prevent="requestSubmit">
      <div v-if="error" class="form-error" role="alert">
        <span>{{ error }}</span>
        <AppButton v-if="stale" variant="link" size="sm" @click="refreshOrder">刷新订单</AppButton>
      </div>

      <p v-if="action.hint?.risk" class="risk-note">{{ action.hint.risk }}</p>

      <p v-if="action.fields.length === 0" class="no-fields">这一步不需要填写内容，直接点「执行」即可。</p>

      <FormField
        v-for="field in action.fields"
        :key="field.name"
        :label="field.label"
        :for-id="`field-${action.code}-${field.name}`"
        :required="field.required"
        :hint="field.help"
        :error="fieldErrors[field.name] ?? null"
      >
        <textarea
          v-if="field.kind === 'textarea'"
          :id="`field-${action.code}-${field.name}`"
          v-model="textValues[field.name]"
          class="control control--textarea"
          rows="3"
          :placeholder="field.placeholder"
        />
        <select
          v-else-if="field.kind === 'select'"
          :id="`field-${action.code}-${field.name}`"
          v-model="textValues[field.name]"
          class="control"
        >
          <option value="" disabled>请选择</option>
          <option v-for="option in field.options" :key="option.value" :value="option.value">{{ option.label }}</option>
        </select>
        <label v-else-if="field.kind === 'checkbox'" class="checkbox">
          <input
            :id="`field-${action.code}-${field.name}`"
            v-model="boolValues[field.name]"
            type="checkbox"
          />
          <span>{{ field.placeholder ?? "我已确认" }}</span>
        </label>
        <input
          v-else
          :id="`field-${action.code}-${field.name}`"
          v-model="textValues[field.name]"
          class="control"
          :class="{ 'control--readonly': field.kind === 'readonly' }"
          :type="field.kind === 'number' ? 'number' : 'text'"
          :readonly="field.kind === 'readonly'"
          :placeholder="field.placeholder"
        />
      </FormField>

      <p v-if="action.hint?.role" class="role-note">通常由{{ action.hint.role }}操作；没有权限时按钮不会出现。</p>
    </form>

    <template #footer>
      <AppButton variant="secondary" :disabled="submitting" @click="emit('close')">取消</AppButton>
      <AppButton
        variant="primary"
        :loading="submitting"
        :disabled="!action || submitting"
        @click="requestSubmit"
      >
        {{ action?.confirm ? "继续" : "执行" }}
      </AppButton>
    </template>
  </AppDrawer>

  <ConfirmDialog
    :open="confirming"
    :title="`确认${action?.label ?? '操作'}`"
    :message="confirmMessage"
    :confirm-label="`确认${action?.label ?? ''}`"
    :tone="action?.tone === 'danger' ? 'danger' : 'primary'"
    :loading="submitting"
    @cancel="confirming = false"
    @confirm="doSubmit"
  />
</template>

<style scoped>
.action-form { display: flex; flex-direction: column; gap: var(--space-5); }
.drawer-empty { color: var(--color-text-tertiary); font-size: var(--text-sm); }
.no-fields { color: var(--color-text-secondary); font-size: var(--text-sm); }
.form-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-danger-border);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft);
  color: var(--color-danger);
  font-size: var(--text-sm);
}
.control {
  width: 100%;
  min-height: 36px;
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
}
.control:focus { outline: none; border-color: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
.control--textarea { resize: vertical; line-height: 1.6; }
.control--readonly { background: var(--color-surface-sunken); color: var(--color-text-tertiary); font-family: var(--font-mono); font-size: var(--text-xs); }
.checkbox { display: flex; align-items: center; gap: var(--space-3); font-size: var(--text-sm); color: var(--color-text-secondary); }
/* 风险提示：说清"这一步之后不能反悔的地方"，而不是罗列权限码 */
.risk-note {
  margin: 0;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-warning-border);
  border-left: 3px solid var(--color-warning);
  border-radius: var(--radius-sm);
  background: var(--color-warning-soft);
  color: var(--color-warning-strong);
  font-size: var(--text-sm);
  line-height: 1.55;
}
.role-note { margin: 0; color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.5; }
</style>