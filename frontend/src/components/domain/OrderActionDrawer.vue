<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { orderApi } from "@/api/endpoints";
import { ApiError, NetworkError, errorMessage } from "@/api/errors";
import type { OrderDetail } from "@/api/types";
import type { ActionMeta } from "@/utils/orderStatus";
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
        textValues[field.name] = "3";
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
    return "回退会改变工单状态，并可能作废当前报价、释放配件预留。该操作会写入状态流水，必须填写原因。";
  }
  return `确定要执行「${meta.label}」吗？操作会写入状态流水并可能改变库存预留。`;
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
  const meta = props.action;
  const payload: Record<string, unknown> = {};
  if (!meta) return payload;
  for (const field of meta.fields) {
    if (field.kind === "checkbox") {
      if (boolValues[field.name] === true) payload[field.name] = true;
      continue;
    }
    const value = (textValues[field.name] ?? "").trim();
    if (value === "") {
      continue;
    }
    if (field.kind === "number") {
      payload[field.name] = Number(value);
    } else {
      payload[field.name] = value;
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
  <AppDrawer :open="open" :title="title" description="动作会写入 order_status_log，并与库存/报价副作用同事务提交。" @close="emit('close')">
    <div v-if="!action" class="drawer-empty">未选择动作</div>
    <form v-else class="action-form" @submit.prevent="requestSubmit">
      <div v-if="error" class="form-error" role="alert">
        <span>{{ error }}</span>
        <AppButton v-if="stale" variant="link" size="sm" @click="refreshOrder">刷新订单</AppButton>
      </div>

      <p v-if="action.fields.length === 0" class="no-fields">
        该动作无额外参数。执行前后端会再次校验状态、权限与业务前置。
      </p>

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

      <p class="permission-note">
        所需权限：<code>{{ action.permission }}</code>。前端只按权限显示按钮，后端仍做最终授权。
      </p>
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
.permission-note { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.permission-note code { background: var(--color-surface-sunken); color: var(--color-text-secondary); padding: 1px 4px; border-radius: var(--radius-xs); }
</style>