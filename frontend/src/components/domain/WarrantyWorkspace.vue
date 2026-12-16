<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { orderApi } from "@/api/endpoints";
import { ApiError, errorMessage, NetworkError } from "@/api/errors";
import type { AttachmentItem, OrderDetail, TimelineItem, WarrantyDecision, WarrantyEvaluation } from "@/api/types";
import AttachmentPanel from "@/components/domain/AttachmentPanel.vue";
import AppButton from "@/components/ui/AppButton.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";
import { actorLabel, formatDate, formatDateTime, warrantyLabel } from "@/utils/format";
import { newIdempotencyKey, newRequestId } from "@/utils/ids";

const props = defineProps<{ order: OrderDetail; canRead: boolean; canDecide: boolean; canUpload: boolean; section: "overview" | "work" }>();
const emit = defineEmits<{ refresh: [] }>();

const options = [
  { value: "IN_WARRANTY", code: 1, label: "在保" },
  { value: "OUT_OF_WARRANTY", code: 2, label: "超保" },
  { value: "WAIVED", code: 3, label: "特批保修" }
] as const;
const missingLabels: Record<string, string> = {
  purchaseDate: "购买日期",
  warrantyMonths: "原厂保修月数",
  purchaseChannel: "购买渠道"
};
const id = computed(() => `warranty-${props.section}`);
const active = computed(() => props.order.statusCode === 20 || props.order.statusCode === 30);
const evaluation = ref<WarrantyEvaluation | null>(null);
const decision = ref<WarrantyDecision | "">("");
const reason = ref("");
const pending = ref<"evaluate" | "save" | "approve" | null>(null);
const failure = ref("");
const notice = ref("");
const approvalId = computed(() => evaluation.value?.computed.waiverApprovalId);
const reasonLength = computed(() => reason.value.trim().length);
const sameDecision = computed(() => options.some(option => option.value === decision.value && option.code === props.order.warrantyStatus));
const fromRules = computed(() => {
  const suggested = evaluation.value?.suggestedStatus;
  return options.find(option => option.value === suggested)?.label ?? "待人工裁决";
});
const savedVersion = ref(0);
const formLocked = computed(() => pending.value !== null || savedVersion.value > props.order.version);
const retry = ref<{ identity: string; requestId: string; key: string } | null>(null);
const warrantyEvidenceType = 6;
const selectedEvidence = ref<number[]>([]);
const uploadedEvidence = ref<AttachmentItem[]>([]);
const evidence = computed(() => {
  const byId = new Map(uploadedEvidence.value.map(item => [item.attachmentId, item]));
  for (const item of props.order.attachments) {
    if (item.bizType === warrantyEvidenceType) byId.set(item.attachmentId, item);
  }
  return [...byId.values()];
});

function addEvidence(item: AttachmentItem): void {
  if (item.bizId !== props.order.orderId) return;
  if (!evidence.value.some(entry => entry.attachmentId === item.attachmentId)) uploadedEvidence.value.push(item);
  if (selectedEvidence.value.length < 10 && !selectedEvidence.value.includes(item.attachmentId)) {
    selectedEvidence.value.push(item.attachmentId);
  }
}

function historyEvidence(item: TimelineItem): AttachmentItem[] {
  const ids = item.warrantyChange?.evidenceAttachmentIds ?? [];
  return evidence.value.filter(attachment => ids.includes(attachment.attachmentId));
}

const historyOpen = ref(false);
const history = ref<TimelineItem[]>([]);
const historyPage = ref(1);
const historyPages = ref(0);
const historyPending = ref(false);
const historyError = ref("");

async function loadHistory(page = historyPage.value): Promise<void> {
  historyPending.value = true;
  historyError.value = "";
  try {
    const result = await orderApi.timeline(props.order.orderId, { current: page, size: 10, action: "WARRANTY_DECISION" });
    history.value = result.records;
    historyPages.value = result.pages;
    historyPage.value = page;
  } catch (error) {
    historyError.value = errorMessage(error, { operation: "加载裁决历史" });
  } finally {
    historyPending.value = false;
  }
}

function toggleHistory(event: Event): void {
  if (!(event.currentTarget instanceof HTMLDetailsElement)) return;
  historyOpen.value = event.currentTarget.open;
  if (historyOpen.value) void loadHistory();
}

async function evaluate(): Promise<void> {
  pending.value = "evaluate";
  failure.value = "";
  notice.value = "";
  try {
    evaluation.value = await orderApi.evaluateWarranty(props.order.orderId);
  } catch (error) {
    failure.value = errorMessage(error, { operation: "评估保修资格", write: true });
  } finally {
    pending.value = null;
  }
}

async function approveWaiver(): Promise<void> {
  if (reasonLength.value < 10 || formLocked.value) return;
  pending.value = "approve";
  failure.value = "";
  try {
    await orderApi.approveWarrantyWaiver(props.order.orderId, reason.value.trim());
    evaluation.value = await orderApi.evaluateWarranty(props.order.orderId);
    notice.value = "特批审批已登记。请确认保修裁决。";
  } catch (error) {
    failure.value = errorMessage(error, { operation: "登记特批审批", write: true, permission: "请联系有特批权限的服务经理处理。" });
  } finally {
    pending.value = null;
  }
}

async function save(): Promise<void> {
  const value = decision.value;
  if (!value || formLocked.value || reasonLength.value < 10 || sameDecision.value) return;
  if (value === "WAIVED" && !approvalId.value) return;

  const payload = {
    decision: value,
    reason: reason.value.trim(),
    expectedVersion: props.order.version,
    evidenceAttachmentIds: [...selectedEvidence.value],
    ...(value === "WAIVED" ? { approvalId: approvalId.value } : {})
  };
  const identity = JSON.stringify(payload);
  const attempt = retry.value?.identity === identity
    ? retry.value : { identity, requestId: newRequestId(), key: newIdempotencyKey() };
  retry.value = attempt;
  pending.value = "save";
  failure.value = "";
  notice.value = "";
  try {
    const saved = await orderApi.decideWarranty(props.order.orderId, { ...payload, requestId: attempt.requestId }, attempt.key);
    savedVersion.value = saved.version;
    decision.value = "";
    reason.value = "";
    selectedEvidence.value = [];
    evaluation.value = null;
    retry.value = null;
    notice.value = "保修裁决已保存。符合前置条件后可继续提交诊断。";
    emit("refresh");
    if (historyOpen.value) await loadHistory();
  } catch (error) {
    if (!(error instanceof NetworkError) && !(error instanceof ApiError && error.isIdempotencyInProgress)) retry.value = null;
    if (error instanceof ApiError && error.isStaleVersion) {
      evaluation.value = null;
      failure.value = "工单已被更新，请重新评估后确认裁决。已填写的理由会保留。";
      emit("refresh");
    } else {
      failure.value = errorMessage(error, { operation: "保存保修裁决", write: true, permission: "请联系服务经理或有保修裁决权限的人员处理。" });
    }
  } finally {
    pending.value = null;
  }
}

watch(() => props.order.version, () => { evaluation.value = null; });
watch(() => props.order.orderId, () => {
  selectedEvidence.value = [];
  uploadedEvidence.value = [];
});
</script>

<template>
  <section class="card warranty" :aria-labelledby="id">
    <header class="card-header warranty__head">
      <h2 :id="id" class="card-title" tabindex="-1">保修判定</h2>
      <StatusBadge :label="warrantyLabel(order.warrantyStatus).label" :tone="warrantyLabel(order.warrantyStatus).tone" />
    </header>
    <div class="card-body warranty__body">
      <dl class="warranty__facts">
        <div><dt>当前依据</dt><dd>{{ order.warrantyBasis || "尚未记录" }}</dd></div>
        <div v-if="order.warrantyMonths !== null"><dt>维修质保</dt><dd>{{ order.warrantyMonths }} 个月</dd></div>
        <div v-if="order.warrantyEndAt"><dt>维修质保截止</dt><dd>{{ formatDate(order.warrantyEndAt) }}</dd></div>
      </dl>
      <template v-if="order.warrantyStatus === 0">
        <p class="warranty__notice">
          {{ active ? "提交诊断前需要录入保修结论。先核对购机资料并评估，再由有权人员确认。" : "本阶段无法裁决。进入诊断后可评估购机资料并确认保修结论。" }}
        </p>
        <p v-if="active && !canDecide">当前账号无保修裁决权限，请联系服务经理或授权人员处理本单。</p>
      </template>
      <div v-if="active && canRead" class="warranty__controls">
        <AppButton variant="secondary" :disabled="formLocked" @click="evaluate">
          {{ pending === "evaluate" ? "正在评估" : evaluation ? "重新评估" : "评估保修资格" }}
        </AppButton>
        <AppButton v-if="savedVersion > order.version" variant="secondary" @click="emit('refresh')">刷新保修结论</AppButton>
      </div>
      <div v-if="evaluation" class="warranty__evaluation" role="status">
        <strong>规则建议 · {{ fromRules }}</strong>
        <p>{{ evaluation.basis }}</p>
        <p v-if="evaluation.missingInputs.length">资料缺项：{{ evaluation.missingInputs.map(input => missingLabels[input] ?? input).join("、") }}。请补充资料或核对其他可核实依据。</p>
      </div>

      <form v-if="active && canDecide && evaluation" class="warranty__form" @submit.prevent="save">
        <label :for="`${id}-decision`">人工裁决</label>
        <select :id="`${id}-decision`" v-model="decision" :disabled="formLocked" required>
          <option value="" disabled>请选择核实后的结论</option>
          <option v-for="option in options" :key="option.value" :value="option.value" :disabled="option.code === order.warrantyStatus">
            {{ option.label }}
          </option>
        </select>
        <label :for="`${id}-reason`">裁决理由</label>
        <textarea
          :id="`${id}-reason`" v-model="reason" :aria-describedby="`${id}-reason-hint`" :disabled="formLocked"
          rows="3" required minlength="10" maxlength="500"
        />
        <p :id="`${id}-reason-hint`" class="warranty__hint">说明已核对的凭证、规则或例外依据，10 至 500 字。</p>
        <details class="warranty__evidence">
          <summary>保修证据（可选）</summary>
          <AttachmentPanel
            :key="order.orderId"
            :biz-type="warrantyEvidenceType" :owner-id="order.orderId"
            v-if="canUpload"
            :attachments="[]" :can-upload="!formLocked" embedded hide-hints
            title="上传保修证据"
            @uploaded="addEvidence"
          />
          <fieldset v-if="evidence.length" :disabled="formLocked">
            <legend>本次引用的附件（最多 10 份）</legend>
            <label v-for="item in evidence" :key="item.attachmentId" class="warranty__evidence-option">
              <input
                v-model="selectedEvidence" type="checkbox" :value="item.attachmentId"
                :disabled="selectedEvidence.length >= 10 && !selectedEvidence.includes(item.attachmentId)"
              />
              {{ item.fileName }}
            </label>
          </fieldset>
        </details>
        <div v-if="decision === 'WAIVED' && !approvalId" class="warranty__evaluation">
          <p>本单尚无已通过的特批审批。审批需由有权且非申请人的人员登记。</p>
          <AppButton variant="secondary" :disabled="formLocked || reasonLength < 10" @click="approveWaiver">
            登记通过的特批审批
          </AppButton>
        </div>
        <AppButton
          variant="primary" type="submit"
          :disabled="formLocked || !decision || reasonLength < 10 || sameDecision || (decision === 'WAIVED' && !approvalId)"
        >
{{ pending === "save" ? "正在保存" : "保存保修裁决" }}
</AppButton>
      </form>
      <p v-if="failure" role="alert" class="warranty__failure">{{ failure }}</p>
      <p v-if="notice" role="status">{{ notice }}</p>

      <details v-if="canRead" class="warranty__history" @toggle="toggleHistory">
        <summary>裁决记录</summary>
        <p v-if="historyPending" role="status">正在加载裁决记录</p>
        <div v-else-if="historyError">
          <p role="alert">{{ historyError }}</p>
          <AppButton variant="secondary" @click="loadHistory()">重试</AppButton>
        </div>
        <p v-else-if="!history.length">暂无裁决记录</p>
        <ol v-else>
          <li v-for="item in history" :key="item.id">
            <strong v-if="item.warrantyChange">{{ warrantyLabel(item.warrantyChange.from).label }} → {{ warrantyLabel(item.warrantyChange.to).label }}</strong>
            <span>{{ actorLabel(item.operator, item.operatorName, item.operatorActive) }} · {{ formatDateTime(item.operatedAt) }}</span>
            <p v-if="item.reason">{{ item.reason }}</p>
            <AttachmentPanel
              v-if="historyEvidence(item).length"
              :biz-type="warrantyEvidenceType" :attachments="historyEvidence(item)"
              :can-upload="false" embedded hide-hints title="本次裁决的证据" description=""
            />
          </li>
        </ol>
        <div v-if="historyPages > 1" class="warranty__controls">
          <AppButton variant="secondary" :disabled="historyPage <= 1 || historyPending" @click="loadHistory(historyPage - 1)">上一页</AppButton>
          <span>{{ historyPage }} / {{ historyPages }}</span>
          <AppButton variant="secondary" :disabled="historyPage >= historyPages || historyPending" @click="loadHistory(historyPage + 1)">下一页</AppButton>
        </div>
      </details>
    </div>
  </section>
</template>

<style scoped>
.warranty { border: var(--border-default); border-radius: var(--radius-lg); background: var(--color-surface); }
.warranty__head { display: flex; justify-content: space-between; align-items: center; padding: var(--space-4); border-bottom: var(--border-default); }
.warranty__head h2 { margin: 0; font-size: var(--text-base); }
.warranty__body { display: grid; gap: var(--space-3); padding: var(--space-4); font-size: var(--text-sm); }
.warranty__body p { margin: 0; }
.warranty__facts { display: flex; flex-wrap: wrap; gap: var(--space-3) var(--space-6); margin: 0; }
.warranty__facts dt, .warranty__hint, .warranty__history li span { color: var(--color-text-secondary); }
.warranty__facts dd { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.warranty__notice, .warranty__evaluation { padding: var(--space-3); border-radius: var(--radius-md); background: var(--color-surface-sunken); }
.warranty__evaluation { display: grid; gap: var(--space-2); }
.warranty__notice { border-inline-start: var(--border-default); }
.warranty__controls { display: flex; align-items: center; flex-wrap: wrap; gap: var(--space-2); }
.warranty__form { display: grid; gap: var(--space-2); justify-items: start; }
.warranty__form label { font-weight: var(--weight-semibold); }
.warranty__form select, .warranty__form textarea {
  width: 100%;
  padding: var(--space-2) var(--space-3);
  border: var(--border-default);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text);
  font: inherit;
}
.warranty__form textarea { resize: vertical; }
.warranty__evidence { width: 100%; }
.warranty__evidence summary { cursor: pointer; }
.warranty__evidence fieldset { min-inline-size: 0; margin-block: var(--space-2); border: var(--border-default); }
.warranty__evidence-option { display: flex; gap: var(--space-2); overflow-wrap: anywhere; }
.warranty__failure { color: var(--color-danger); }
.warranty__history { border-top: var(--border-default); padding-top: var(--space-3); }
.warranty__history summary { cursor: pointer; font-weight: var(--weight-semibold); }
.warranty__history ol { padding-inline-start: var(--space-5); }
.warranty__history li { margin-top: var(--space-2); }
.warranty__history li strong { margin-inline-end: var(--space-2); }
</style>
