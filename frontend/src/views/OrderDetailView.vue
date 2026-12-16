<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import { orderApi, reportApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { ActionCapability, OrderDetail, QuoteVersion, ReportRefView, TimelineItem } from "@/api/types";
import { actionMeta, stageTabs, statusMeta, type ActionMeta } from "@/utils/orderStatus";
import { formatDate, formatDateTime, formatMoney, qcResultLabel, quoteStatusLabel, quoteVersionStatusLabel, reportStatusLabel, warrantyLabel } from "@/utils/format";
import { newIdempotencyKey, newRequestId } from "@/utils/ids";
import { deviceKindLabel, type DeviceKind } from "@/utils/deviceKind";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppDrawer from "@/components/ui/AppDrawer.vue";
import AppModal from "@/components/ui/AppModal.vue";
import FormField from "@/components/ui/FormField.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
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
import Device3DPanel from "@/components/domain/Device3DPanel.vue";
import DeviceKindField from "@/components/domain/DeviceKindField.vue";
import DiagnosisComposer from "@/components/domain/DiagnosisComposer.vue";
import WarrantyWorkspace from "@/components/domain/WarrantyWorkspace.vue";
import { assistantApi, type AssistantAdoption } from "@/api/assistant";

/**
 * 工单工作台（`ROUND-2` / 五）。
 *
 * <p><b>这一页要解决的核心问题</b>：原来 13 个动作平铺在标题区，用户要先读懂
 * 「这个状态允许哪些动作」才知道点哪个；现在由服务端下发 {@link ActionCapability} 计划，
 * 页面只渲染**一个主操作** + 「更多操作」，其余动作连同"为什么现在不能点"一起收进菜单。
 *
 * <p><b>不做无意义跳转</b>：所有写操作（诊断 / 报价 / 配件 / 质检 / 交付 / 售后）都在本页完成，
 * 成功后就地刷新，不打开新的完整页面，也不把用户弹回列表。
 *
 * <p><b>AI 助手是侧栏而不是独立页</b>：任何分区下都能展开，切换分区不会丢掉对话。
 */
const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const ui = useUiStore();

const orderId = computed(() => Number(route.params.id));
const loading = ref(true);
const error = ref<string | null>(null);
const detail = ref<OrderDetail | null>(null);
const timeline = ref<TimelineItem[]>([]);
const quotes = ref<QuoteVersion[]>([]);

/** 八个业务分区（顺序即维修推进顺序，不是功能清单）。 */
type TabKey =
  | "overview"
  | "work"
  | "device"
  | "quote"
  | "quality"
  | "timeline"
  | "attachments"
  | "aftersales";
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
const moreOpen = ref(false);
const assistantOpen = ref(false);

const capability = computed(() => detail.value?.capability ?? null);
const canUpload = computed(() => auth.hasPerm("attachment:upload"));
const signatureAttachments = computed(() =>
  (detail.value?.attachments ?? []).filter((item) => item.bizType === 3)
);

/** 主操作（服务端指定；不可执行时为 null）。 */
const primaryAction = computed<ActionCapability | null>(() => {
  const plan = capability.value;
  if (!plan || !plan.primaryAction) {
    return null;
  }
  return plan.actions.find((item) => item.code === plan.primaryAction && item.enabled) ?? null;
});

const deliveryPreparation = computed(() => {
  const action = capability.value?.actions.find((item) => item.code === "DELIVER");
  if (action?.allowed && action.permitted && !action.enabled &&
      (canUpload.value || signatureAttachments.value.length > 0)) {
    return action;
  }
  return null;
});

/** 有权限的其余动作收进「更多操作」，保留业务条件提示。 */
const secondaryActions = computed<ActionCapability[]>(() =>
  (capability.value?.actions ?? []).filter((item) =>
    item.permitted && item.code !== (primaryAction.value ?? deliveryPreparation.value)?.code
  )
);

const blockedCount = computed(() => secondaryActions.value.filter((item) => !item.enabled).length);

/** 「还没有报价」时该去哪儿：不能再写死"去报价与配件"，那个分区在检测完成前根本不存在。 */
const quoteEmptyHint = computed(() => {
  const code = detail.value?.statusCode ?? 0;
  if (code === 10 || code === 20) return "先完成检测并提交诊断结论，之后才会进入报价环节。";
  if (code === 70 || code === 80) return "这张工单没有产生报价。";
  return "在「报价与配件」中生成报价并发送给客户确认。";
});

const canReadKnowledge = computed(() => auth.hasPerm("kb:read"));
const canAssist = computed(() => auth.hasPerm("assistant:use"));
const canDiagnose = computed(() => auth.hasPerm("diagnosis:write")
  && [10, 20, 30, 40].includes(detail.value?.statusCode ?? 0));
const reviewComment = ref("");
const reviewing = ref(false);
const reviewNotice = ref("");
const mayReview = computed(() => detail.value?.canReviewNoFault && auth.hasPerm("order:exception_close"));
watch(orderId, () => { reviewComment.value = ""; reviewNotice.value = ""; diagnosisSeed.value = null; });

async function reviewNoFault(decision: "APPROVED" | "REJECTED") {
  if (!mayReview.value || reviewing.value || !reviewComment.value.trim()) return;
  const id = orderId.value;
  reviewing.value = true;
  try {
    await orderApi.reviewNoFault(id, decision, reviewComment.value.trim());
    if (id !== orderId.value) return;
    reviewComment.value = "";
    reviewNotice.value = decision === "APPROVED" ? "主管已批准，可按未发现故障结案。" : "已驳回，请通知技师复查。";
    await refreshDetail();
  } catch (ex) {
    ui.pushToast("danger", "结案审批", errorMessage(ex, { operation: "提交审批意见", write: true }));
  } finally {
    reviewing.value = false;
  }
}
const canReadWarranty = computed(() => auth.isStaff && auth.hasPerm("order:read"));
const canDecideWarranty = computed(() => auth.hasPerm("order:waiver"));
const warrantyBlocksDiagnosis = computed(() => detail.value?.statusCode === 20 && detail.value.warrantyStatus === 0);

async function openWarranty(): Promise<void> {
  tab.value = "work";
  await nextTick();
  document.getElementById("warranty-work")?.focus();
}
const canQuoteCreate = computed(() => auth.hasPerm("quote:create"));
const canQuoteSend = computed(() => auth.hasPerm("quote:send"));
const canQuoteConfirm = computed(() => auth.hasPerm("quote:confirm"));
const canInspect = computed(() => auth.hasPerm("qc:inspect"));
const canQcReturn = computed(() => auth.hasPerm("qc:return"));
const canReadDevice = computed(() => auth.hasPerm("device:read"));
const canReadParts = computed(() => auth.hasPerm("part:read"));
const canReadReport = computed(() => auth.hasPerm("report:read"));
const canIssueReport = computed(() => auth.hasPerm("report:issue"));
const canPartIssue = computed(() => auth.hasPerm("part:issue"));
const canPartConsume = computed(() => auth.hasPerm("part:consume"));
const canPartReturn = computed(() => auth.hasPerm("part:return"));
const canManageParts = computed(() => canReadParts.value && (
  canPartIssue.value || canPartConsume.value || canPartReturn.value
));
const canCaseRead = computed(() => auth.hasPerm("after_sales:read"));
const canCaseCreate = computed(() => auth.hasPerm("after_sales:create"));
const canCaseHandle = computed(() => auth.hasPerm("after_sales:handle"));
const canRefund = computed(() => auth.hasPerm("finance:refund"));
const isTerminal = computed(() => detail.value?.statusCode === 70 || detail.value?.statusCode === 80);

/** 设备结构 → 诊断草稿 / 助手的交接状态（nonce 保证重复点击也能再次触发）。 */
const diagnosisSeed = ref<{ text: string; nonce: number } | null>(null);
const assistantSeed = ref<{ text: string; nonce: number } | null>(null);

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
    adoptions.value = [];
  } finally {
    adoptionsLoading.value = false;
  }
}

function onDeviceDraft(payload: { source: string; text: string; componentIds: string[] }): void {
  if (!canDiagnose.value) return;
  diagnosisSeed.value = { text: payload.text, nonce: Date.now() };
  tab.value = "work";
  void loadAdoptions();
}

function onDeviceAssist(question: string): void {
  assistantSeed.value = { text: question, nonce: Date.now() };
  assistantOpen.value = true;
}

function onDiagnosisSubmitted(): void {
  diagnosisSeed.value = null;
  void loadAdoptions();
  void refreshDetail();
}

/** 本单已标记的故障部件 id（3D 面板据此高亮与打标）。 */
const faultPartIds = computed(() => (detail.value?.faultParts ?? [])
  .filter((item) => item.deviceKind === detail.value?.device.deviceKind).map((item) => item.partId));
const structureKind = computed(() => detail.value?.device.deviceKind ?? detail.value?.device.structureKind);
const canEditDevice = computed(() => !!detail.value && [10, 20].includes(detail.value.statusCode)
  && auth.hasPerm("order:update") && auth.hasPerm("device:write"));
const deviceEditOpen = ref(false);
const editModel = ref("");
const editKind = ref<DeviceKind | "">("");
const editVersion = ref(0);
const editValid = ref(false);
const editSaving = ref(false);
const editError = ref<string | null>(null);

function openDeviceEdit(): void {
  if (!detail.value) return;
  editModel.value = detail.value.device.model;
  editKind.value = detail.value.device.deviceKind ?? "";
  editVersion.value = detail.value.version;
  editError.value = null;
  deviceEditOpen.value = true;
}

async function saveDeviceEdit(): Promise<void> {
  if (!detail.value || !editKind.value || !editValid.value || !editModel.value.trim() || editSaving.value) return;
  editSaving.value = true;
  editError.value = null;
  try {
    await orderApi.updateDevice(detail.value.orderId, { expectedVersion: editVersion.value,
      device: { model: editModel.value.trim(), deviceKind: editKind.value }, requestId: newRequestId() }, newIdempotencyKey());
    deviceEditOpen.value = false;
    await refreshDetail();
  } catch (caught) {
    editError.value = errorMessage(caught, { operation: "保存设备资料", write: true });
  } finally {
    editSaving.value = false;
  }
}

/**
 * 标记 / 取消标记故障部件。
 *
 * <p>写操作由服务端判定权限与幂等；这里只负责调用与就地刷新，
 * 不弹新页面、不跳转——技师正在拆解视图里，跳走等于让他重新找回位置。
 */
async function onToggleFaultPart(payload: { partId: string; partName: string; deviceKind: string }): Promise<void> {
  if (!detail.value) {
    return;
  }
  const already = faultPartIds.value.includes(payload.partId);
  try {
    if (already) {
      await orderApi.unmarkFaultPart(orderId.value, payload.partId);
      ui.pushToast("info", "已取消故障标记", payload.partName);
    } else {
      await orderApi.markFaultPart(orderId.value, {
        partId: payload.partId,
        partName: payload.partName,
        deviceKind: payload.deviceKind
      });
      ui.pushToast("success", "已记录故障部件", `${payload.partName} · 诊断与质检都能看到这条记录`);
    }
    await refreshDetail();
  } catch (ex) {
    ui.pushToast("danger", "故障部件", errorMessage(ex, { operation: "更新故障部件", write: true }));
  }
}

/**
 * 售后列表有单独的查询权限。各分区内的写操作仍使用各自的权限。
 */
const tabs = computed(() => {
  const all: { key: TabKey; label: string }[] = [
    { key: "overview", label: "概览" },
    { key: "work", label: "诊断与维修" },
    { key: "device", label: "设备结构" },
    { key: "quote", label: "报价与配件" },
    { key: "quality", label: "质检与交付" },
    { key: "timeline", label: "时间线" },
    { key: "attachments", label: "附件" },
    { key: "aftersales", label: "售后" }
  ];
  const code = detail.value?.statusCode;
  const allowed = stageTabs(code);
  return all.filter(({ key }) => (allowed?.includes(key) ?? true)
    && (key !== "device" || canReadDevice.value)
    && (key !== "aftersales" || canCaseRead.value));
});

// 阶段推进后原分区可能已不适用（例如报价确认后"诊断与维修"消失）：自动回到第一个可用分区，
// 而不是把用户留在一个已经不该存在的面板上。
watch(
  () => tabs.value.map((item) => item.key).join(","),
  () => {
    if (!tabs.value.some((item) => item.key === tab.value)) {
      tab.value = tabs.value[0]?.key ?? "overview";
    }
  }
);

const evidenceAttachments = computed(() =>
  (detail.value?.attachments ?? []).filter((item) => item.bizType === 1)
);
const revisionEvidence = computed(() => {
  const revisionId = detail.value?.currentDiagnosis?.revisionId;
  if (!revisionId) {
    return [];
  }
  return evidenceAttachments.value.filter((item) => item.bizId === revisionId);
});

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

/**
 * 打开一个动作。
 *
 * <p>交付 / NFF 用专用弹窗：它们的载荷只能从服务端数据里选（签名件、审批 id），
 * 手填等于伪造凭据。其余动作走统一抽屉，表单字段仍来自 `ACTION_META`。
 */
function openAction(item: ActionCapability): void {
  moreOpen.value = false;
  if (!item.enabled) {
    return;
  }
  const meta = actionMeta(item.code);
  if (!meta) {
    return;
  }
  if (meta.dialog === "deliver") {
    deliverOpen.value = true;
    return;
  }
  if (meta.dialog === "nff") {
    nffOpen.value = true;
    return;
  }
  selectedAction.value = {
    ...meta,
    label: item.label,
    hint: { success: item.successHint, risk: item.riskHint, role: item.roleHint }
  };
  actionOpen.value = true;
}

async function fetchAll(): Promise<void> {
  const requestedOrderId = orderId.value;
  const [detailData, timelinePage, quotePage] = await Promise.all([
    orderApi.detail(requestedOrderId),
    orderApi.timeline(requestedOrderId, { current: 1, size: 100 }),
    orderApi.quotes(requestedOrderId, { current: 1, size: 20 })
  ]);
  if (orderId.value !== requestedOrderId) return;
  detail.value = detailData;
  timeline.value = timelinePage.records;
  quotes.value = quotePage.records;
}

async function load(): Promise<void> {
  const requestedOrderId = orderId.value;
  loading.value = true;
  error.value = null;
  detail.value = null;
  try {
    await fetchAll();
  } catch (ex) {
    if (orderId.value !== requestedOrderId) return;
    if (ex instanceof ForbiddenError) {
      await router.replace({ name: "orders" });
    } else {
      error.value = errorMessage(ex, { operation: "查看工单详情" });
    }
  } finally {
    if (orderId.value === requestedOrderId) loading.value = false;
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
    const [html, detailData] = await Promise.allSettled([
      reportApi.content(report.reportVersionId),
      reportApi.detail(report.reportVersionId)
    ]);
    if (html.status === "fulfilled") {
      reportHtml.value = html.value;
    } else {
      throw html.reason;
    }
    if (detailData.status === "fulfilled") {
      reportSnapshot.value = detailData.value.snapshot;
    }
  } catch (ex) {
    reportError.value = errorMessage(ex, { operation: "查看维修报告" });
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
    await refreshDetail();
    if (selectedReport.value) {
      await openReport(selectedReport.value);
    }
  } catch (ex) {
    ui.pushToast("danger", "维修报告", errorMessage(ex, { operation: "签发维修报告", write: true }));
  } finally {
    issuing.value = false;
  }
}

function onActionSubmitted(): void {
  actionOpen.value = false;
  void refreshDetail();
}

function onDialogSubmitted(): void {
  deliverOpen.value = false;
  nffOpen.value = false;
  void refreshDetail();
}

/**
 * 写操作后的刷新：**不动全局 loading**。
 *
 * <p>若走 `load()` 会把整页切成骨架屏，各写操作面板随之卸载 —— 用户刚看到"已预留/已保存"的提示
 * 会瞬间消失，表单里填了一半的内容也会丢。刷新失败也不覆盖整页错误态。
 */
async function refreshDetail(): Promise<void> {
  const requestedOrderId = orderId.value;
  try {
    await fetchAll();
  } catch (ex) {
    if (ex instanceof ForbiddenError && orderId.value === requestedOrderId) {
      detail.value = null;
      await router.replace({ name: "orders" });
    }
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

/** 动作项的可读状态（用于「更多操作」菜单里的灰项说明）。 */
function actionReason(item: ActionCapability): string | null {
  if (item.enabled) {
    return item.riskHint;
  }
  return item.blockers[0] ?? "当前阶段不可用";
}

onMounted(async () => {
  await load();
  void loadAdoptions();
});
watch(orderId, () => void load());
</script>

<template>
  <div class="page page-stack workspace">
    <div class="workspace__crumb">
      <RouterLink to="/orders" class="back-link">← 维修工单</RouterLink>
    </div>

    <LoadingState v-if="loading" variant="detail" :rows="8" />
    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <template v-else-if="detail">
      <!-- 标题区：只放"我是谁、现在什么状态、下一步做什么" -->
      <header class="card workspace__head">
        <div class="head__main">
          <p class="head__no mono">{{ detail.orderNo }}</p>
          <h1 class="head__title">{{ detail.device.brand }} {{ detail.device.model }}</h1>
          <p class="head__meta">
            {{ detail.customer.name }} · {{ detail.customer.phoneMasked }} ·
            保修 {{ warrantyLabel(detail.warrantyStatus).label }}
            <template v-if="detail.nff === 1"> · 未发现故障</template>
          </p>
        </div>
        <div class="head__status">
          <StatusBadge :label="statusMeta(detail.statusCode).label" :tone="statusMeta(detail.statusCode).tone" />
          <span v-if="capability" class="head__stage">{{ capability.stageLabel }}</span>
        </div>
        <div class="head__actions">
          <AppButton
            v-if="primaryAction"
            :variant="primaryAction.prominence === 'EXCEPTION' ? 'danger' : 'primary'"
            icon="play"
            @click="openAction(primaryAction)"
          >
{{ primaryAction.label }}
</AppButton>
          <AppButton v-else-if="deliveryPreparation" variant="primary" icon="play" @click="deliverOpen = true">
            {{ deliveryPreparation.label }}
          </AppButton>
          <div v-if="secondaryActions.length" class="more">
            <button
              type="button"
              class="more__trigger"
              :aria-expanded="moreOpen"
              aria-haspopup="menu"
              @click="moreOpen = !moreOpen"
            >
              更多操作
              <span v-if="blockedCount" class="more__badge" :title="`${blockedCount} 项当前不可用`">{{ blockedCount }}</span>
              <span class="more__caret" aria-hidden="true">▾</span>
            </button>
            <div v-if="moreOpen" class="more__menu" role="menu">
              <button
                v-for="item in secondaryActions"
                :key="item.code"
                type="button"
                role="menuitem"
                class="more__item"
                :class="{ 'more__item--off': !item.enabled, 'more__item--danger': item.prominence === 'EXCEPTION' }"
                :disabled="!item.enabled"
                @click="openAction(item)"
              >
                <span class="more__label">{{ item.label }}</span>
                <span v-if="actionReason(item)" class="more__reason">{{ actionReason(item) }}</span>
              </button>
              <p v-if="!secondaryActions.length" class="more__empty">当前阶段没有其它可用操作</p>
            </div>
          </div>
          <AppButton variant="secondary" icon="refresh" @click="refreshDetail">刷新</AppButton>
          <AppButton
            v-if="canAssist || canReadKnowledge"
            :variant="assistantOpen ? 'primary' : 'secondary'"
            icon="sparkles"
            @click="assistantOpen = !assistantOpen"
          >
助手
</AppButton>
        </div>
      </header>

      <!-- 阶段条：进度 + 一句话"现在该干什么" -->
      <section class="card stage" aria-label="工单进度">
        <OrderStatusStepper :current="detail.statusCode" />
        <p class="stage__hint">{{ capability?.stageHint ?? statusMeta(detail.statusCode).help }}</p>
        <p v-if="isTerminal && canCaseRead" class="stage__done">
          {{ canCaseCreate ? '可在「售后」登记和查看售后事件。' : '可在「售后」查看相关事件。' }}
        </p>
        <div v-if="warrantyBlocksDiagnosis && canReadWarranty" class="stage__blocked">
          <AppButton variant="secondary" @click="openWarranty">
            {{ canDecideWarranty ? "处理待裁决保修" : "查看保修前置" }}
          </AppButton>
        </div>
        <p v-if="detail.blockedReason" class="stage__blocked">
          阻塞：{{ detail.blockedReason }}<template v-if="detail.blockedSince">（自 {{ formatDateTime(detail.blockedSince) }}）</template>
        </p>
      </section>

      <div class="workspace__body" :class="{ 'workspace__body--split': assistantOpen }">
        <div class="workspace__content">
          <nav class="tabs" role="tablist" aria-label="工单分区">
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
          </nav>

          <!-- 概览 -->
          <section v-if="tab === 'overview'" id="panel-overview" role="tabpanel" aria-labelledby="tab-overview" class="overview">
            <div class="overview__column">
              <section class="card">
                <div class="card-header"><h2 class="card-title">故障与诊断</h2></div>
                <div class="card-body stack">
                  <div>
                    <h3 class="field-title">客户描述</h3>
                    <p class="field-text">{{ detail.faultDesc }}</p>
                  </div>
                  <div v-if="detail.currentDiagnosis">
                    <h3 class="field-title">检测结论（第 {{ detail.currentDiagnosis.revisionNo }} 版）</h3>
                    <dl class="defs">
                      <div><dt>故障类型</dt><dd>{{ detail.currentDiagnosis.faultType }}</dd></div>
                      <div><dt>需质检</dt><dd>{{ detail.currentDiagnosis.qcRequired === 1 ? "是" : "否" }}</dd></div>
                      <div v-if="detail.currentDiagnosis.symptom" class="defs__wide"><dt>故障现象</dt><dd class="prewrap">{{ detail.currentDiagnosis.symptom }}</dd></div>
                      <div class="defs__wide"><dt>结论</dt><dd>{{ detail.currentDiagnosis.result === 'NFF' ? '未发现故障' : detail.currentDiagnosis.result === 'REPAIRABLE' ? '可维修' : detail.currentDiagnosis.result }}</dd></div>
                      <div class="defs__wide"><dt>建议处置</dt><dd>{{ detail.currentDiagnosis.suggestedAction }}</dd></div>
                    </dl>
                  </div>
                  <EmptyState
                    v-else
                    icon="wrench"
                    title="尚未提交诊断"
                  />
                </div>
              </section>

              <section class="card">
                <div class="card-header"><h2 class="card-title">客户与设备</h2></div>
                <div class="card-body">
                  <dl class="defs">
                    <div><dt>客户</dt><dd>{{ detail.customer.name }}（{{ detail.customer.type === 2 ? "企业" : "个人" }}）</dd></div>
                    <div><dt>联系电话</dt><dd class="mono">{{ detail.customer.phoneMasked }}</dd></div>
                    <div><dt>设备</dt><dd>{{ detail.device.brand }} {{ detail.device.model }} · {{ deviceKindLabel(detail.device.deviceKind) }}</dd></div>
                    <div><dt>序列号</dt><dd class="mono">{{ detail.device.sn }}</dd></div>
                    <div><dt>购买日期</dt><dd>{{ formatDate(detail.device.purchaseDate) }}</dd></div>
                    <div><dt>出厂质保</dt><dd>{{ detail.device.warrantyMonths ?? "—" }} 个月</dd></div>
                  </dl>
                </div>
              </section>
            </div>
            <div class="overview__column">
              <section class="card">
                <div class="card-header">
                  <h2 class="card-title">费用</h2>
                  <span class="card-subtitle">{{ quoteStatusLabel(detail.quoteStatusCode) }}</span>
                </div>
                <div v-if="detail.currentQuoteSummary" class="card-body">
                  <dl class="defs">
                    <div><dt>报价版本</dt><dd>V{{ detail.currentQuoteSummary.versionNo }}</dd></div>
                    <div><dt>应付总额</dt><dd class="mono total">{{ formatMoney(detail.currentQuoteSummary.amountGross) }}</dd></div>
                    <div><dt>应收</dt><dd class="mono">{{ formatMoney(detail.receivableAmount) }}</dd></div>
                    <div v-if="detail.paidAmount"><dt>实收</dt><dd class="mono">{{ formatMoney(detail.paidAmount) }}</dd></div>
                    <div><dt>确认时间</dt><dd>{{ formatDateTime(detail.currentQuoteSummary.confirmedAt) }}</dd></div>
                  </dl>
                </div>
                <div v-else class="card-body">
                  <EmptyState icon="file" title="尚未生成报价" :description="quoteEmptyHint" />
                </div>
              </section>

              <section v-if="mayReview" class="card">
                <div class="card-header"><h2 class="card-title">未发现故障 · 结案审批</h2></div>
                <div class="card-body stack">
                  <label for="review-comment">审批意见</label>
                  <textarea id="review-comment" v-model="reviewComment" class="input" maxlength="200" :disabled="reviewing" />
                  <div class="actions">
                    <AppButton variant="primary" :disabled="reviewing || !reviewComment.trim()" @click="reviewNoFault('APPROVED')">同意结案</AppButton>
                    <AppButton variant="secondary" :disabled="reviewing || !reviewComment.trim()" @click="reviewNoFault('REJECTED')">驳回申请</AppButton>
                  </div>
                </div>
              </section>
              <p v-if="reviewNotice" role="status">{{ reviewNotice }}</p>
              <WarrantyWorkspace
                :key="detail.orderId" :order="detail" :can-read="canReadWarranty" :can-decide="canDecideWarranty" :can-upload="canUpload"
                section="overview" @refresh="refreshDetail"
              />
            </div>
          </section>

          <!-- 诊断与维修 -->
          <section v-else-if="tab === 'work'" id="panel-work" role="tabpanel" aria-labelledby="tab-work" class="stack">
            <WarrantyWorkspace
              v-if="detail.statusCode === 20 || detail.statusCode === 30"
              :key="detail.orderId" :order="detail" :can-read="canReadWarranty" :can-decide="canDecideWarranty" :can-upload="canUpload"
              section="work" @refresh="refreshDetail"
            />
            <section class="card work-head">
              <div class="work-head__text">
                <h2 class="card-title">维修任务</h2>
              </div>
              <div class="work-head__facts">
                <span>检测版本 <strong>{{ detail.currentDiagnosis ? `#${detail.currentDiagnosis.revisionNo}` : "—" }}</strong></span>
                <span>报价 <strong>{{ quotes.length }}</strong> 版</span>
                <span>证据 <strong>{{ revisionEvidence.length }}</strong> 张</span>
              </div>
            </section>
            <DiagnosisComposer v-if="canDiagnose" :key="orderId"
              :order-id="orderId"
              :version="detail.version"
              :status-code="detail.statusCode"
              :current="detail.currentDiagnosis"
              :attachments="evidenceAttachments.filter((item) => item.bizId === orderId && (item.uploadedBy === auth.user?.username || item.uploadedBy === `STAFF:${auth.user?.id}`))"
              :adoptions="adoptions"
              :adoptions-loading="adoptionsLoading"
              :can-write="canDiagnose"
              :seed="diagnosisSeed"
              @submitted="onDiagnosisSubmitted"
              @refresh="refreshDetail"
            />
            <DeviceRepairPanel v-if="canReadDevice"
              :order-id="orderId"
              :device="detail.device"
              :can-read="canReadKnowledge"
              :can-assist="canAssist"
              :can-diagnose="canDiagnose"
              @draft="onDeviceDraft"
              @assist="onDeviceAssist"
            />
          </section>

          <!-- 设备结构 -->
          <section v-else-if="tab === 'device' && canReadDevice" id="panel-device" role="tabpanel" aria-labelledby="tab-device" class="stack">
            <div v-if="canEditDevice">
              <AppButton variant="secondary" size="sm" @click="openDeviceEdit">修改设备型号与类型</AppButton>
            </div>
            <AppModal :open="deviceEditOpen" title="修改设备型号与类型" @close="!editSaving && (deviceEditOpen = false)">
              <form id="device-edit-form" class="stack" @submit.prevent="saveDeviceEdit">
                <FormField label="型号" for-id="edit-device-model" required>
                  <input id="edit-device-model" v-model="editModel" class="control" maxlength="64" required />
                </FormField>
                <DeviceKindField id="edit-device-kind" v-model="editKind" :brand="detail.device.brand"
                  :model="editModel" :enabled="deviceEditOpen" @valid="editValid = $event" />
                <p v-if="editError" class="text-danger" role="alert">{{ editError }}</p>
              </form>
              <template #footer>
                <AppButton variant="primary" type="submit" form="device-edit-form" :loading="editSaving" :disabled="!editValid || !editModel.trim()">保存设备资料</AppButton>
              </template>
            </AppModal>
            <Device3DPanel
              v-if="structureKind"
              :brand="detail.device.brand"
              :model="detail.device.model"
              :device-kind="structureKind"
              :catalog-preview="!detail.device.deviceKind"
              :order-id="detail.device.deviceKind ? orderId : null"
              :order-status="detail.statusCode"
              :diagnosis-result="detail.currentDiagnosis?.symptom ?? null"
              :fault-parts="faultPartIds"
              @draft="onDeviceDraft"
              @assist="onDeviceAssist"
              @toggle-fault-part="onToggleFaultPart"
            />
            <EmptyState v-else title="设备类型待确认" :description="canEditDevice
              ? '请核对并保存设备型号与类型。'
              : '请联系工单负责人核对设备类型，确认后即可查看结构。'" />
          </section>

          <!-- 报价与配件 -->
          <section v-else-if="tab === 'quote'" id="panel-quote" role="tabpanel" aria-labelledby="tab-quote" class="stack">
            <QuoteComposer
              v-if="canQuoteCreate || canQuoteSend || canQuoteConfirm"
              :order-id="orderId"
              :order-version="detail.version"
              :quote-status-code="detail.quoteStatusCode"
              :allowed-actions="detail.allowedActions"
              :quotes="quotes"
              :can-draft="canQuoteCreate"
              :can-read-parts="canReadParts"
              :can-send="canQuoteSend"
              :can-confirm-customer="canQuoteConfirm"
              @refresh="refreshDetail"
              @confirmed="refreshDetail"
            />
            <article v-for="quote in quotes" :key="quote.versionId" class="card">
              <div class="card-header">
                <div>
                  <h2 class="card-title">报价 V{{ quote.versionNo }} <span v-if="quote.isCurrent" class="current-tag">当前</span></h2>
                  <p class="card-subtitle">{{ quoteVersionStatusLabel(quote.status) }} · 应付 <strong class="mono">{{ formatMoney(quote.amountGross) }}</strong></p>
                </div>
                <div class="quote-meta">
                  <span>发送 {{ formatDateTime(quote.sentAt) }}</span>
                  <span v-if="quote.confirmedAt">确认 {{ formatDateTime(quote.confirmedAt) }}</span>
                  <span v-if="quote.voidReason">作废：{{ voidReasonLabel(quote.voidReason) }}</span>
                </div>
              </div>
              <div class="quote-items">
                <table>
                  <caption class="visually-hidden">报价 V{{ quote.versionNo }} 明细</caption>
                  <thead>
                    <tr><th scope="col">名称</th><th scope="col">单位</th><th scope="col" class="num">单价</th><th scope="col" class="num">数量</th><th scope="col" class="num">金额</th></tr>
                  </thead>
                  <tbody>
                    <tr v-for="item in quote.items" :key="item.lineNo">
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
            <EmptyState
              v-if="quotes.length === 0"
              icon="file"
              title="还没有报价版本"
              description="检测结论提交后生成报价；未发现故障的工单无需报价。"
            />
            <PartLedgerPanel
              v-if="canManageParts"
              :order-id="orderId"
              :order-version="detail.version"
              :can-reserve="canPartIssue"
              :can-consume="canPartConsume"
              :can-return="canPartReturn"
              @refresh="refreshDetail"
            />
          </section>

          <!-- 质检与交付 -->
          <section v-else-if="tab === 'quality'" id="panel-quality" role="tabpanel" aria-labelledby="tab-quality" class="stack">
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
                <h2 class="card-title">质检记录</h2>
                <span class="card-subtitle">{{ detail.qcRounds.length }} 轮</span>
              </div>
              <div v-if="detail.qcRounds.length === 0" class="card-body">
                <EmptyState icon="info" title="还没有质检记录" description="维修完成后提交质检；未发现故障的工单直接进入交付。" />
              </div>
              <div v-else class="card-body">
                <table class="simple-table">
                  <thead><tr><th scope="col">轮次</th><th scope="col">结论</th><th scope="col">质检员</th><th scope="col">时间</th></tr></thead>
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
            <section v-if="canReadReport || canIssueReport" class="card">
              <div class="card-header">
                <h2 class="card-title">维修报告</h2>
                <span class="card-subtitle">签发后内容冻结</span>
              </div>
              <div v-if="detail.reports.length === 0" class="card-body">
                <EmptyState icon="file" title="还没有报告" description="交付时自动生成报告草稿。" />
              </div>
              <ul v-else class="report-list">
                <li v-for="report in detail.reports" :key="report.reportVersionId" class="report">
                  <div class="report__main">
                    <strong class="mono">{{ report.reportNo }}</strong>
                    <span class="text-xs muted">V{{ report.versionNo }} · {{ reportStatusLabel(report.status) }}</span>
                  </div>
                  <div class="report__actions">
                    <AppButton v-if="canReadReport" variant="secondary" size="sm" icon="file" @click="openReport(report)">查看</AppButton>
                    <AppButton
                      v-if="canIssueReport && report.status === 1"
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

          <!-- 时间线 -->
          <section v-else-if="tab === 'timeline'" id="panel-timeline" role="tabpanel" aria-labelledby="tab-timeline" class="card">
            <div class="card-header">
              <h2 class="card-title">操作时间线</h2>
              <span class="muted text-xs">{{ timeline.length }} 条</span>
            </div>
            <div class="card-body"><TimelineList :items="timeline" /></div>
          </section>

          <!-- 附件 -->
          <section v-else-if="tab === 'attachments'" id="panel-attachments" role="tabpanel" aria-labelledby="tab-attachments" class="stack">
            <AttachmentPanel
              :biz-type="1"
              :owner-id="orderId"
              :attachments="evidenceAttachments"
              :can-upload="canUpload"
              title="故障证据"
              description="上传拆机照片或检测截图。"
              empty-text="还没有上传故障证据"
              @uploaded="refreshDetail"
            />
            <AttachmentPanel
              :biz-type="3"
              :owner-id="orderId"
              :attachments="signatureAttachments"
              :can-upload="canUpload"
              title="客户签收"
              description="交付时必须选择其中一张作为签收凭证。"
              empty-text="还没有上传签收凭证"
              @uploaded="refreshDetail"
            />
          </section>

          <!-- 售后 -->
          <section v-else-if="tab === 'aftersales'" id="panel-aftersales" role="tabpanel" aria-labelledby="tab-aftersales" class="stack">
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
        </div>

        <!-- AI 助手：可展开侧栏，切换分区不丢对话 -->
        <aside v-if="assistantOpen" class="workspace__assistant" aria-label="智能助手">
          <div class="assistant-head">
            <h2>智能助手</h2>
            <button type="button" class="assistant-close" aria-label="收起助手" @click="assistantOpen = false">×</button>
          </div>
          <RepairAssistantPanel
            :order-id="orderId"
            :can-read="canReadKnowledge"
            :can-assist="canAssist"
            :seed="assistantSeed"
          />
        </aside>
      </div>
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
      :can-upload="canUpload"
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

    <AppDrawer :open="reportOpen" :title="selectedReport ? `${selectedReport.reportNo} · V${selectedReport.versionNo}` : '维修报告'" @close="reportOpen = false">
      <LoadingState v-if="reportLoading" variant="detail" :rows="6" />
      <ErrorState v-else-if="reportError" :message="reportError" :retryable="false" />
      <div v-else class="report-body">
        <ReportSummary v-if="reportSnapshot" :snapshot="reportSnapshot" />
        <p v-else-if="reportSummaryLoading" class="report-note" role="status">正在加载文字版要点…</p>
        <iframe
          class="report-frame"
          title="维修报告（隔离渲染）"
          tabindex="0"
          sandbox=""
          :srcdoc="reportHtml"
        />
      </div>
    </AppDrawer>

    <div v-if="issueConfirmOpen" class="mask" role="presentation" @click.self="issueConfirmOpen = false">
      <div class="confirm" role="dialog" aria-modal="true" aria-labelledby="issue-title">
        <h2 id="issue-title">签发维修报告</h2>
        <p>签发后内容冻结，如需更正只能生成新版本。确定签发吗？</p>
        <div class="confirm__actions">
          <AppButton variant="ghost" @click="issueConfirmOpen = false">取消</AppButton>
          <AppButton :loading="issuing" @click="confirmIssue">确认签发</AppButton>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.workspace { display: flex; flex-direction: column; gap: var(--space-4); }
.workspace__crumb { margin-bottom: calc(var(--space-2) * -1); }
.back-link { color: var(--color-text-tertiary); font-size: var(--text-xs); }

.workspace__head {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  grid-template-areas: "main status" "actions actions";
  gap: var(--space-3) var(--space-5);
  padding: var(--space-5) var(--space-6);
  align-items: start;
}
.head__main { grid-area: main; min-width: 0; }
.head__no { margin: 0; color: var(--color-text-tertiary); font-size: var(--text-xs); letter-spacing: 0.04em; }
.head__title { margin: 2px 0 0; font-size: var(--text-xl); font-weight: var(--weight-semibold); }
.head__meta { margin: var(--space-1) 0 0; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.head__status { grid-area: status; display: flex; align-items: center; gap: var(--space-2); }
.head__stage { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.head__actions {
  grid-area: actions;
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  align-items: center;
  padding-top: var(--space-3);
  border-top: var(--border-default);
}

.more { position: relative; }
.more__trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 12px;
  border: var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-secondary);
  font-size: var(--text-sm);
  cursor: pointer;
}
.more__trigger:hover { color: var(--color-text); }
.more__badge {
  display: inline-flex;
  min-width: 16px;
  justify-content: center;
  padding: 0 4px;
  border-radius: 8px;
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
  font-size: 10px;
}
.more__caret { font-size: 10px; color: var(--color-text-tertiary); }
.more__menu {
  position: absolute;
  right: 0;
  top: calc(100% + 4px);
  z-index: 30;
  min-width: 260px;
  max-width: min(360px, 90vw);
  padding: var(--space-2);
  border: var(--border-default);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  box-shadow: var(--shadow-md, 0 8px 24px rgba(16, 24, 40, 0.12));
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.more__item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 7px 10px;
  border: none;
  border-radius: var(--radius-xs);
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.more__item:hover:not(:disabled) { background: var(--color-surface-sunken); }
.more__item--off { cursor: not-allowed; }
.more__item--off .more__label { color: var(--color-text-tertiary); }
.more__item--danger .more__label { color: var(--color-danger, #d64545); }
.more__label { font-size: var(--text-sm); color: var(--color-text); }
.more__reason { font-size: 10px; color: var(--color-text-tertiary); line-height: 1.5; }
.more__empty { margin: 0; padding: 8px 10px; color: var(--color-text-tertiary); font-size: var(--text-xs); }

.stage { padding: var(--space-4) var(--space-6); }
.stage__hint { margin: var(--space-2) 0 0; color: var(--color-text-secondary); font-size: var(--text-sm); }
.stage__blocked { margin: var(--space-2) 0 0; color: var(--color-warning); font-size: var(--text-xs); }
/* 终态说明：不是"禁用"，而是"结束了，接下来该去哪儿" */
.stage__done {
  margin: var(--space-2) 0 0;
  padding: var(--space-2) var(--space-3);
  border-left: 2px solid var(--color-primary);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: var(--text-xs);
  line-height: 1.6;
}

.workspace__body { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--space-4); align-items: start; }
.workspace__body--split { grid-template-columns: minmax(0, 1fr) minmax(320px, 420px); }
.workspace__content { container: order-content / inline-size; min-width: 0; display: flex; flex-direction: column; gap: var(--space-4); }
.workspace__assistant {
  position: sticky;
  top: var(--space-4);
  max-height: calc(100vh - 120px);
  overflow: auto;
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  padding: var(--space-4);
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.assistant-head { display: flex; align-items: center; justify-content: space-between; }
.assistant-head h2 { margin: 0; font-size: var(--text-sm); font-weight: var(--weight-semibold); }
.assistant-close { border: none; background: none; font-size: 18px; line-height: 1; color: var(--color-text-tertiary); cursor: pointer; }

.tabs { display: flex; gap: var(--space-1); border-bottom: var(--border-default); overflow-x: auto; overflow-y: hidden; scrollbar-width: thin; }
.tabs::-webkit-scrollbar { height: 4px; }
.tabs::-webkit-scrollbar-thumb { background: var(--color-border-strong); border-radius: 2px; }
.tab {
  flex: 0 0 auto;
  white-space: nowrap;
  border: none;
  background: transparent;
  padding: var(--space-3) var(--space-4);
  color: var(--color-text-tertiary);
  font-size: var(--text-sm);
  border-bottom: 2px solid transparent;
  margin-bottom: -1px;
  cursor: pointer;
}
.tab:hover { color: var(--color-text); }
.tab--active { color: var(--color-primary); border-bottom-color: var(--color-primary); font-weight: var(--weight-medium); }

.overview { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); align-items: start; }
.overview__column {
  position: sticky;
  inset-block-start: calc(var(--layout-topbar) + var(--space-4));
  min-width: 0;
  display: grid;
  gap: var(--space-4);
}
.overview dd, .overview .field-text { overflow-wrap: anywhere; }
@container order-content (max-width: 40rem) {
  .overview { grid-template-columns: minmax(0, 1fr); }
  .overview__column { position: static; }
}
.stack { display: flex; flex-direction: column; gap: var(--space-4); }
.defs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); margin: 0; }
.defs__wide { grid-column: 1 / -1; }
.defs dt, .field-title { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.defs dd { margin: var(--space-1) 0 0; color: var(--color-text); font-size: var(--text-sm); }
.field-title { margin-bottom: var(--space-2); }
.field-text { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.7; }
.total { font-weight: var(--weight-semibold); font-size: var(--text-md); }
.current-tag, .part-tag {
  display: inline-flex;
  margin-left: var(--space-2);
  padding: 0 var(--space-2);
  border: 1px solid var(--color-primary-soft-border);
  border-radius: var(--radius-xs);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: 10px;
}
.quote-meta { display: flex; flex-direction: column; gap: 2px; color: var(--color-text-tertiary); font-size: 10px; text-align: right; }
.quote-items { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
thead th { padding: var(--space-3) var(--space-5); background: var(--color-surface-sunken); color: var(--color-text-tertiary); font-size: var(--text-xs); text-align: left; white-space: nowrap; }
tbody td { padding: var(--space-3) var(--space-5); border-top: var(--border-default); font-size: var(--text-sm); color: var(--color-text-secondary); }
.num { text-align: right; }
.simple-table { width: 100%; }
.report-list { display: flex; flex-direction: column; margin: 0; padding: 0; list-style: none; }
.report { display: flex; align-items: center; justify-content: space-between; gap: var(--space-4); padding: var(--space-4) var(--space-6); border-bottom: var(--border-default); flex-wrap: wrap; }
.report:last-child { border-bottom: none; }
.report__main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.report__actions { display: flex; gap: var(--space-2); }
.report-body { display: flex; flex-direction: column; gap: var(--space-4); }
.report-note { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.report-frame { width: 100%; height: 60vh; border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface); }
.work-head { display: flex; align-items: center; justify-content: space-between; gap: var(--space-4); padding: var(--space-4) var(--space-5); flex-wrap: wrap; }
.work-head__facts { display: flex; gap: var(--space-4); color: var(--color-text-tertiary); font-size: var(--text-xs); flex-wrap: wrap; }
.work-head__facts strong { color: var(--color-text); font-weight: var(--weight-semibold); }

.mask { position: fixed; inset: 0; background: rgba(15, 23, 42, 0.42); display: flex; align-items: center; justify-content: center; z-index: 60; padding: var(--space-4); }
.confirm { width: min(420px, 100%); background: var(--color-surface); border-radius: var(--radius-lg); padding: var(--space-5); display: flex; flex-direction: column; gap: var(--space-3); }
.confirm h2 { margin: 0; font-size: var(--text-md); }
.confirm p { margin: 0; color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.7; }
.confirm__actions { display: flex; justify-content: flex-end; gap: var(--space-2); }

@media (max-width: 1180px) {
  .workspace__body--split { grid-template-columns: minmax(0, 1fr); }
  .workspace__assistant { position: static; max-height: none; }
}
@media (max-width: 900px) {
  .workspace__head { grid-template-columns: minmax(0, 1fr); grid-template-areas: "main" "status" "actions"; }
  .head__status { justify-content: flex-start; }
}
</style>
