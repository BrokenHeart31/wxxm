<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { RouterLink, useRoute } from "vue-router";
import { orderApi, reportApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { OrderDetail, QuoteVersion, ReportRefView, TimelineItem } from "@/api/types";
import { actionMeta, statusMeta, type ActionMeta } from "@/utils/orderStatus";
import { formatDate, formatDateTime, formatMoney, qcResultLabel, quoteStatusLabel, reportStatusLabel, warrantyLabel } from "@/utils/format";
import { newIdempotencyKey } from "@/utils/ids";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppDrawer from "@/components/ui/AppDrawer.vue";
import ConfirmDialog from "@/components/ui/ConfirmDialog.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";
import OrderActionDrawer from "@/components/domain/OrderActionDrawer.vue";
import OrderStatusStepper from "@/components/domain/OrderStatusStepper.vue";
import TimelineList from "@/components/domain/TimelineList.vue";
import QuoteComposer from "@/components/domain/QuoteComposer.vue";
import QcSubmitPanel from "@/components/domain/QcSubmitPanel.vue";
import RepairAssistantPanel from "@/components/domain/RepairAssistantPanel.vue";
import PartLedgerPanel from "@/components/domain/PartLedgerPanel.vue";
import AfterSalesPanel from "@/components/domain/AfterSalesPanel.vue";
import AttachmentPanel from "@/components/domain/AttachmentPanel.vue";
import DeliverDialog from "@/components/domain/DeliverDialog.vue";
import NffCloseDialog from "@/components/domain/NffCloseDialog.vue";
import ReportSummary from "@/components/domain/ReportSummary.vue";
import DeviceRepairPanel from "@/components/domain/DeviceRepairPanel.vue";
import Device3DPanel from "@/components/domain/Device3DPanel.vue";
import DiagnosisComposer from "@/components/domain/DiagnosisComposer.vue";
import { assistantApi, type AssistantAdoption } from "@/api/assistant";

const route = useRoute();
const auth = useAuthStore();
const ui = useUiStore();

const orderId = computed(() => Number(route.params.id));
const loading = ref(true);
const error = ref<string | null>(null);
const forbidden = ref(false);
const detail = ref<OrderDetail | null>(null);
const timeline = ref<TimelineItem[]>([]);
const quotes = ref<QuoteVersion[]>([]);
type TabKey = "overview" | "timeline" | "quotes" | "quality" | "parts" | "attachments" | "aftersales" | "knowledge" | "device" | "diagnosis";
const tab = ref<TabKey>("overview");

const actionOpen = ref(false);
const selectedAction = ref<ActionMeta | null>(null);
const deliverOpen = ref(false);
const nffOpen = ref(false);
const reportOpen = ref(false);
const reportLoading = ref(false);
const reportError = ref<string | null>(null);
const reportHtml = ref("");
const reportSnapshot = ref<unknown>(null);
const reportSummaryLoading = ref(false);
const selectedReport = ref<ReportRefView | null>(null);
const issueTarget = ref<ReportRefView | null>(null);
const issueConfirmOpen = ref(false);
const issuing = ref(false);

const allowedActions = computed(() =>
  (detail.value?.allowedActions ?? []).map((code) => actionMeta(code)).filter((meta): meta is ActionMeta => !!meta)
);

const usableActions = computed(() =>
  allowedActions.value.filter((meta) => !meta.unsupportedReason && auth.hasPerm(meta.permission))
);

const blockedActions = computed(() =>
  allowedActions.value.filter((meta) => !!meta.unsupportedReason || !auth.hasPerm(meta.permission))
);

const canReadKnowledge = computed(() => auth.hasPerm("kb:read"));
const canAssist = computed(() => auth.hasPerm("assistant:use"));
const canDiagnose = computed(() => auth.hasPerm("diagnosis:write"));

/**
 * 设备结构图 → 诊断草稿 / 智能助手的交接状态（`P6` / 6.5）。
 *
 * <p>用 `nonce` 而不是直接传字符串：技师可能对同一部件重复点击"生成草稿"，
 * 需要每次都触发一次预填（否则第二次点击没有反应）。
 */
const diagnosisSeed = ref<{ text: string; nonce: number } | null>(null);
const assistantSeed = ref<{ text: string; nonce: number } | null>(null);

/** 未使用的 AI 采纳草稿（诊断提交时可关联，`ADR-0075`）。 */
const adoptions = ref<AssistantAdoption[]>([]);
const adoptionsLoading = ref(false);

async function loadAdoptions(): Promise<void> {
  if (!canDiagnose.value) {
    return;
  }
  adoptionsLoading.value = true;
  try {
    const page = await assistantApi.listAdoptions(orderId.value, 1, 50);
    adoptions.value = page.records.filter((item) => item.status === "DRAFT");
  } catch {
    // 采纳草稿是"可选加速项"，读取失败不阻断诊断编制
    adoptions.value = [];
  } finally {
    adoptionsLoading.value = false;
  }
}

function onDeviceDraft(payload: { source: string; text: string; componentIds: string[] }): void {
  diagnosisSeed.value = { text: payload.text, nonce: Date.now() };
  tab.value = "diagnosis";
  void loadAdoptions();
}

function onDeviceAssist(question: string): void {
  assistantSeed.value = { text: question, nonce: Date.now() };
  tab.value = "knowledge";
}

function onDiagnosisSubmitted(): void {
  diagnosisSeed.value = null;
  void loadAdoptions();
}

/**
 * 分区 tab（`T-P403` 二轮加"维修资料"）。
 *
 * <p>按权限过滤而不是渲染后再禁用：没有 `kb:read` 的角色（如财务）不应看到"维修资料"
 * 这个入口——点进去必然 403，属于假入口。
 */
const tabs = computed(() =>
  (
    [
      { key: "overview", label: "概览", perm: null },
      { key: "timeline", label: "时间线", perm: null },
      { key: "quotes", label: "报价", perm: null },
      { key: "parts", label: "配件", perm: null },
      { key: "device", label: "设备结构", perm: null },
      { key: "diagnosis", label: "诊断", perm: "diagnosis:write" },
      { key: "knowledge", label: "智能助手", perm: "kb:read" },
      { key: "quality", label: "质检与报告", perm: null },
      { key: "attachments", label: "附件", perm: null },
      { key: "aftersales", label: "售后", perm: null }
    ] as { key: TabKey; label: string; perm: string | null }[]
  ).filter((item) => !item.perm || auth.hasPerm(item.perm))
);

/** 交付签名件（`biz_type=3`）：只有这些能作为 `DELIVER` 的 `signatureAttachmentId`。 */
const signatureAttachments = computed(() =>
  (detail.value?.attachments ?? []).filter((item) => item.bizType === 3)
);

/** 故障证据（`biz_type=1`）：NFF 结案要求"已改绑到当前诊断版本"的证据 ≥ 1。 */
const evidenceAttachments = computed(() =>
  (detail.value?.attachments ?? []).filter((item) => item.bizType === 1)
);

/** NFF 前置所需的"当前版本证据"（后端 `countEvidence` 只认 `biz_id = revision.id`）。 */
const revisionEvidence = computed(() => {
  const revisionId = detail.value?.currentDiagnosis?.revisionId;
  if (!revisionId) {
    return [];
  }
  return evidenceAttachments.value.filter((item) => item.bizId === revisionId);
});

/**
 * 标签页键盘导航（`WAI-ARIA` tabs 模式）：左右箭头切换、Home/End 跳到首尾。
 *
 * <p>只按 Tab 键会在 7 个标签间逐个停留，键盘用户要按 7 次才能到内容区；
 * 业界通行做法是**漫游 tabindex**：只有当前标签可 Tab 聚焦，其余用箭头切换。
 */
function onTabKeydown(event: KeyboardEvent, index: number): void {
  const keys = ["ArrowRight", "ArrowLeft", "Home", "End"];
  if (!keys.includes(event.key)) {
    return;
  }
  event.preventDefault();
  const list = tabs.value;
  let next = index;
  if (event.key === "ArrowRight") {
    next = (index + 1) % list.length;
  } else if (event.key === "ArrowLeft") {
    next = (index - 1 + list.length) % list.length;
  } else if (event.key === "Home") {
    next = 0;
  } else if (event.key === "End") {
    next = list.length - 1;
  }
  tab.value = list[next].key;
  document.getElementById(`tab-${list[next].key}`)?.focus();
}

/** 写操作权限（后端仍会二次校验；这里只决定按钮是否出现与"无权限"说明）。 */
const canQuoteWrite = computed(() => auth.hasPerm("quote:create"));
const canQuoteConfirm = computed(() => auth.hasPerm("quote:confirm"));
const canInspect = computed(() => auth.hasPerm("qc:inspect"));
const canQcReturn = computed(() => auth.hasPerm("qc:return"));
const canPartIssue = computed(() => auth.hasPerm("part:issue"));
const canPartConsume = computed(() => auth.hasPerm("part:consume"));
const canPartReturn = computed(() => auth.hasPerm("part:return"));
const canCaseCreate = computed(() => auth.hasPerm("after_sales:create"));
const canCaseHandle = computed(() => auth.hasPerm("after_sales:handle"));
const canRefund = computed(() => auth.hasPerm("finance:refund"));
const canUpload = computed(() => auth.hasPerm("attachment:upload"));
const isTerminal = computed(() => detail.value?.statusCode === 70 || detail.value?.statusCode === 80);

function openAction(meta: ActionMeta): void {
  // 交付 / NFF 用专用弹窗：载荷里的签名件与审批 id 只能从服务端数据里选，不能手填
  if (meta.dialog === "deliver") {
    deliverOpen.value = true;
    return;
  }
  if (meta.dialog === "nff") {
    nffOpen.value = true;
    return;
  }
  selectedAction.value = meta;
  actionOpen.value = true;
}

/** 只取数据、不改页面加载态。 */
async function fetchAll(): Promise<void> {
  const [detailData, timelinePage, quotePage] = await Promise.all([
    orderApi.detail(orderId.value),
    orderApi.timeline(orderId.value, { current: 1, size: 100 }),
    orderApi.quotes(orderId.value, { current: 1, size: 20 })
  ]);
  detail.value = detailData;
  timeline.value = timelinePage.records;
  quotes.value = quotePage.records;
}

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  forbidden.value = false;
  try {
    await fetchAll();
  } catch (ex) {
    if (ex instanceof ForbiddenError) {
      forbidden.value = true;
    } else {
      error.value = errorMessage(ex);
    }
  } finally {
    loading.value = false;
  }
}

async function openReport(report: ReportRefView): Promise<void> {
  selectedReport.value = report;
  reportOpen.value = true;
  reportLoading.value = true;
  reportError.value = null;
  reportHtml.value = "";
  reportSnapshot.value = null;
  reportSummaryLoading.value = true;
  try {
    // 正文与快照并行取：正文失败才算打开失败；快照失败只影响"文字版要点"，不挡住原件
    const [html, detail] = await Promise.allSettled([
      reportApi.content(report.reportVersionId),
      reportApi.detail(report.reportVersionId)
    ]);
    if (html.status === "fulfilled") {
      reportHtml.value = html.value;
    } else {
      throw html.reason;
    }
    if (detail.status === "fulfilled") {
      reportSnapshot.value = detail.value.snapshot;
    }
  } catch (ex) {
    reportError.value = errorMessage(ex);
  } finally {
    reportLoading.value = false;
    reportSummaryLoading.value = false;
  }
}

function requestIssue(report: ReportRefView): void {
  issueTarget.value = report;
  issueConfirmOpen.value = true;
}

async function confirmIssue(): Promise<void> {
  if (!issueTarget.value || !detail.value) return;
  issuing.value = true;
  try {
    await reportApi.issue(detail.value.orderId, issueTarget.value.reportVersionId, newIdempotencyKey());
    ui.pushToast("success", "报告已签发", "签发后报告内容冻结，后续更正会生成新版本。");
    issueConfirmOpen.value = false;
    await load();
    if (selectedReport.value) {
      await openReport(selectedReport.value);
    }
  } catch (ex) {
    ui.pushToast("danger", "签发失败", errorMessage(ex));
  } finally {
    issuing.value = false;
  }
}

function onActionSubmitted(): void {
  actionOpen.value = false;
  ui.pushToast("success", "操作已提交", "状态、流水与副作用已同事务落库。");
  void load();
}

/** 交付 / NFF 成功后：整页重载（状态、报告、时间线、允许动作都可能变），并保留标签页位置。 */
function onDialogSubmitted(): void {
  deliverOpen.value = false;
  nffOpen.value = false;
  void load();
}

/**
 * 写操作后的刷新：**不动全局 loading**。
 *
 * <p>若走 `load()` 会把整页切成骨架屏，各写操作面板随之卸载 —— 用户刚看到"已预留/已保存"的提示
 * 会瞬间消失，表单里填了一半的内容也会丢。这是 `T-P303` E2E 抓到的真实体验缺陷。
 * 刷新失败也不覆盖整页错误态：保留当前视图，用户可手动点"刷新"重试。
 */
async function refreshDetail(): Promise<void> {
  try {
    await fetchAll();
  } catch {
    // 静默失败：不把用户已经看到的页面替换成错误页
  }
}

function voidReasonLabel(reason: number | null): string {
  switch (reason) {
    case 1: return "客户拒绝";
    case 2: return "诊断实质变更";
    case 3: return "订单取消";
    case 4: return "人工作废";
    case 5: return "被新版本取代";
    default: return "—";
  }
}

onMounted(load);
watch(orderId, () => void load());
</script>

<template>
  <div class="page page-stack">
    <div class="back-row">
      <RouterLink to="/orders" class="back-link">← 返回工单列表</RouterLink>
    </div>

    <LoadingState v-if="loading" variant="detail" :rows="8" />
    <ErrorState v-else-if="error" :message="error" @retry="load" />
    <div v-else-if="forbidden" class="card">
      <EmptyState icon="shield" title="无权查看该工单" description="工单不在当前账号的网点数据范围内。请切换账号或联系管理员。" />
    </div>

    <template v-else-if="detail">
      <PageHeader
        :title="`${detail.device.brand} ${detail.device.model}`"
        :eyebrow="detail.orderNo"
        :description="`${detail.customer.name} · SN ${detail.device.sn}`"
      >
        <template #badge>
          <StatusBadge :label="statusMeta(detail.statusCode).label" :tone="statusMeta(detail.statusCode).tone" />
          <span v-if="detail.nff === 1" class="nff-flag">NFF</span>
        </template>
        <template #meta>
          <p class="header-meta">
            客户 {{ detail.customer.name }} · {{ detail.customer.phoneMasked }} ·
            保修 {{ warrantyLabel(detail.warrantyStatus).label }}
            <template v-if="detail.warrantyRuleCode">（{{ detail.warrantyRuleCode }}）</template>
          </p>
        </template>
        <template #actions>
          <AppButton variant="secondary" icon="refresh" :loading="loading" @click="refreshDetail">刷新</AppButton>
          <AppButton
            v-for="meta in usableActions"
            :key="meta.code"
            :variant="meta.tone === 'danger' ? 'danger' : 'primary'"
            :size="'md'"
            @click="openAction(meta)"
          >
            {{ meta.label }}
          </AppButton>
        </template>
      </PageHeader>

      <section class="card stepper-card" aria-label="工单进度">
        <OrderStatusStepper :current="detail.statusCode" />
        <p class="stepper-help">{{ statusMeta(detail.statusCode).help }}</p>
        <p v-if="detail.blockedReason" class="blocked-note">
          阻塞：{{ detail.blockedReason }}<template v-if="detail.blockedSince">（自 {{ formatDateTime(detail.blockedSince) }}）</template>
        </p>
      </section>

      <div v-if="blockedActions.length > 0" class="card blocked-actions">
        <h2 class="blocked-actions__title">需到专门分区完成或暂不可用的动作</h2>
        <ul>
          <li v-for="meta in blockedActions" :key="meta.code">
            <strong>{{ meta.label }}</strong>
            <span>{{ meta.unsupportedReason ?? `缺少权限：${meta.permission}` }}</span>
          </li>
        </ul>
      </div>

      <div class="tabs" role="tablist" aria-label="工单信息分区">
        <button
          v-for="(item, index) in tabs"
          :id="`tab-${item.key}`"
          :key="item.key"
          type="button"
          role="tab"
          class="tab"
          :class="{ 'tab--active': tab === item.key }"
          :aria-selected="tab === item.key"
          :aria-controls="`panel-${item.key}`"
          :tabindex="tab === item.key ? 0 : -1"
          @click="tab = item.key"
          @keydown="onTabKeydown($event, index)"
        >
          {{ item.label }}
        </button>
      </div>

      <section v-if="tab === 'overview'" :id="`panel-overview`" role="tabpanel" :aria-labelledby="`tab-overview`" class="detail-grid">
        <div class="detail-main">
          <section class="card">
            <div class="card-header"><h2 class="card-title">故障与诊断</h2></div>
            <div class="card-body stack">
              <div>
                <h3 class="field-title">客户描述</h3>
                <p class="field-text">{{ detail.faultDesc }}</p>
              </div>
              <div v-if="detail.currentDiagnosis">
                <h3 class="field-title">诊断结论</h3>
                <dl class="defs">
                  <div><dt>故障类型</dt><dd class="mono">{{ detail.currentDiagnosis.faultType }}</dd></div>
                  <div><dt>结论</dt><dd>{{ detail.currentDiagnosis.result }}</dd></div>
                  <div><dt>版本</dt><dd class="mono">#{{ detail.currentDiagnosis.revisionNo }}</dd></div>
                  <div><dt>需质检</dt><dd>{{ detail.currentDiagnosis.qcRequired === 1 ? "是" : "否" }}</dd></div>
                  <div class="defs__wide"><dt>建议处置</dt><dd>{{ detail.currentDiagnosis.suggestedAction }}</dd></div>
                  <div v-if="detail.currentDiagnosis.changeSummary" class="defs__wide"><dt>修订说明</dt><dd>{{ detail.currentDiagnosis.changeSummary }}</dd></div>
                </dl>
              </div>
              <EmptyState v-else icon="info" title="尚未提交诊断" description="技师开始诊断后，诊断版本与建议处置会显示在这里。" />
            </div>
          </section>

          <section class="card">
            <div class="card-header">
              <h2 class="card-title">报价摘要</h2>
              <span class="card-subtitle">{{ quoteStatusLabel(detail.quoteStatusCode) }}</span>
            </div>
            <div v-if="detail.currentQuoteSummary" class="card-body">
              <dl class="defs">
                <div><dt>版本</dt><dd class="mono">#{{ detail.currentQuoteSummary.versionNo }}</dd></div>
                <div><dt>状态</dt><dd>{{ detail.currentQuoteSummary.status }}</dd></div>
                <div><dt>折后净额</dt><dd class="mono">{{ formatMoney(detail.currentQuoteSummary.amountNet) }}</dd></div>
                <div><dt>税额</dt><dd class="mono">{{ formatMoney(detail.currentQuoteSummary.taxAmount) }}</dd></div>
                <div><dt>应付总额</dt><dd class="mono total">{{ formatMoney(detail.currentQuoteSummary.amountGross) }}</dd></div>
                <div><dt>发送时间</dt><dd>{{ formatDateTime(detail.currentQuoteSummary.sentAt) }}</dd></div>
                <div class="defs__wide"><dt>快照哈希</dt><dd class="mono hash" :title="detail.currentQuoteSummary.snapshotHash">{{ detail.currentQuoteSummary.snapshotHash }}</dd></div>
              </dl>
            </div>
            <div v-else class="card-body">
              <EmptyState icon="file" title="尚无报价" description="待客户确认（S30）阶段创建报价；NFF 单无需报价。" />
            </div>
          </section>
        </div>

        <aside class="detail-side">
          <section class="card">
            <div class="card-header"><h2 class="card-title">客户与设备</h2></div>
            <div class="card-body">
              <dl class="defs defs--single">
                <div><dt>客户</dt><dd>{{ detail.customer.name }}（{{ detail.customer.type === 2 ? "企业" : "个人" }}）</dd></div>
                <div><dt>联系电话</dt><dd class="mono">{{ detail.customer.phoneMasked }}</dd></div>
                <div><dt>设备</dt><dd>{{ detail.device.brand }} {{ detail.device.model }}</dd></div>
                <div><dt>序列号</dt><dd class="mono">{{ detail.device.sn }}</dd></div>
                <div><dt>购买日期</dt><dd>{{ formatDate(detail.device.purchaseDate) }}</dd></div>
                <div><dt>购买渠道</dt><dd>{{ detail.device.purchaseChannel ?? "—" }}</dd></div>
                <div><dt>出厂质保</dt><dd>{{ detail.device.warrantyMonths ?? "—" }} 个月</dd></div>
              </dl>
            </div>
          </section>

          <section class="card">
            <div class="card-header"><h2 class="card-title">保修判定</h2></div>
            <div class="card-body">
              <dl class="defs defs--single">
                <div><dt>结论</dt><dd><StatusBadge :label="detail.warrantyStatusLabel" :tone="warrantyLabel(detail.warrantyStatus).tone" /></dd></div>
                <div><dt>规则码</dt><dd class="mono">{{ detail.warrantyRuleCode ?? "—" }}</dd></div>
                <div><dt>判定依据</dt><dd>{{ detail.warrantyBasis ?? "—" }}</dd></div>
              </dl>
            </div>
          </section>

          <section v-if="detail.deliveredAt" class="card">
            <div class="card-header"><h2 class="card-title">交付与质保</h2></div>
            <div class="card-body">
              <dl class="defs defs--single">
                <div><dt>交付时间</dt><dd>{{ formatDateTime(detail.deliveredAt) }}</dd></div>
                <div><dt>签收人</dt><dd>{{ detail.receiverName ?? "—" }}</dd></div>
                <div><dt>实收金额</dt><dd class="mono">{{ formatMoney(detail.paidAmount) }}</dd></div>
                <div><dt>维修质保</dt><dd>{{ detail.warrantyMonths ?? "—" }} 个月（至 {{ formatDate(detail.warrantyEndAt) }}）</dd></div>
                <div><dt>应收</dt><dd class="mono">{{ formatMoney(detail.receivableAmount) }}</dd></div>
              </dl>
            </div>
          </section>
        </aside>
      </section>

      <section v-else-if="tab === 'timeline'" :id="`panel-timeline`" role="tabpanel" :aria-labelledby="`tab-timeline`" class="card">
        <div class="card-header">
          <div>
            <h2 class="card-title">操作时间线</h2>
            <p class="card-subtitle">排序固定为 operated_at 升序；字段变更与状态流转都在同一张流水表。</p>
          </div>
          <span class="muted text-xs">{{ timeline.length }} 条</span>
        </div>
        <div class="card-body"><TimelineList :items="timeline" /></div>
      </section>

      <section v-else-if="tab === 'quotes'" :id="`panel-quotes`" role="tabpanel" :aria-labelledby="`tab-quotes`" class="stack">
        <QuoteComposer
          :order-id="orderId"
          :order-version="detail.version"
          :quote-status-code="detail.quoteStatusCode"
          :allowed-actions="detail.allowedActions"
          :quotes="quotes"
          :can-write="canQuoteWrite || canQuoteConfirm"
          @refresh="refreshDetail"
          @confirmed="refreshDetail"
        />
        <template v-if="quotes.length === 0">
          <EmptyState title="暂无报价版本" description="该工单尚未创建报价，或报价被作废后未重报。" />
        </template>
        <template v-else>
        <article v-for="quote in quotes" :key="quote.versionId" class="card">
          <div class="card-header">
            <div>
              <h2 class="card-title">报价 V{{ quote.versionNo }} <span v-if="quote.isCurrent" class="current-tag">当前</span></h2>
              <p class="card-subtitle">
                {{ quote.status }} · 净额 {{ formatMoney(quote.amountNet) }} · 税 {{ formatMoney(quote.taxAmount) }} · 总额
                <strong class="mono">{{ formatMoney(quote.amountGross) }}</strong>
              </p>
            </div>
            <div class="quote-meta">
              <span>发送 {{ formatDateTime(quote.sentAt) }}</span>
              <span v-if="quote.confirmedAt">确认 {{ formatDateTime(quote.confirmedAt) }}</span>
              <span v-if="quote.voidReason">作废原因：{{ voidReasonLabel(quote.voidReason) }}</span>
            </div>
          </div>
          <div class="quote-items">
            <table>
              <caption class="visually-hidden">报价 V{{ quote.versionNo }} 明细</caption>
              <thead>
                <tr><th scope="col">行</th><th scope="col">名称</th><th scope="col">单位</th><th scope="col" class="num">单价</th><th scope="col" class="num">数量</th><th scope="col" class="num">金额</th></tr>
              </thead>
              <tbody>
                <tr v-for="item in quote.items" :key="item.lineNo">
                  <td class="mono">{{ item.lineNo }}</td>
                  <td>{{ item.name }}<span v-if="item.partId" class="part-tag">配件</span></td>
                  <td>{{ item.unit }}</td>
                  <td class="num mono">{{ formatMoney(item.unitPrice) }}</td>
                  <td class="num mono">{{ item.qty }}</td>
                  <td class="num mono">{{ formatMoney(item.amount) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </article>
        </template>
      </section>

      <section v-else-if="tab === 'device'" :id="`panel-device`" role="tabpanel" :aria-labelledby="`tab-device`" class="stack">
        <Device3DPanel
          :brand="detail.device.brand"
          :model="detail.device.model"
          :order-id="orderId"
        />
        <DeviceRepairPanel
          :order-id="orderId"
          :device="detail.device"
          :can-read="canReadKnowledge"
          :can-assist="canAssist"
          :can-diagnose="canDiagnose"
          @draft="onDeviceDraft"
          @assist="onDeviceAssist"
        />
      </section>

      <section v-else-if="tab === 'diagnosis'" :id="`panel-diagnosis`" role="tabpanel" :aria-labelledby="`tab-diagnosis`" class="stack">
        <DiagnosisComposer
          :order-id="orderId"
          :version="detail.version"
          :status-code="detail.statusCode"
          :current="detail.currentDiagnosis"
          :attachments="detail.attachments"
          :adoptions="adoptions"
          :adoptions-loading="adoptionsLoading"
          :can-write="canDiagnose"
          :seed="diagnosisSeed"
          @submitted="onDiagnosisSubmitted"
          @refresh="load"
        />
      </section>

      <section v-else-if="tab === 'knowledge'" :id="`panel-knowledge`" role="tabpanel" :aria-labelledby="`tab-knowledge`" class="stack">
        <RepairAssistantPanel
          v-if="canReadKnowledge"
          :order-id="orderId"
          :can-read="canReadKnowledge"
          :can-assist="canAssist"
          :seed="assistantSeed"
        />
      </section>

      <section v-else-if="tab === 'parts'" :id="`panel-parts`" role="tabpanel" :aria-labelledby="`tab-parts`" class="stack">
        <PartLedgerPanel
          :order-id="orderId"
          :can-reserve="canPartIssue"
          :can-consume="canPartConsume"
          :can-return="canPartReturn"
          @refresh="refreshDetail"
        />
      </section>

      <section v-else-if="tab === 'quality'" :id="`panel-quality`" role="tabpanel" :aria-labelledby="`tab-quality`" class="stack">
        <QcSubmitPanel
          :order-id="orderId"
          :order-version="detail.version"
          :allowed-actions="detail.allowedActions"
          :qc-rounds="detail.qcRounds"
          :can-inspect="canInspect"
          :can-return="canQcReturn"
          @refresh="refreshDetail"
          @judged="refreshDetail"
        />
        <section class="card">
          <div class="card-header">
            <div>
              <h2 class="card-title">质检轮次</h2>
              <p class="card-subtitle">退回后新开轮次（round_no+1），历史轮次不覆盖。</p>
            </div>
          </div>
          <div v-if="detail.qcRounds.length === 0" class="card-body">
            <EmptyState icon="info" title="暂无质检轮次" description="维修完成后由质检提交；NFF 结案单无需质检。" />
          </div>
          <div v-else class="card-body">
            <table class="simple-table">
              <thead><tr><th scope="col">轮次</th><th scope="col">结论</th><th scope="col">质检员</th><th scope="col">完成时间</th></tr></thead>
              <tbody>
                <tr v-for="round in detail.qcRounds" :key="round.roundNo">
                  <td class="mono">#{{ round.roundNo }}</td>
                  <td><StatusBadge :label="qcResultLabel(round.result)" :tone="round.result === 1 ? 'success' : round.result === 2 ? 'danger' : 'info'" /></td>
                  <td>{{ round.inspector ?? "—" }}</td>
                  <td>{{ formatDateTime(round.checkedAt) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <section class="card">
          <div class="card-header">
            <div>
              <h2 class="card-title">维修报告</h2>
              <p class="card-subtitle">报告只读快照；签发后内容冻结，更正必须生成新版本。</p>
            </div>
          </div>
          <div v-if="detail.reports.length === 0" class="card-body">
            <EmptyState icon="file" title="暂无报告版本" description="交付（DELIVER）时同事务生成草稿；未交付或 NFF 未生成时为空。" />
          </div>
          <ul v-else class="report-list">
            <li v-for="report in detail.reports" :key="report.reportVersionId" class="report">
              <div class="report__main">
                <strong class="mono">{{ report.reportNo }}</strong>
                <span class="text-xs muted">版本 V{{ report.versionNo }} · {{ reportStatusLabel(report.status) }}</span>
                <span class="mono report__hash" :title="report.contentHash">{{ report.contentHash.slice(0, 16) }}…</span>
              </div>
              <div class="report__actions">
                <AppButton variant="secondary" size="sm" icon="file" @click="openReport(report)">查看报告</AppButton>
                <AppButton
                  v-if="report.status === 1"
                  v-permission="'report:issue'"
                  variant="primary"
                  size="sm"
                  @click="requestIssue(report)"
                >
                  签发
                </AppButton>
              </div>
            </li>
          </ul>
        </section>
      </section>

      <section v-else-if="tab === 'attachments'" :id="`panel-attachments`" role="tabpanel" :aria-labelledby="`tab-attachments`" class="stack">
        <AttachmentPanel
          :biz-type="1"
          :owner-id="orderId"
          :attachments="evidenceAttachments"
          :can-upload="canUpload"
          title="故障证据"
          description="诊断照片、拆机照片、故障现象录像截图等。上传即归属本单证据池；提交诊断时由服务端改绑到当前诊断版本。"
          empty-text="还没有上传故障证据"
          @uploaded="refreshDetail"
        />
        <AttachmentPanel
          :biz-type="3"
          :owner-id="orderId"
          :attachments="signatureAttachments"
          :can-upload="canUpload"
          title="交付签名"
          description="客户签收凭证。交付（DELIVER）时必须选择其中一张；未绑定签名件的工单无法交付。"
          empty-text="还没有上传交付签名"
          @uploaded="refreshDetail"
        />
        <section class="card">
          <div class="card-header">
            <h2 class="card-title">附件规则</h2>
          </div>
          <div class="card-body">
            <dl class="defs">
              <div><dt>允许的格式</dt><dd>JPEG / PNG / WebP / PDF；单文件 ≤ 10MB。类型由服务端读取文件头判定，改扩展名无效。</dd></div>
              <div><dt>访问控制</dt><dd>下载走 <code>GET /api/attachments/{id}</code>，服务端按附件所属工单校验网点范围；暂存件仅上传人可见。</dd></div>
              <div><dt>存储键</dt><dd>服务端生成且从不出网；客户端只持有附件 id，无法通过猜路径读取他人文件。</dd></div>
            </dl>
          </div>
        </section>
      </section>

      <section v-else-if="tab === 'aftersales'" :id="`panel-aftersales`" role="tabpanel" :aria-labelledby="`tab-aftersales`" class="stack">
        <AfterSalesPanel
          :order-id="orderId"
          :can-create="canCaseCreate"
          :can-handle="canCaseHandle"
          :can-refund="canRefund"
          :order-terminal="isTerminal"
          :paid-amount="detail.paidAmount"
          @refresh="refreshDetail"
        />
      </section>
    </template>

    <OrderActionDrawer
      :open="actionOpen"
      :order="detail"
      :action="selectedAction"
      @close="actionOpen = false"
      @submitted="onActionSubmitted"
      @refresh="refreshDetail"
    />

    <DeliverDialog
      :open="deliverOpen"
      :order="detail"
      :signature-attachments="signatureAttachments"
      @close="deliverOpen = false"
      @submitted="onDialogSubmitted"
      @refresh="refreshDetail"
    />

    <NffCloseDialog
      :open="nffOpen"
      :order="detail"
      :evidence-attachments="revisionEvidence"
      @close="nffOpen = false"
      @submitted="onDialogSubmitted"
    />

    <AppDrawer
      :open="reportOpen"
      :title="selectedReport ? `${selectedReport.reportNo} · V${selectedReport.versionNo}` : '维修报告'"
      description="报告内容取自 report_version.snapshot_json 的不可变快照；页面不实时聚合业务表。"
      @close="reportOpen = false"
    >
      <LoadingState v-if="reportLoading" variant="detail" :rows="6" />
      <ErrorState v-else-if="reportError" :message="reportError" :retryable="false" />
      <div v-else class="report-body">
        <!--
          读屏与自动化的文字替代：报告正文在 sandbox 隔离框里，读屏器不保证能进入。
          这段与 iframe 同源（同一份 snapshot），不是另一套数据。
        -->
        <ReportSummary v-if="reportSnapshot" :snapshot="reportSnapshot" />
        <p v-else-if="reportSummaryLoading" class="report-note" role="status">正在加载文字版要点…</p>
        <p v-else class="report-note">文字版要点不可用（读取详情失败）；下方隔离框内仍为报告原件。</p>

        <section class="report-frame-wrap" aria-labelledby="report-frame-title">
          <h3 id="report-frame-title" class="report-frame__title">版式原件（隔离渲染）</h3>
          <p class="report-note">
            该区域是不带脚本、不带外链的隔离文档（<code>sandbox</code> 无任何放行能力），
            因此无法被页面的无障碍工具扫描；键盘用户可 Tab 进入后用浏览器快捷键阅读或打印。
          </p>
          <iframe
            class="report-frame"
            title="维修报告快照（隔离渲染，无脚本）"
            tabindex="0"
            sandbox=""
            :srcdoc="reportHtml"
          />
        </section>
      </div>
    </AppDrawer>

    <ConfirmDialog
      :open="issueConfirmOpen"
      title="签发维修报告"
      message="签发后报告内容与快照哈希将被冻结，不可修改；如需更正只能生成新版本。确定签发吗？"
      confirm-label="确认签发"
      tone="primary"
      :loading="issuing"
      @cancel="issueConfirmOpen = false"
      @confirm="confirmIssue"
    />
  </div>
</template>

<style scoped>
.back-row { margin-bottom: calc(var(--space-2) * -1); }
.back-link { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.header-meta { margin-top: var(--space-2); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.nff-flag { display: inline-flex; padding: 1px var(--space-2); border: 1px solid var(--color-warning-border); border-radius: var(--radius-xs); background: var(--color-warning-soft); color: var(--color-warning); font-size: 10px; }
.stepper-card { padding: var(--space-5) var(--space-6) var(--space-4); }
.stepper-help { margin-top: var(--space-2); color: var(--color-text-secondary); font-size: var(--text-xs); }
.blocked-note { margin-top: var(--space-2); color: var(--color-warning); font-size: var(--text-xs); }
.blocked-actions { padding: var(--space-4) var(--space-6); border-left: 3px solid var(--color-warning); }
.blocked-actions__title { font-size: var(--text-xs); color: var(--color-text-secondary); margin-bottom: var(--space-2); }
.blocked-actions ul { display: flex; flex-direction: column; gap: var(--space-2); }
.blocked-actions li { display: flex; gap: var(--space-3); font-size: var(--text-xs); color: var(--color-text-tertiary); flex-wrap: wrap; }
.blocked-actions strong { color: var(--color-text-secondary); font-weight: var(--weight-medium); }
.tabs {
  display: flex;
  gap: var(--space-1);
  border-bottom: var(--border-default);
  /* 窄屏（<=390px）：9 个分区放不下一行，**分区条自己横向滚动**，
     而不是把整页撑宽（整页撑宽会让右侧内容永远够不到）。 */
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: thin;
  -webkit-overflow-scrolling: touch;
}
.tabs::-webkit-scrollbar { height: 4px; }
.tabs::-webkit-scrollbar-thumb { background: var(--color-border-strong); border-radius: 2px; }
.tab { flex: 0 0 auto; white-space: nowrap; border: none; background: transparent; padding: var(--space-3) var(--space-4); color: var(--color-text-tertiary); font-size: var(--text-sm); border-bottom: 2px solid transparent; margin-bottom: -1px; }
.tab:hover { color: var(--color-text); }
.tab--active { color: var(--color-primary); border-bottom-color: var(--color-primary); font-weight: var(--weight-medium); }
.detail-grid { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(300px, 0.8fr); gap: var(--space-5); align-items: start; }
.detail-main, .detail-side, .stack { display: flex; flex-direction: column; gap: var(--space-5); }
.defs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); margin: 0; }
.defs--single { grid-template-columns: 1fr; }
.defs__wide { grid-column: 1 / -1; }
.defs dt, .field-title { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.defs dd { margin: var(--space-1) 0 0; color: var(--color-text); font-size: var(--text-sm); }
.field-title { margin-bottom: var(--space-2); }
.field-text { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.7; }
.total { font-weight: var(--weight-semibold); font-size: var(--text-md); }
.hash, .report__hash { color: var(--color-text-tertiary); font-size: 10px; overflow-wrap: anywhere; }
.current-tag, .part-tag { display: inline-flex; margin-left: var(--space-2); padding: 0 var(--space-2); border: 1px solid var(--color-primary-soft-border); border-radius: var(--radius-xs); background: var(--color-primary-soft); color: var(--color-primary); font-size: 10px; }
.quote-meta { display: flex; flex-direction: column; gap: 2px; color: var(--color-text-tertiary); font-size: 10px; text-align: right; }
.quote-items { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
thead th { padding: var(--space-3) var(--space-5); background: var(--color-surface-sunken); color: var(--color-text-tertiary); font-size: var(--text-xs); text-align: left; white-space: nowrap; }
tbody td { padding: var(--space-3) var(--space-5); border-top: var(--border-default); font-size: var(--text-sm); color: var(--color-text-secondary); }
.num { text-align: right; }
.simple-table { width: 100%; }
.report-list { display: flex; flex-direction: column; }
.report { display: flex; align-items: center; justify-content: space-between; gap: var(--space-4); padding: var(--space-4) var(--space-6); border-bottom: var(--border-default); flex-wrap: wrap; }
.report:last-child { border-bottom: none; }
.report__main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.report__actions { display: flex; gap: var(--space-2); }
.report-body { display: flex; flex-direction: column; gap: var(--space-4); }
.report-frame-wrap { display: flex; flex-direction: column; gap: var(--space-2); }
.report-frame__title { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.report-note { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.report-frame { width: 100%; height: 60vh; border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface); }
.report-frame:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; }
@media (max-width: 1100px) { .detail-grid { grid-template-columns: 1fr; } }
</style>
