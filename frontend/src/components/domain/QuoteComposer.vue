<script setup lang="ts">
/**
 * 报价写操作面板（`T-P302`）：新建/覆盖草稿、发送、客户确认、客户拒绝。
 *
 * <p>设计要点（不是"给页面加按钮"）：
 * <ol>
 *   <li>**当前状态决定可用动作**：草稿才能改、`SENT` 才能确认/拒绝，按钮与说明一起变；</li>
 *   <li>**提交中禁用**：`submitting` 期间所有按钮 `loading/disabled`，防重复点击（后端仍有幂等键兜底）；</li>
 *   <li>**版本冲突不静默**：`409/4106` → 明确提示"数据已变，已刷新"，并 `emit('refresh')`；</li>
 *   <li>**失败不伪造成功**：任何非 0 响应都渲染后端 `msg`，不写"已保存"。</li>
 * </ol>
 */
import { computed, reactive, ref, watch } from "vue";
import AppButton from "../ui/AppButton.vue";
import FormField from "../ui/FormField.vue";
import ConfirmDialog from "../ui/ConfirmDialog.vue";
import { partApi } from "@/api/endpoints";
import { partChoiceLabel } from "@/utils/partFit";
import type { PartItem, QuoteVersion } from "../../api/types";
import { quoteApi } from "../../api/write";
import { ApiError, errorMessage } from "../../api/errors";
import { newIdempotencyKey, newRequestId } from "../../utils/ids";
import { formatMoney } from "../../utils/format";
import { useUiStore } from "../../stores/ui";

const props = defineProps<{
  orderId: number;
  orderVersion: number;
  quoteStatusCode: number;
  allowedActions: string[];
  quotes: QuoteVersion[];
  canDraft: boolean;
  canReadParts: boolean;
  canSend: boolean;
  canConfirmCustomer: boolean;
}>();

const emit = defineEmits<{ refresh: []; confirmed: [] }>();
const ui = useUiStore();

interface DraftLine {
  itemType?: number;
  partId?: number;
  name: string;
  unit: string;
  unitPrice: string;
  qty: string;
}

const draftOpen = ref(false);
const submitting = ref(false);
const error = ref<string | null>(null);
const confirming = ref(false);
const confirmTarget = ref<QuoteVersion | null>(null);
const rejectOpen = ref(false);
const rejectReason = ref("");
const lines = reactive<DraftLine[]>([{ name: "", unit: "个", unitPrice: "", qty: "1.00" }]);
const taxRate = ref("0.13");
const partChoices = ref<PartItem[]>([]);
const partChoice = ref<number | null>(null);
const partLoadError = ref<string | null>(null);
const partFilter = ref("");
const visiblePartChoices = computed(() => {
  const query = partFilter.value.trim().toLowerCase();
  return partChoices.value.filter((part) => partChoiceLabel(part).toLowerCase().includes(query)
    || part.code.toLowerCase().includes(query));
});

watch([draftOpen, () => props.orderId, () => props.orderVersion], async ([open, order], _, onCleanup) => {
  partLoadError.value = null;
  if (!open || !props.canReadParts) return;
  let current = true;
  onCleanup(() => { current = false; });
  partChoices.value = [];
  partChoice.value = null;
  try {
    const result = await partApi.list({ current: 1, size: 100, orderId: order });
    if (current) partChoices.value = result.records;
  } catch (caught) {
    if (current) partLoadError.value = errorMessage(caught, { operation: "加载报价配件" });
  }
});

function addPartLine(): void {
  const part = partChoices.value.find((row) => row.partId === partChoice.value && row.selectable);
  if (!part) return;
  const line: DraftLine = { itemType: 2, partId: part.partId, name: part.name, unit: part.unit, unitPrice: part.refPrice, qty: "1.00" };
  if (lines.length === 1 && !lines[0].name && !lines[0].unitPrice) lines.splice(0, 1, line);
  else lines.push(line);
  partChoice.value = null;
}

/** 当前活跃版本（草稿或已发送）——同一时刻至多一个（`uk_qv_active`）。 */
const activeQuote = computed<QuoteVersion | null>(
  () => props.quotes.find((quote) => quote.status === "DRAFT" || quote.status === "SENT") ?? null
);
const draftQuote = computed<QuoteVersion | null>(() => props.quotes.find((quote) => quote.status === "DRAFT") ?? null);
const sentQuote = computed<QuoteVersion | null>(() => props.quotes.find((quote) => quote.status === "SENT") ?? null);
const canConfirm = computed(() => props.canConfirmCustomer && props.allowedActions.includes("CONFIRM_QUOTE"));
const canCreate = computed(() => props.canDraft && props.quoteStatusCode !== 3);

/** 前端预览金额（与后端 `AmountCalculator` 同口径：行级 2 位后汇总，税后 2 位）。 */
const preview = computed(() => {
  let net = 0;
  for (const line of lines) {
    const price = Number(line.unitPrice);
    const qty = Number(line.qty);
    if (!Number.isFinite(price) || !Number.isFinite(qty)) {
      continue;
    }
    net += Math.round(price * qty * 100) / 100;
  }
  const rate = Number(taxRate.value);
  const tax = Number.isFinite(rate) ? Math.round(net * rate * 100) / 100 : 0;
  return { net: net.toFixed(2), tax: tax.toFixed(2), gross: (net + tax).toFixed(2) };
});

function addLine(): void {
  lines.push({ name: "", unit: "个", unitPrice: "", qty: "1.00" });
}

function removeLine(index: number): void {
  if (lines.length === 1) {
    return;
  }
  lines.splice(index, 1);
}

/** 打开表单时用当前草稿预填（覆盖语义：同一个 `version_no` 原地更新）。 */
function openDraft(): void {
  const source = draftQuote.value;
  if (source && source.items.length > 0) {
    lines.splice(0, lines.length, ...source.items.map((item) => ({
      itemType: item.itemType,
      partId: item.partId ?? undefined,
      name: item.name,
      unit: item.unit,
      unitPrice: item.unitPrice,
      qty: item.qty
    })));
    taxRate.value = source.taxRate;
  }
  error.value = null;
  draftOpen.value = true;
}

function validateDraft(): string | null {
  for (const [index, line] of lines.entries()) {
    if (!line.name.trim()) {
      return `第 ${index + 1} 行：名称必填`;
    }
    if (!/^\d+(\.\d{1,2})?$/.test(line.unitPrice) || Number(line.unitPrice) < 0) {
      return `第 ${index + 1} 行：单价必须是非负的 2 位小数`;
    }
    if (!/^\d+(\.\d{1,2})?$/.test(line.qty) || Number(line.qty) <= 0) {
      return `第 ${index + 1} 行：数量必须大于 0 且最多 2 位小数`;
    }
  }
  if (!/^(0(\.\d{1,4})?|1(\.0{1,4})?)$/.test(taxRate.value)) {
    return "税率必须在 0 ~ 1 之间（最多 4 位小数）";
  }
  return null;
}

async function submitDraft(): Promise<void> {
  const invalid = validateDraft();
  if (invalid) {
    error.value = invalid;
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    await quoteApi.create(
      props.orderId,
      {
        items: lines.map((line) => ({
          itemType: line.itemType ?? 1,
          partId: line.partId,
          name: line.name.trim(),
          unit: line.unit.trim() || "个",
          unitPrice: line.unitPrice,
          qty: line.qty
        })),
        taxRate: taxRate.value,
        expectedVersion: props.orderVersion,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    ui.pushToast("success", "报价已保存", `总额 ${preview.value.gross}，可继续发送给客户`);
    draftOpen.value = false;
    emit("refresh");
  } catch (caught) {
    handleError(caught, "保存报价");
  } finally {
    submitting.value = false;
  }
}

async function sendDraft(): Promise<void> {
  const target = activeQuote.value;
  if (!target) {
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    await quoteApi.send(
      props.orderId,
      target.versionId,
      { expectedVersion: props.orderVersion, requestId: newRequestId() },
      newIdempotencyKey()
    );
    ui.pushToast("success", "报价已发送", "客户确认后才能开工维修");
    emit("refresh");
  } catch (caught) {
    handleError(caught, "发送报价");
  } finally {
    submitting.value = false;
  }
}

function askConfirm(quote: QuoteVersion): void {
  confirmTarget.value = quote;
  confirming.value = true;
}

async function confirmQuote(): Promise<void> {
  const target = confirmTarget.value;
  if (!target) {
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    // 走订单动作：CONFIRM_QUOTE 需要 quoteVersionId + snapshotHash（ADR-0059 让哈希可从列表取到）
    const { orderApi } = await import("../../api/endpoints");
    await orderApi.action(
      props.orderId,
      {
        action: "CONFIRM_QUOTE",
        expectedVersion: props.orderVersion,
        payload: { quoteVersionId: target.versionId, snapshotHash: target.snapshotHash },
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    confirming.value = false;
    ui.pushToast("success", "客户已确认报价", "工单进入维修中");
    emit("confirmed");
  } catch (caught) {
    confirming.value = false;
    handleError(caught, "确认报价");
  } finally {
    submitting.value = false;
  }
}

async function rejectQuote(): Promise<void> {
  const target = sentQuote.value;
  if (!target) {
    return;
  }
  if (!rejectReason.value.trim()) {
    error.value = "请填写客户拒绝的原因";
    return;
  }
  submitting.value = true;
  error.value = null;
  try {
    await quoteApi.reject(
      props.orderId,
      target.versionId,
      { reason: rejectReason.value.trim(), expectedVersion: props.orderVersion, requestId: newRequestId() },
      newIdempotencyKey()
    );
    rejectOpen.value = false;
    rejectReason.value = "";
    ui.pushToast("success", "已记录客户拒绝", "工单留在待客户确认，可重新报价");
    emit("refresh");
  } catch (caught) {
    handleError(caught, "拒绝报价");
  } finally {
    submitting.value = false;
  }
}

/** 统一错误出口：版本冲突提示"已刷新"，其余直接展示后端消息（不吞错）。 */
function handleError(caught: unknown, action: string): void {
  if (caught instanceof ApiError && caught.isStaleVersion) {
    error.value = "工单数据已变化（可能有其他人同时操作），已刷新，请确认后重试";
    emit("refresh");
    return;
  }
  error.value = errorMessage(caught, { operation: action, write: true });
}
</script>

<template>
  <section class="card quote-writer" aria-label="报价写操作">
    <div class="card-header">
      <div>
        <h2 class="card-title">报价操作</h2>
        <p class="card-subtitle">
          <template v-if="sentQuote">当前 V{{ sentQuote.versionNo }} 已发送，等待客户确认或拒绝</template>
          <template v-else-if="draftQuote">当前 V{{ draftQuote.versionNo }} 是草稿，可修改后发送</template>
          <template v-else>尚无活跃报价</template>
        </p>
      </div>
      <div class="quote-writer__actions">
        <AppButton v-if="canCreate" variant="secondary" size="sm" :disabled="submitting" @click="openDraft">
          {{ draftQuote ? "修改草稿" : sentQuote ? "重新报价（取代当前版）" : "新建报价" }}
        </AppButton>
        <AppButton
          v-if="draftQuote && canSend"
          variant="primary"
          size="sm"
          :loading="submitting"
          @click="sendDraft"
        >
          发送给客户
        </AppButton>
        <AppButton v-if="canConfirm && sentQuote" variant="primary" size="sm" :disabled="submitting" @click="askConfirm(sentQuote)">
          记录客户确认
        </AppButton>
        <AppButton v-if="sentQuote && canConfirmCustomer" variant="danger" size="sm" :disabled="submitting" @click="rejectOpen = true">
          客户拒绝
        </AppButton>
      </div>
    </div>

    <p v-if="quoteStatusCode === 3" class="hint">
      报价已确认。如需改价，请联系有权限的同事将工单退回报价确认，再重新报价。
    </p>

    <p v-if="error" class="form-error" role="alert">{{ error }}</p>

    <form v-if="draftOpen" class="draft-form" @submit.prevent="submitDraft">
      <div v-if="canReadParts" class="draft-foot">
        <FormField label="搜索配件" for-id="q-part-search">
          <input id="q-part-search" v-model="partFilter" class="control" placeholder="配件或子类" />
        </FormField>
        <FormField label="工单配件" for-id="q-part">
          <select id="q-part" v-model="partChoice" class="control">
            <option :value="null">选择适配配件</option>
            <option v-for="part in visiblePartChoices" :key="part.partId" :value="part.partId" :disabled="!part.selectable">
              {{ partChoiceLabel(part) }}
            </option>
          </select>
        </FormField>
        <AppButton variant="secondary" size="sm" :disabled="!partChoice" @click="addPartLine">加入配件</AppButton>
        <p v-if="partLoadError" class="form-error" role="alert">{{ partLoadError }}</p>
      </div>
      <div class="draft-lines">
        <div class="draft-line draft-line--head" aria-hidden="true">
          <span>名称</span><span>单位</span><span>单价</span><span>数量</span><span>金额</span><span></span>
        </div>
        <div v-for="(line, index) in lines" :key="index" class="draft-line">
          <FormField :label="`第 ${index + 1} 行名称`" :for-id="`q-name-${index}`" required>
            <input :id="`q-name-${index}`" v-model="line.name" :readonly="!!line.partId" type="text" maxlength="128" placeholder="更换电源键组件" />
          </FormField>
          <FormField :label="`第 ${index + 1} 行单位`" :for-id="`q-unit-${index}`">
            <input :id="`q-unit-${index}`" v-model="line.unit" :readonly="!!line.partId" type="text" maxlength="16" />
          </FormField>
          <FormField :label="`第 ${index + 1} 行单价`" :for-id="`q-price-${index}`" required>
            <input :id="`q-price-${index}`" v-model="line.unitPrice" type="text" inputmode="decimal" placeholder="100.00" />
          </FormField>
          <FormField :label="`第 ${index + 1} 行数量`" :for-id="`q-qty-${index}`" required>
            <input :id="`q-qty-${index}`" v-model="line.qty" type="text" inputmode="decimal" placeholder="1.00" />
          </FormField>
          <div class="line-amount mono">{{ formatMoney(String((Number(line.unitPrice) || 0) * (Number(line.qty) || 0))) }}</div>
          <AppButton variant="ghost" size="sm" :disabled="lines.length === 1" @click="removeLine(index)">删除</AppButton>
        </div>
      </div>

      <div class="draft-foot">
        <AppButton variant="secondary" size="sm" @click="addLine">加一行</AppButton>
        <FormField label="税率" for-id="q-tax" required hint="0 ~ 1，如 0.13">
          <input id="q-tax" v-model="taxRate" type="text" inputmode="decimal" />
        </FormField>
        <dl class="totals">
          <div><dt>净额</dt><dd class="mono">{{ preview.net }}</dd></div>
          <div><dt>税额</dt><dd class="mono">{{ preview.tax }}</dd></div>
          <div><dt>总额</dt><dd class="mono totals__gross">{{ preview.gross }}</dd></div>
        </dl>
      </div>

      <div class="draft-submit">
        <AppButton variant="secondary" size="sm" :disabled="submitting" @click="draftOpen = false">取消</AppButton>
        <AppButton type="submit" variant="primary" size="sm" :loading="submitting">
          {{ draftQuote ? "保存（覆盖草稿）" : "保存草稿" }}
        </AppButton>
      </div>
      <p class="hint">金额由服务端复算并在服务端生成快照哈希，前端预览仅用于校对，不作为依据。</p>
    </form>

    <ConfirmDialog
      :open="confirming"
      title="记录客户确认报价"
      :message="confirmTarget ? `确认 V${confirmTarget.versionNo}（总额 ${formatMoney(confirmTarget.amountGross)}）后，工单将进入维修中，且该报价不可再改价。` : ''"
      confirm-label="确认并开工"
      tone="primary"
      :loading="submitting"
      @confirm="confirmQuote"
      @cancel="confirming = false"
    />

    <ConfirmDialog
      :open="rejectOpen"
      title="记录客户拒绝报价"
      message="拒绝后本版报价状态变为「已拒绝」，工单仍停在待客户确认，可重新报价。请填写原因。"
      confirm-label="确认拒绝"
      :loading="submitting"
      @confirm="rejectQuote"
      @cancel="rejectOpen = false"
    >
      <FormField label="拒绝原因" for-id="q-reject" required>
        <textarea id="q-reject" v-model="rejectReason" rows="3" maxlength="500" placeholder="客户认为价格过高，选择暂不维修" />
      </FormField>
    </ConfirmDialog>
  </section>
</template>

<style scoped>
.quote-writer { padding: var(--space-4) var(--space-5); display: flex; flex-direction: column; gap: var(--space-3); }
.quote-writer__actions { display: flex; flex-wrap: wrap; gap: var(--space-2); }
.hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.form-error { color: var(--color-danger); font-size: var(--text-sm); }
.draft-form { display: flex; flex-direction: column; gap: var(--space-4); border-top: var(--border-width) solid var(--color-border); padding-top: var(--space-4); }
.draft-lines { display: flex; flex-direction: column; gap: var(--space-2); }
.draft-line { display: grid; grid-template-columns: 2fr 0.7fr 1fr 0.8fr 1fr auto; gap: var(--space-2); align-items: end; }
.tax-field { width: 140px; }
.draft-line--head { font-size: var(--text-xs); color: var(--color-text-tertiary); padding-bottom: var(--space-1); }
.line-amount { padding-bottom: var(--space-2); font-size: var(--text-sm); text-align: right; }
.draft-foot { display: flex; flex-wrap: wrap; gap: var(--space-3); align-items: end; }
.totals { display: flex; gap: var(--space-4); margin: 0; margin-left: auto; }
.totals div { display: flex; flex-direction: column; gap: 2px; }
.totals dt { font-size: var(--text-xs); color: var(--color-text-tertiary); }
.totals dd { margin: 0; font-size: var(--text-sm); }
.totals__gross { font-weight: var(--weight-semibold); color: var(--color-text-primary); }
.draft-submit { display: flex; justify-content: flex-end; gap: var(--space-2); }

@media (max-width: 900px) {
  .draft-line { grid-template-columns: 1fr 1fr; }
  .draft-line--head { display: none; }
  .totals { margin-left: 0; }
}
</style>
