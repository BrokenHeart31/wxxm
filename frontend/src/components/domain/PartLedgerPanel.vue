<script setup lang="ts">
/**
 * 配件台账面板（`T-P302` + `T-P210`）：预留 / 消耗 / 退回 / 释放。
 *
 * <p>**四条动作不可合并**（`ADR-0023`/`ADR-0041`）：预留只锁库存、消耗才减在手、退回加回在手、
 * 释放只减预留。界面用一句话把每条的方向写出来，避免"点错按钮导致库存虚增"。
 *
 * <p>库存不足（`4201`）与"未预留就消耗/退回"（`4103`）都是**业务拒绝**，按后端消息原样提示，不重试。
 */
import { computed, onMounted, ref } from "vue";
import AppButton from "../ui/AppButton.vue";
import FormField from "../ui/FormField.vue";
import LoadingState from "../ui/LoadingState.vue";
import type { PartItem } from "../../api/types";
import { partApi } from "../../api/endpoints";
import { partLedgerApi, type PartMovementKind } from "../../api/write";
import { errorMessage } from "../../api/errors";
import { newIdempotencyKey, newRequestId } from "../../utils/ids";
import { formatMoney } from "../../utils/format";
import { useUiStore } from "../../stores/ui";

const props = defineProps<{
  orderId: number;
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
const qty = ref("1.00");
const reasonCode = ref("3");

const selected = computed(() => parts.value.find((part) => part.partId === partId.value) ?? null);

/** 四条动作的说明与权限（顺序固定，便于与后端四条端点一一对照）。 */
const actions = computed<Array<{ kind: PartMovementKind; label: string; hint: string; allowed: boolean; tone: "primary" | "secondary" | "danger" }>>(() => [
  {
    kind: "reservations",
    label: "预留",
    hint: "锁定库存（只增预留，不减在手）；报价确认后使用",
    allowed: props.canReserve,
    tone: "primary"
  },
  {
    kind: "consumptions",
    label: "消耗",
    hint: "实际用料（同时减在手与预留）；维修完成时使用",
    allowed: props.canConsume,
    tone: "primary"
  },
  {
    kind: "returns",
    label: "退回",
    hint: "错件/换件失败（增加在手）；需要原因码",
    allowed: props.canReturn,
    tone: "secondary"
  },
  {
    kind: "releases",
    label: "释放",
    hint: "取消或作废时释放预留（只减预留，不碰在手）",
    allowed: props.canReserve,
    tone: "secondary"
  }
]);

const needsReasonCode = computed(() => true);

async function loadParts(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    const page = await partApi.list({ current: 1, size: 100, status: 1 });
    parts.value = page.records;
    if (parts.value.length > 0 && partId.value === null) {
      partId.value = parts.value[0].partId;
    }
  } catch (caught) {
    loadError.value = errorMessage(caught, { operation: "加载配件" });
  } finally {
    loading.value = false;
  }
}

onMounted(loadParts);

async function move(kind: PartMovementKind): Promise<void> {
  if (partId.value === null) {
    error.value = "请先选择配件";
    return;
  }
  if (!/^\d+(\.\d{1,2})?$/.test(qty.value) || Number(qty.value) <= 0) {
    error.value = "数量必须大于 0，最多 2 位小数";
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
        reasonCode: kind === "returns" || kind === "releases" ? Number(reasonCode.value) : undefined,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    // 四个端点并不同构：只有 reserve/return 返回 partUsage；consume 返回 allReservedSettled；
    // release 返回 outstanding。按动作分支取值，不做"一定存在"的假设。
    const usage = response.partUsage?.[0];
    let detail = "";
    if (usage) {
      detail = `：预留 ${usage.reservedQty} / 已耗 ${usage.consumedQty} / 已退 ${usage.returnedQty} / 未结 ${usage.outstandingQty}`;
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
        <p class="card-subtitle">库存只追加流水；余额由流水推导，任何动作都不会让库存为负。</p>
      </div>
    </div>

    <LoadingState v-if="loading" label="加载配件" />
    <p v-else-if="loadError" class="form-error" role="alert">{{ loadError }}</p>
    <template v-else>
      <div class="parts-form">
        <FormField label="配件" for-id="pm-part" required>
          <select id="pm-part" v-model="partId">
            <option v-for="part in parts" :key="part.partId" :value="part.partId">
              {{ part.code }} · {{ part.name }}（参考价 {{ formatMoney(part.refPrice) }}/{{ part.unit }}）
            </option>
          </select>
        </FormField>
        <FormField label="数量" for-id="pm-qty" required hint="最多 2 位小数">
          <input id="pm-qty" v-model="qty" type="text" inputmode="decimal" />
        </FormField>
        <FormField v-if="needsReasonCode" label="原因码" for-id="pm-reason" hint="退回/释放必填：1 客户取消 2 诊断变更 3 错件 4 其它">
          <select id="pm-reason" v-model="reasonCode">
            <option value="1">1 客户取消</option>
            <option value="2">2 诊断变更</option>
            <option value="3">3 错件/换件失败</option>
            <option value="4">4 其它</option>
          </select>
        </FormField>
      </div>

      <p v-if="selected" class="hint">
        当前选择：<strong>{{ selected.name }}</strong>（{{ selected.code }}），单位 {{ selected.unit }}。
      </p>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-if="result" class="result">{{ result }}</p>

      <div class="parts-actions">
        <div v-for="action in actions" :key="action.kind" class="parts-action">
          <AppButton
            :variant="action.tone"
            size="sm"
            :disabled="!action.allowed || submitting !== null"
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
