<script setup lang="ts">
/**
 * 质检提交与判定面板（`T-P302`）。
 *
 * <p>三条业务约束直接体现在交互里（不是装饰）：
 * <ol>
 *   <li>**必检 4 项闭集**：缺项后端 `4103 + data.missingCodes[]`，前端先在前端拦一次并显示缺哪项；</li>
 *   <li>**`result` 由服务端派生**：界面不提供"整单合格"开关，只提供每项结论 —— 想改结果只能改明细；</li>
 *   <li>**不合格必须写原因**：`conclusion=FAIL` 时备注必填（对齐 `ck_qci_fail_remark`）。</li>
 * </ol>
 *
 * <p>判定按钮（`PASS_QC` / `QC_RETURN`）只在 `allowedActions` 里有、且最新轮次结论匹配时才出现；
 * `qcCheckId` 来自详情响应的 `qcRounds[]`（`ADR-0059`），刷新后仍可用。
 */
import { computed, reactive, ref } from "vue";
import AppButton from "../ui/AppButton.vue";
import FormField from "../ui/FormField.vue";
import ConfirmDialog from "../ui/ConfirmDialog.vue";
import type { QcRoundView } from "../../api/types";
import { qcApi, type QcConclusion } from "../../api/write";
import { ApiError, errorMessage } from "../../api/errors";
import { newIdempotencyKey, newRequestId } from "../../utils/ids";
import { formatDateTime, qcResultLabel } from "../../utils/format";
import { useUiStore } from "../../stores/ui";

const props = defineProps<{
  orderId: number;
  orderVersion: number;
  allowedActions: string[];
  qcRounds: QcRoundView[];
  canInspect: boolean;
  canReturn: boolean;
}>();

const emit = defineEmits<{ refresh: []; judged: [] }>();
const ui = useUiStore();

/** 必检项闭集（与后端 `CheckCodes` 一致；改这里必须同步后端）。 */
const CHECKS = [
  { code: "APPEARANCE", name: "外观" },
  { code: "FUNCTION", name: "功能" },
  { code: "BATTERY", name: "电池" },
  { code: "SCREEN", name: "屏幕" }
] as const;

interface ItemState {
  conclusion: QcConclusion;
  actual: string;
  remark: string;
}

const formOpen = ref(false);
const submitting = ref(false);
const error = ref<string | null>(null);
const remark = ref("");
const items = reactive<Record<string, ItemState>>(
  Object.fromEntries(CHECKS.map((check) => [check.code, { conclusion: "PASS" as QcConclusion, actual: "", remark: "" }]))
);
const judging = ref(false);
const judgeTarget = ref<"PASS_QC" | "QC_RETURN" | null>(null);
const judgeReason = ref("");

const latestRound = computed<QcRoundView | null>(() => props.qcRounds[0] ?? null);
const canPass = computed(
  () => props.allowedActions.includes("PASS_QC") && !!latestRound.value && latestRound.value.result === 1
);
// 退回只在"最新轮次判为不合格"时才有业务意义；S50 上还没有轮次就退回等于跳过质检
const canReturn = computed(
  () => props.allowedActions.includes("QC_RETURN")
    && props.canReturn
    && !!latestRound.value
    && latestRound.value.result === 2
);

function resetForm(): void {
  for (const check of CHECKS) {
    items[check.code] = { conclusion: "PASS", actual: "", remark: "" };
  }
  remark.value = "";
  error.value = null;
}

function validate(): string | null {
  for (const check of CHECKS) {
    const state = items[check.code];
    if (state.conclusion === "FAIL" && !state.remark.trim()) {
      return `${check.name}判为不合格时必须填写原因`;
    }
  }
  return null;
}

async function submit(): Promise<void> {
  const invalid = validate();
  if (invalid) {
    error.value = invalid;
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    const result = await qcApi.submit(
      props.orderId,
      {
        items: CHECKS.map((check) => ({
          checkCode: check.code,
          checkName: check.name,
          actual: items[check.code].actual.trim() || undefined,
          conclusion: items[check.code].conclusion,
          remark: items[check.code].remark.trim() || undefined
        })),
        remark: remark.value.trim() || undefined,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    formOpen.value = false;
    resetForm();
    const tone = result.result === 1 ? "success" : result.result === 2 ? "warning" : "info";
    ui.pushToast(tone, `第 ${result.roundNo} 轮质检${qcResultLabel(result.result)}`,
      result.failedItems.length > 0 ? `不合格项：${result.failedItems.map((item) => item.checkCode).join("、")}` : undefined);
    emit("refresh");
  } catch (caught) {
    if (caught instanceof ApiError && caught.code === 4103) {
      const missing = Array.isArray(caught.data?.missingCodes) ? (caught.data?.missingCodes as string[]) : [];
      error.value = missing.length > 0 ? `必检项未录全，缺少：${missing.join("、")}` : errorMessage(caught, { operation: "提交质检", write: true });
    } else {
      error.value = errorMessage(caught, { operation: "提交质检", write: true, permission: "请联系有质检权限的人员处理。" });
    }
  } finally {
    submitting.value = false;
  }
}

function askJudge(action: "PASS_QC" | "QC_RETURN"): void {
  judgeTarget.value = action;
  judgeReason.value = "";
  judging.value = true;
}

async function runJudge(): Promise<void> {
  const action = judgeTarget.value;
  const round = latestRound.value;
  if (!action || !round) {
    return;
  }
  if (action === "QC_RETURN" && !judgeReason.value.trim()) {
    error.value = "退回维修必须填写原因";
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    const { orderApi } = await import("../../api/endpoints");
    await orderApi.action(
      props.orderId,
      {
        action,
        expectedVersion: props.orderVersion,
        payload: action === "PASS_QC"
          ? { qcCheckId: round.qcCheckId }
          : { qcCheckId: round.qcCheckId, reason: judgeReason.value.trim() },
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    judging.value = false;
    ui.pushToast("success", action === "PASS_QC" ? "质检通过" : "已退回维修",
      action === "PASS_QC" ? "工单进入待交付" : "第 " + round.roundNo + " 轮结论保留，返修后再次质检将生成新一轮");
    emit("judged");
  } catch (caught) {
    error.value = errorMessage(caught, { operation: action === "PASS_QC" ? "通过质检" : "退回维修", write: true });
    if (caught instanceof ApiError && caught.isStaleVersion) {
      emit("refresh");
    }
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section class="card qc-panel" aria-label="质检写操作">
    <div class="card-header">
      <div>
        <h2 class="card-title">质检</h2>
        <p class="card-subtitle">
          <template v-if="latestRound">
            最新第 {{ latestRound.roundNo }} 轮：{{ qcResultLabel(latestRound.result) }}
            · {{ formatDateTime(latestRound.checkedAt) }}
          </template>
          <template v-else>尚无质检轮次</template>
        </p>
      </div>
      <div class="qc-panel__actions">
        <AppButton v-if="canInspect" variant="secondary" size="sm" :disabled="submitting" @click="formOpen = !formOpen; resetForm()">
          {{ formOpen ? "收起表单" : "提交质检轮次" }}
        </AppButton>
        <AppButton v-if="canPass" variant="primary" size="sm" :disabled="submitting" @click="askJudge('PASS_QC')">
          质检通过（放行）
        </AppButton>
        <AppButton v-if="canReturn" variant="danger" size="sm" :disabled="submitting" @click="askJudge('QC_RETURN')">
          退回维修
        </AppButton>
      </div>
    </div>

    <p v-if="!canInspect" class="hint">当前角色无 `qc:inspect` 权限，只能查看质检结论。</p>
    <p v-if="latestRound && latestRound.result === 2 && !canReturn" class="hint hint--warn">
      最新轮次不合格，但当前不可退回（状态或权限不满足）。请查看工单当前状态与可执行动作。
    </p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>

    <form v-if="formOpen" class="qc-form" @submit.prevent="submit">
      <table class="qc-table">
        <caption class="visually-hidden">质检明细录入</caption>
        <thead>
          <tr>
            <th scope="col">检查项</th>
            <th scope="col">实测值</th>
            <th scope="col">结论</th>
            <th scope="col">原因（不合格必填）</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="check in CHECKS" :key="check.code">
            <th scope="row">{{ check.name }}<span class="mono qc-code">{{ check.code }}</span></th>
            <td><input v-model="items[check.code].actual" type="text" maxlength="255" :aria-label="`${check.name}实测值`" /></td>
            <td>
              <select v-model="items[check.code].conclusion" :aria-label="`${check.name}结论`">
                <option value="PASS">合格</option>
                <option value="FAIL">不合格</option>
                <option value="PENDING">待判定</option>
              </select>
            </td>
            <td>
              <input
                v-model="items[check.code].remark"
                type="text"
                maxlength="500"
                :disabled="items[check.code].conclusion !== 'FAIL'"
                :placeholder="items[check.code].conclusion === 'FAIL' ? '必填' : '—'"
                :aria-label="`${check.name}原因`"
              />
            </td>
          </tr>
        </tbody>
      </table>
      <FormField label="本轮备注" for-id="qc-remark" hint="可选，最多 500 字">
        <input id="qc-remark" v-model="remark" type="text" maxlength="500" />
      </FormField>
      <p class="hint">整单结论由服务端按明细派生（任一不合格 → 不合格；有未判定 → 进行中），此处不可直接指定。</p>
      <div class="qc-form__foot">
        <AppButton variant="secondary" size="sm" :disabled="submitting" @click="formOpen = false">取消</AppButton>
        <AppButton type="submit" variant="primary" size="sm" :loading="submitting">提交本轮质检</AppButton>
      </div>
    </form>

    <ConfirmDialog
      :open="judging"
      :title="judgeTarget === 'PASS_QC' ? '质检通过并放行' : '退回维修'"
      :message="judgeTarget === 'PASS_QC'
        ? '通过后工单进入待交付。已提交的质检轮次不可修改，结论作为事实留存。'
        : '退回后工单回到维修中，本轮质检结论不会被改写；再次质检将生成新一轮。'"
      :confirm-label="judgeTarget === 'PASS_QC' ? '确认通过' : '确认退回'"
      :tone="judgeTarget === 'PASS_QC' ? 'primary' : 'danger'"
      :loading="submitting"
      @confirm="runJudge"
      @cancel="judging = false"
    >
      <FormField v-if="judgeTarget === 'QC_RETURN'" label="退回原因" for-id="qc-return-reason" required>
        <textarea id="qc-return-reason" v-model="judgeReason" rows="3" maxlength="500" placeholder="功能项不合格：充电仍无反应，需重新排查排线" />
      </FormField>
    </ConfirmDialog>
  </section>
</template>

<style scoped>
.qc-panel { padding: var(--space-4) var(--space-5); display: flex; flex-direction: column; gap: var(--space-3); }
.qc-panel__actions { display: flex; flex-wrap: wrap; gap: var(--space-2); }
.hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.hint--warn { color: var(--color-warning-text); }
.form-error { color: var(--color-danger); font-size: var(--text-sm); }
.qc-form { display: flex; flex-direction: column; gap: var(--space-3); border-top: var(--border-width) solid var(--color-border); padding-top: var(--space-4); }
.qc-table { width: 100%; border-collapse: collapse; font-size: var(--text-sm); }
.qc-table th, .qc-table td { padding: var(--space-2); text-align: left; border-bottom: var(--border-width) solid var(--color-border); vertical-align: middle; }
.qc-code { display: block; font-size: var(--text-xs); color: var(--color-text-tertiary); }
.qc-table input, .qc-table select { width: 100%; }
.qc-form__foot { display: flex; justify-content: flex-end; gap: var(--space-2); }
@media (max-width: 900px) {
  .qc-table thead { display: none; }
  .qc-table tr { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-2); padding: var(--space-2) 0; border-bottom: var(--border-width) solid var(--color-border); }
  .qc-table th, .qc-table td { border: 0; padding: 0; }
}
</style>
