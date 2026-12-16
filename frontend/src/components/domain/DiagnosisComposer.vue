<script setup lang="ts">
import { computed, ref, watch } from "vue";
import type { AttachmentItem, DiagnosisView } from "@/api/types";
import type { AssistantAdoption } from "@/api/assistant";
import { diagnosisApi, type DiagnosisCreated } from "@/api/write";
import { errorMessage, ApiError } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import { newIdempotencyKey, newRequestId } from "@/utils/ids";
import AppButton from "@/components/ui/AppButton.vue";
import FormField from "@/components/ui/FormField.vue";

// 本地草稿按工单隔离，正式提交后才生成诊断版本。
const props = defineProps<{
  orderId: number;
  /** 工单当前乐观锁版本（提交时带上，防止覆盖别人的修改）。 */
  version: number;
  statusCode: number;
  current: DiagnosisView | null;
  attachments: AttachmentItem[];
  /** 可用的 AI 采纳草稿（status=DRAFT）。 */
  adoptions: AssistantAdoption[];
  /** 采纳草稿加载中（可选；不阻断手写诊断）。 */
  adoptionsLoading?: boolean;
  canWrite: boolean;
  /** 结构图/助手带入的候选文本。 */
  seed: { text: string; nonce: number } | null;
}>();

const emit = defineEmits<{
  submitted: [value: DiagnosisCreated];
  refresh: [];
}>();

const ui = useUiStore();

const auth = useAuthStore();
const draftKey = computed(() => `wxxm.diagnosis.draft.${auth.user?.id}.${props.orderId}`);

const faultType = ref("");
const result = ref<"REPAIRABLE" | "NFF">("REPAIRABLE");
const symptom = ref("");
const rootCause = ref("");
const suggestedAction = ref("");
const changeSummary = ref("");
const qcRequired = ref(true);
const evidenceIds = ref<number[]>([]);
const adoptionId = ref<number | null>(null);
const seeded = ref(false);

const submitting = ref(false);
const error = ref<string | null>(null);
const errorCode = ref<number | null>(null);
const lastResult = ref<DiagnosisCreated | null>(null);

const stageBlocked = computed(() => {
  if (props.statusCode === 70 || props.statusCode === 80) {
    return "工单已结束（已交付/已取消），不能再追加诊断。";
  }
  if (props.statusCode >= 50) {
    return "质检开始后不能追加诊断。";
  }
  return null;
});

const nff = computed(() => result.value === "NFF");
const evidenceReady = computed(() => !nff.value || evidenceIds.value.length > 0);

const canSubmit = computed(
  () =>
    props.canWrite &&
    !stageBlocked.value &&
    !submitting.value &&
    faultType.value.trim().length > 0 &&
    suggestedAction.value.trim().length > 0 &&
    evidenceReady.value
);

const selectedAdoption = computed(() => props.adoptions.find((item) => item.id === adoptionId.value) ?? null);

watch(
  () => props.seed,
  (value) => {
    if (!value) {
      return;
    }
    symptom.value = value.text;
    seeded.value = true;
  },
  // 组件是"切到诊断分区"时才挂载的，seed 在挂载前就已赋值；
  // 不加 immediate 会导致"点了生成草稿但输入框为空"（浏览器实测发现）。
  { immediate: true }
);

watch(nff, (value) => {
  if (value) {
    qcRequired.value = false;
  }
});

watch(
  () => props.current,
  (value) => {
    if (!value) {
      return;
    }
    faultType.value = value.faultType;
    result.value = value.result === "NFF" ? "NFF" : "REPAIRABLE";
    suggestedAction.value = value.suggestedAction;
    qcRequired.value = value.qcRequired !== 0;
  },
  { immediate: true }
);

function toggleEvidence(id: number): void {
  evidenceIds.value = evidenceIds.value.includes(id)
    ? evidenceIds.value.filter((item) => item !== id)
    : [...evidenceIds.value, id];
}

function applyAdoption(): void {
  const adoption = selectedAdoption.value;
  if (!adoption) {
    return;
  }
  symptom.value = adoption.draftText;
  seeded.value = false;
  ui.pushToast("info", "已带入草稿", "请按实际检查结果修改后再提交");
}

function saveDraft(): void {
  const payload = {
    faultType: faultType.value,
    result: result.value,
    symptom: symptom.value,
    rootCause: rootCause.value,
    suggestedAction: suggestedAction.value,
    changeSummary: changeSummary.value,
    qcRequired: qcRequired.value,
    evidenceIds: evidenceIds.value,
    savedAt: new Date().toISOString()
  };
  try {
    sessionStorage.setItem(draftKey.value, JSON.stringify(payload));
    ui.pushToast("success", "草稿已保存", "仅保留到退出登录或关闭标签页");
  } catch {
    ui.pushToast("danger", "保存失败", "浏览器存储不可用");
  }
}

function loadDraft(): void {
  try {
    const raw = sessionStorage.getItem(draftKey.value);
    if (!raw) {
      ui.pushToast("info", "没有本地草稿", "先填写并保存一次");
      return;
    }
    const data = JSON.parse(raw) as Record<string, unknown>;
    faultType.value = String(data.faultType ?? "");
    result.value = data.result === "NFF" ? "NFF" : "REPAIRABLE";
    symptom.value = String(data.symptom ?? "");
    rootCause.value = String(data.rootCause ?? "");
    suggestedAction.value = String(data.suggestedAction ?? "");
    changeSummary.value = String(data.changeSummary ?? "");
    qcRequired.value = data.qcRequired !== false;
    evidenceIds.value = Array.isArray(data.evidenceIds) ? (data.evidenceIds as number[]) : [];
    seeded.value = false;
    ui.pushToast("success", "已载入本地草稿", "请核对后再正式提交");
  } catch {
    ui.pushToast("danger", "草稿损坏", "已忽略，请重新填写");
  }
}

function clearForm(): void {
  faultType.value = "";
  result.value = "REPAIRABLE";
  symptom.value = "";
  rootCause.value = "";
  suggestedAction.value = "";
  changeSummary.value = "";
  qcRequired.value = true;
  evidenceIds.value = [];
  adoptionId.value = null;
  seeded.value = false;
  error.value = null;
  errorCode.value = null;
}

async function submit(): Promise<void> {
  if (!canSubmit.value) {
    return;
  }
  submitting.value = true;
  error.value = null;
  errorCode.value = null;
  lastResult.value = null;
  try {
    const created = await diagnosisApi.create(
      props.orderId,
      {
        faultType: faultType.value.trim(),
        result: result.value,
        symptom: symptom.value.trim() || undefined,
        rootCause: rootCause.value.trim() || undefined,
        suggestedAction: suggestedAction.value.trim(),
        qcRequired: nff.value ? false : qcRequired.value,
        changeSummary: changeSummary.value.trim() || undefined,
        attachmentIds: evidenceIds.value.length ? evidenceIds.value : undefined,
        adoptionId: adoptionId.value ?? undefined,
        expectedVersion: props.version,
        requestId: newRequestId()
      },
      newIdempotencyKey()
    );
    lastResult.value = created;
    ui.pushToast(
      "success",
      `诊断已提交（第 ${created.revisionNo} 版）`,
      created.quoteVoided ? "原报价已作废，请重新报价" : undefined
    );
    try {
      sessionStorage.removeItem(draftKey.value);
    } catch {
      // 浏览器存储不可用不影响提交结果
    }
    emit("submitted", created);
    emit("refresh");
  } catch (ex) {
    if (ex instanceof ApiError) {
      errorCode.value = ex.code;
      error.value =
        ex.code === 4106
          ? "工单已更新，请刷新后重试。"
          : ex.code === 4102
            ? "工单已结束，无法追加诊断。"
            : errorMessage(ex, { operation: "保存诊断", write: true });
    } else {
      error.value = errorMessage(ex, { operation: "保存诊断", write: true });
    }
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section class="composer" aria-label="诊断编制">
    <header class="composer__head">
      <div>
        <h2>维修诊断</h2>
        <p v-if="current">第 {{ current.revisionNo }} 版 · {{ current.faultType }}</p>
      </div>
    </header>

    <p v-if="stageBlocked" class="composer__blocked" role="status">{{ stageBlocked }}</p>

    <div v-else-if="canWrite" class="composer__body">
      <div class="composer__main">
        <p v-if="statusCode === 40" role="status">维修中仅可更正诊断说明，不可变更故障结论。</p>
        <div class="row">
          <FormField label="故障类型" for-id="dx-fault" required>
            <input id="dx-fault" v-model="faultType" class="input" maxlength="32" placeholder="充电异常" />
          </FormField>
          <FormField label="诊断结论" for-id="dx-result" required>
            <select id="dx-result" v-model="result" class="input">
              <option value="REPAIRABLE">可维修</option>
              <option value="NFF">未发现故障</option>
            </select>
          </FormField>
        </div>

        <FormField label="故障现象" for-id="dx-symptom" hint="最多 1000 字">
          <textarea id="dx-symptom" v-model="symptom" class="input textarea" rows="4" maxlength="1000" />
        </FormField>
        <p v-if="seeded" class="composer__seed" role="status">
          已带入部件信息，请按实测结果核对。
        </p>

        <FormField label="根本原因" for-id="dx-root" hint="可填写测量或观察结果">
          <textarea id="dx-root" v-model="rootCause" class="input textarea" rows="3" maxlength="1000" />
        </FormField>

        <FormField label="建议处理" for-id="dx-action" required hint="最多 500 字">
          <textarea id="dx-action" v-model="suggestedAction" class="input textarea" rows="3" maxlength="500" />
        </FormField>

        <FormField v-if="current" label="变更说明" for-id="dx-change" hint="说明与上一版的差异">
          <input id="dx-change" v-model="changeSummary" class="input" maxlength="500" />
        </FormField>

        <div class="row">
          <label class="check">
            <input v-model="qcRequired" type="checkbox" :disabled="nff" />
            <span>{{ nff ? "未发现故障，免质检" : "需要质检" }}</span>
          </label>
          <FormField v-if="adoptions.length" label="关联助手草稿（可选）" for-id="dx-adoption">
            <div class="adoption">
              <select id="dx-adoption" v-model.number="adoptionId" class="input">
                <option :value="null">不关联</option>
                <option v-for="item in adoptions" :key="item.id" :value="item.id">
                  #{{ item.id }} · {{ item.kind === "INSPECTION_STEP" ? "检查步骤" : "维修建议" }} · {{ item.draftText.slice(0, 28) }}
                </option>
              </select>
              <AppButton size="sm" variant="ghost" :disabled="!adoptionId" @click="applyAdoption">带入文本</AppButton>
              <span v-if="adoptionsLoading" class="muted">加载中…</span>
            </div>
          </FormField>
        </div>

        <fieldset v-if="nff" class="evidence">
          <legend>故障证据（至少 1 个）</legend>
          <p v-if="attachments.length === 0" class="composer__warn">
            请先在「附件」上传故障证据。
          </p>
          <label v-for="item in attachments" :key="item.attachmentId" class="evidence__row">
            <input
              type="checkbox"
              :checked="evidenceIds.includes(item.attachmentId)"
              @change="toggleEvidence(item.attachmentId)"
            />
            <span>{{ item.fileName }}</span>
            <em>{{ item.contentType }} · {{ Math.round(item.sizeBytes / 1024) }} KB</em>
          </label>
        </fieldset>

        <div v-if="error" class="composer__error" role="alert">
          {{ error }}
          <details v-if="errorCode"><summary>技术详情</summary>错误码 {{ errorCode }}</details>
        </div>

        <div class="composer__actions">
          <AppButton v-if="canWrite" variant="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
            正式提交诊断
          </AppButton>
          <AppButton variant="secondary" :disabled="submitting" @click="saveDraft">保存本地草稿</AppButton>
          <AppButton variant="ghost" :disabled="submitting" @click="loadDraft">载入草稿</AppButton>
          <AppButton variant="ghost" :disabled="submitting" @click="clearForm">清空</AppButton>
        </div>
      </div>

      <aside v-if="canWrite" class="composer__aside">
        <h3>提交前检查</h3>
        <ul>
          <li :class="{ ok: faultType.trim() }">故障类型已填写</li>
          <li :class="{ ok: suggestedAction.trim() }">建议处理已填写</li>
          <li v-if="nff" :class="{ ok: evidenceReady }">已选择故障证据</li>
        </ul>
        <p class="muted">
          提交后保留历史版本。若诊断有实质性变更，原报价将作废。
        </p>
        <div v-if="lastResult" class="composer__result" role="status">
          <p>已提交第 {{ lastResult.revisionNo }} 版。</p>
          <p v-if="lastResult.quoteVoided">原报价已作废，请重新报价。</p>
          <p v-else-if="!lastResult.materialChange">本次更正不影响原报价。</p>
        </div>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.composer {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.composer__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}
.composer__head h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.composer__body.composer__body--readonly { grid-template-columns: 1fr; }
.composer__head p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  line-height: 1.6;
}
.composer__blocked {
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-md);
  background: var(--color-warning-soft, #fff7e6);
  color: var(--color-warning, #8a5a00);
  font-size: var(--text-sm);
}
.composer__body {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(260px, 1fr);
  gap: var(--space-4);
  align-items: start;
}
.composer__main {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-3);
}
.textarea {
  resize: vertical;
  min-height: 72px;
  font-family: inherit;
}
.check {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: var(--text-sm);
}
.adoption {
  display: flex;
  gap: var(--space-2);
  align-items: center;
}
.evidence {
  border: var(--border-default);
  border-radius: var(--radius-md);
  padding: var(--space-3);
}
.evidence legend {
  padding: 0 var(--space-1);
  font-size: var(--text-xs);
  color: var(--color-text-secondary);
}
.evidence__row {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: var(--text-sm);
  padding: 2px 0;
}
.evidence__row em {
  font-style: normal;
  color: var(--color-text-tertiary);
  font-size: 10px;
}
.composer__seed {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: rgba(37, 99, 235, 0.08);
  color: #1d4ed8;
  font-size: var(--text-xs);
}
.composer__warn {
  color: var(--color-danger, #b42318);
  font-size: var(--text-xs);
  margin-bottom: var(--space-2);
}
.composer__error {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft, #fde8e8);
  color: var(--color-danger, #b42318);
  font-size: var(--text-sm);
}
.composer__actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: var(--border-default);
}
.composer__aside {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface-muted, #f9fafb);
  padding: var(--space-4);
  font-size: var(--text-xs);
  position: sticky;
  top: var(--space-4);
}
.composer__aside h3 {
  font-size: var(--text-sm);
  font-weight: var(--weight-semibold);
  margin-bottom: var(--space-2);
}
.composer__aside ul {
  list-style: none;
  padding: 0;
  margin: 0 0 var(--space-3);
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}
.composer__aside li::before {
  content: "○ ";
  color: var(--color-text-tertiary);
}
.composer__aside li.ok::before {
  content: "● ";
  color: var(--color-success, #1a7f37);
}
.composer__result {
  margin-top: var(--space-3);
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-success-soft, #e6f4ea);
  color: var(--color-success, #1a7f37);
}
.mono {
  font-family: var(--font-mono, ui-monospace, monospace);
}
.muted {
  color: var(--color-text-tertiary);
  font-size: 10px;
  line-height: 1.6;
}
@media (max-width: 1000px) {
  .composer__body {
    grid-template-columns: 1fr;
  }
  .composer__aside {
    position: static;
  }
  .row {
    grid-template-columns: 1fr;
  }
}
</style>
