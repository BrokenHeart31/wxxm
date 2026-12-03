<script setup lang="ts">
/**
 * 配件台账面板（`T-P302` + `T-P210`）：预留 / 消耗 / 退回 / 释放。
 *
 * <p>**四条动作不可合并**（`ADR-0023`/`ADR-0041`）：预留只锁库存、消耗才减在手、退回加回在手、
 * 释放只减预留。界面用一句话把每条的方向写出来，避免"点错按钮导致库存虚增"。
 *
 * <p>库存不足（`4201`）与"未预留就消耗/退回"（`4103`）都是**业务拒绝**，按后端消息原样提示，不重试。
 */
import { computed, ref, watch } from "vue";
import AppButton from "../ui/AppButton.vue";
import FormField from "../ui/FormField.vue";
import LoadingState from "../ui/LoadingState.vue";
import type { PartItem } from "../../api/types";
import { partApi } from "../../api/endpoints";
import { partLedgerApi, type PartMovementKind } from "../../api/write";
import { partChoiceLabel } from "@/utils/partFit";
import { errorMessage } from "../../api/errors";
import { newIdempotencyKey, newRequestId } from "../../utils/ids";
import { useUiStore } from "../../stores/ui";

const props = defineProps<{
  orderId: number;
  orderVersion: number;
  canReserve: boolean;
  canConsume: boolean;
  canReturn: boolean;
}>();

const emit = defineEmits<{ refresh: [] }>();
const ui = useUiStore();

const parts = ref<PartItem[]>([]);
const loading = ref(true);
const loadError = ref<string | null>(null);
const submitting = ref<PartMovementKind | null>(null);
const error = ref<string | null>(null);
const result = ref<string | null>(null);

const partId = ref<number | null>(null);
const source = ref<"candidate" | "ledger">("candidate");
const returnNote = ref("");
const releaseNote = ref("");
const qty = ref("1.00");
const returnReason = ref("3");
const releaseReason = ref("3");
const qtyError = ref<string | null>(null);

const selected = computed(() => parts.value.find((part) => part.partId === partId.value) ?? null);

/** 四条动作的说明与权限（顺序固定，便于与后端四条端点一一对照）。 */
const actions = computed<Array<{ kind: PartMovementKind; label: string; hint: string; allowed: boolean; tone: "primary" | "secondary" | "danger" }>>(() => [
  {
    kind: "reservations",
    label: "预留",
    hint: "在待客户确认或维修中锁定可用库存。",
    allowed: props.canReserve,
    tone: "primary"
  },
  {
    kind: "consumptions",
    label: "消耗",
    hint: "在维修中登记实际用料，同时减少库存和预留。",
    allowed: props.canConsume,
    tone: "primary"
  },
  {
    kind: "returns",
    label: "退回",
    hint: "按本单已消耗数量退回，库存增加。",
    allowed: props.canReturn,
    tone: "secondary"
  },
  {
    kind: "releases",
    label: "释放",
    hint: "解除本单预留，在手库存保持原值。",
    allowed: props.canReserve,
    tone: "secondary"
  }
]);

let loadRequest = 0;

async function loadParts(): Promise<void> {
  const request = ++loadRequest;
  loading.value = true;
  loadError.value = null;
  try {
    const page = await partApi.list({ current: 1, size: 100, orderId: props.orderId, settlement: source.value === "ledger" });
    if (request !== loadRequest) return;
    parts.value = page.records;
    if (!parts.value.some((part) => part.partId === partId.value && part.selectable)) partId.value = null;
  } catch (caught) {
    if (request === loadRequest) loadError.value = errorMessage(caught, { operation: "加载配件" });
  } finally {
    if (request === loadRequest) loading.value = false;
  }
}

watch([() => props.orderId, () => props.orderVersion, source], loadParts, { immediate: true });

async function move(kind: PartMovementKind): Promise<void> {
  if (partId.value === null) {
    error.value = "请先选择配件";
    return;
  }
  if (!/^\d+(\.\d{1,2})?$/.test(qty.value) || Number(qty.value) <= 0) {
    qtyError.value = "请填写大于 0 的数量，最多两位小数。";
    return;
  }
  qtyError.value = null;
  const reason = kind === "returns" ? returnReason.value : kind === "releases" ? releaseReason.value : null;
  const note = kind === "returns" ? returnNote.value.trim() : releaseNote.value.trim();
  if (reason === "4" && !note) {
    error.value = "请选择具体原因，或填写其他原因的说明。";
    return;
  }
  submitting.value = kind;
  error.value = null;
  result.value = null;
  try {
    const response = await partLedgerApi.move(
      props.orderId,
      kind,
      {
        items: [{ partId: partId.value, qty: qty.value }],
        reasonCode: reason ? Number(reason) : undefined,
        reasonNote: reason === "4" ? note : undefined,
        expectedVersion: kind === "reservations" ? props.orderVersion : undefined,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    // 四个端点并不同构：只有 reserve/return 返回 partUsage；consume 返回 allReservedSettled；
    // release 返回 outstanding。按动作分支取值，不做"一定存在"的假设。
    const usage = response.partUsage?.[0];
    let detail = "";
    if (usage) {
      detail = `：累计预留 ${usage.reservedQty} / 已耗 ${usage.consumedQty} / 已退 ${usage.returnedQty}`;
    } else if (kind === "consumptions" && typeof response.allReservedSettled === "boolean") {
      detail = response.allReservedSettled ? "：该单预留已全部结清" : "：仍有未结预留";
    } else if (kind === "releases" && Array.isArray(response.outstanding)) {
      detail = response.outstanding.length === 0
        ? "：已无未结预留"
        : `：仍有 ${response.outstanding.length} 项未结预留`;
    }
    result.value = `已${labelOf(kind)}${detail}`;
    ui.pushToast("success", `配件${labelOf(kind)}成功`, result.value);
    emit("refresh");
  } catch (caught) {
    error.value = errorMessage(caught, { operation: `${labelOf(kind)}配件`, write: true,
      permission: "请联系负责库存的人员或服务经理核对本单的配件权限。" });
  } finally {
    submitting.value = null;
  }
}

function labelOf(kind: PartMovementKind): string {
  switch (kind) {
    case "reservations":
      return "预留";
    case "consumptions":
      return "消耗";
    case "returns":
      return "退回";
    default:
      return "释放";
  }
}
</script>

<template>
  <section class="card parts-panel" aria-label="配件台账">
    <div class="card-header">
      <div>
        <h2 class="card-title">配件台账</h2>
        <p class="card-subtitle">选择配件后登记库存操作。</p>
      </div>
    </div>

    <LoadingState v-if="loading" label="加载配件" />
    <p v-else-if="loadError" class="form-error" role="alert">{{ loadError }}</p>
    <template v-else>
      <div class="parts-form">
        <FormField label="配件范围" for-id="pm-source">
          <select class="control" id="pm-source" v-model="source">
            <option value="candidate">本单候选配件</option>
            <option value="ledger">本单配件记录</option>
          </select>
        </FormField>
        <FormField label="配件" for-id="pm-part" required>
          <select class="control" id="pm-part" v-model="partId">
            <option :value="null">{{ parts.length ? "请选择配件" : "本范围暂无配件" }}</option>
            <option v-for="part in parts" :key="part.partId" :value="part.partId" :disabled="!part.selectable">
              {{ partChoiceLabel(part) }}
            </option>
          </select>
        </FormField>
        <FormField label="数量" for-id="pm-qty" required :error="qtyError" hint="最多 2 位小数">
          <input class="control" id="pm-qty" v-model="qty" type="text" @input="qtyError = null" inputmode="decimal" />
        </FormField>
      </div>
      <div v-if="source === 'ledger'" class="parts-form">
        <FormField v-if="canReturn" label="退回原因" for-id="pm-return-reason">
          <select class="control" id="pm-return-reason" v-model="returnReason">
            <option value="1">换件失败</option>
            <option value="2">错件</option>
            <option value="3">质检退回清点</option>
            <option value="4">其他</option>
          </select>
        </FormField>
        <FormField v-if="canReturn && returnReason === '4'" label="退回原因说明" for-id="pm-return-note" required>
          <input class="control" id="pm-return-note" v-model="returnNote" maxlength="255" />
        </FormField>
        <FormField v-if="canReserve" label="释放原因" for-id="pm-release-reason">
          <select class="control" id="pm-release-reason" v-model="releaseReason">
            <option value="1">报价作废</option>
            <option value="2">工单取消</option>
            <option value="3">换件</option>
            <option value="4">其他</option>
          </select>
        </FormField>
        <FormField v-if="canReserve && releaseReason === '4'" label="释放原因说明" for-id="pm-release-note" required>
          <input class="control" id="pm-release-note" v-model="releaseNote" maxlength="255" />
        </FormField>
      </div>
      <p v-if="selected" class="hint">
        单位 {{ selected.unit }}。
      </p>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-if="result" class="result">{{ result }}</p>

      <div class="parts-actions">
        <div v-for="action in actions" :key="action.kind" class="parts-action">
          <AppButton
            :variant="action.tone"
            size="sm"
            :disabled="!action.allowed || !partId || submitting !== null || (action.kind === 'reservations') !== (source === 'candidate')"
            :loading="submitting === action.kind"
            @click="move(action.kind)"
          >
            {{ action.label }}
          </AppButton>
          <span class="parts-action__hint">{{ action.hint }}</span>
          <span v-if="!action.allowed" class="parts-action__denied">无权限</span>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.parts-panel { padding: var(--space-4) var(--space-5); display: flex; flex-direction: column; gap: var(--space-3); }
.parts-form { display: grid; grid-template-columns: 2fr 0.8fr 1fr; gap: var(--space-3); }
.hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.form-error { color: var(--color-danger); font-size: var(--text-sm); }
.result { color: var(--color-success-text); font-size: var(--text-sm); }
.parts-actions { display: flex; flex-direction: column; gap: var(--space-2); border-top: var(--border-width) solid var(--color-border); padding-top: var(--space-3); }
.parts-action { display: grid; grid-template-columns: 96px 1fr auto; gap: var(--space-3); align-items: center; }
.parts-action__hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.parts-action__denied { color: var(--color-danger); font-size: var(--text-xs); }
@media (max-width: 720px) {
  .parts-form { grid-template-columns: 1fr; }
  .parts-action { grid-template-columns: 1fr; gap: var(--space-1); }
}
</style>
