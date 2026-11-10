<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { RouterLink } from "vue-router";
import { orderApi, partApi } from "@/api/endpoints";
import { errorMessage } from "@/api/errors";
import type { OrderListItem, PartItem, PartStockView } from "@/api/types";
import {
  averageLeadTimeDays,
  countOf,
  inventoryRisk,
  pendingCount,
  riskLevel,
  statusChartData,
  totalOrders,
  type InventoryRisk,
  type StatusCount
} from "@/utils/dashboard";
import { formatDate, formatDateTime, warrantyLabel } from "@/utils/format";
import { statusMeta } from "@/utils/orderStatus";
import { dashboardViewFor, resolveDashboardRole, type RoleViewSpec } from "@/utils/dashboardRole";
import { useAuthStore } from "@/stores/auth";
import { useCountUp } from "@/motion/interactions";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import BarChart from "@/components/ui/BarChart.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatCard from "@/components/ui/StatCard.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 运营总览 / 七角色工作台（`T-P208` / `T-P311` / `T-P631`）。
 *
 * <p>**角色化原则**：页面按“当前账号最高优先级的角色”给出关注队列与快捷入口，
 * 但**数据请求与入口始终按权限码判断**——FIN 没有 `part:read` 时，本页不发配件请求，
 * 也不会显示“配件台账”假入口；后端 `@PreAuthorize` 仍是最终边界。
 *
 * <p>**不改口径**：所有数字仍逐项来自真实接口；列表接口不支持“负责人筛选”，
 * 因此队列写“当前数据范围内”，不写“我的工单”。
 */
const STATUS_CODES = [10, 20, 30, 40, 50, 60, 70, 80];
const QUEUE_SIZE = 3;
const STOCK_SCAN_LIMIT = 60;
const STOCK_CONCURRENCY = 6;

type StatTone = "neutral" | "primary" | "warning" | "danger" | "success" | "info";
interface StatMetric {
  compact: true;
  label: string;
  value: string | number;
  unit?: string;
  hint: string;
  tone: StatTone;
  icon: string;
}

const auth = useAuthStore();
const activeRole = computed(() => resolveDashboardRole(auth.roles));
const roleSpec = computed<RoleViewSpec>(() => dashboardViewFor(auth.roles));

const quickActions = computed(() => {
  const actions: Array<{ to: string; label: string; perms: string[] }> = [
    { to: "/orders", label: "维修工单", perms: ["order:read"] },
    { to: "/parts", label: "配件台账", perms: ["part:read"] },
    { to: "/customers", label: "客户档案", perms: ["customer:read"] },
    { to: "/devices", label: "设备档案", perms: ["device:read"] },
    { to: "/knowledge", label: "知识库", perms: ["kb:read"] },
    { to: "/system", label: "系统管理", perms: ["sys:config:read"] }
  ];
  return actions.filter((action) => auth.hasAnyPerm(action.perms)).slice(0, 4);
});

const canReadParts = computed(() => auth.hasPerm("part:read"));

const loading = ref(true);
const error = ref<string | null>(null);
const stockError = ref<string | null>(null);
const counts = ref<StatusCount[]>([]);
const recent = ref<OrderListItem[]>([]);
const delivered = ref<OrderListItem[]>([]);
const parts = ref<PartItem[]>([]);
const risks = ref<InventoryRisk[]>([]);
const refreshedAt = ref<Date | null>(null);
const scannedParts = ref(0);
const totalParts = ref(0);

const total = computed(() => totalOrders(counts.value));
const pending = computed(() => pendingCount(counts.value));
const diagnosing = computed(() => countOf(counts.value, 20));
const received = computed(() => countOf(counts.value, 10));
const repairing = computed(() => countOf(counts.value, 40));
const waitingQuote = computed(() => countOf(counts.value, 30));
const waitingQc = computed(() => countOf(counts.value, 50));
const ready = computed(() => countOf(counts.value, 60));
const deliveredCount = computed(() => countOf(counts.value, 70));
const leadTime = computed(() => averageLeadTimeDays(delivered.value));
const risky = computed(() => risks.value.filter((risk) => ["danger", "warning"].includes(riskLevel(risk))));
const uninitializedStock = computed(() => risks.value.filter((risk) => !risk.initialized).length);

const queue = ref<Record<number, OrderListItem[]>>({});
const dispatchTotal = computed(() => roleSpec.value.queues.reduce((sum, spec) => sum + countOf(counts.value, spec.code), 0));

/** 首屏数字滚动：只用于叙事区；KPI 数字必须立即可读（数据口径测试要读它）。 */
const heroTotal = useCountUp(total, { duration: 0.95 });

/** 队列中等待最久的一条（仅当前三列样本；不声称全局最久）。 */
const focusOrder = computed<OrderListItem | null>(() => {
  const all = roleSpec.value.queues.flatMap((spec) => queue.value[spec.code] ?? []);
  if (all.length === 0) {
    return null;
  }
  return all.reduce((oldest, item) => {
    const a = oldest.createdAt ? new Date(oldest.createdAt).getTime() : Number.MAX_SAFE_INTEGER;
    const b = item.createdAt ? new Date(item.createdAt).getTime() : Number.MAX_SAFE_INTEGER;
    return b < a ? item : oldest;
  });
});

const focusWait = computed(() => (focusOrder.value ? relativeTime(focusOrder.value.createdAt) : "—"));

const pipeline = computed(() =>
  roleSpec.value.queues.map((spec) => ({
    code: spec.code,
    label: spec.label,
    count: countOf(counts.value, spec.code)
  }))
);

const dispatchFormula = computed(() => {
  if (activeRole.value === "ADMIN" || activeRole.value === "MGR") {
    return [
      `调度口径＝待确认 ${waitingQuote.value} ＋ 待质检 ${waitingQc.value} ＋ 待交付 ${ready.value}；`,
      `「待处理 ${pending.value}」＝诊断中 ${diagnosing.value} ＋ 待确认 ${waitingQuote.value} ＋ 待质检 ${waitingQc.value}。`,
      "两个口径的成员不同，数字不相等是正常的，不是漏算。"
    ];
  }
  return [
    `${roleSpec.value.queues.map((spec) => `${spec.label} ${countOf(counts.value, spec.code)}`).join(" ＋ ")}；`,
    "队列为当前数据范围内的最近样本，不表示个人归属。"
  ];
});

const leadHint = computed(() =>
  deliveredCount.value > 0 ? `基于 ${delivered.value.length} 个已交付样本` : "暂无已交付样本"
);

const kpis = computed<StatMetric[]>(() => {
  const common = { compact: true } as const;
  if (activeRole.value === "ADMIN" || activeRole.value === "MGR") {
    return [
      { ...common, label: "全部工单", value: total.value, hint: "八态合计（逐态 COUNT）", tone: "neutral", icon: "orders" },
      { ...common, label: "待处理", value: pending.value, hint: "诊断中 + 待确认 + 待质检", tone: "warning", icon: "clock" },
      { ...common, label: "维修中", value: repairing.value, hint: "报价已确认，正在维修", tone: "primary", icon: "wrench" },
      { ...common, label: "待交付", value: ready.value, hint: "质检通过或 NFF 结案", tone: "success", icon: "package" },
      { ...common, label: "平均交付时效", value: leadTime.value === null ? "—" : leadTime.value, unit: leadTime.value === null ? "" : "天", hint: leadHint.value, tone: "info", icon: "activity" },
      { ...common, label: "库存告警", value: canReadParts.value ? risky.value.length : 0, hint: canReadParts.value ? "可用量 ≤ 3 或已缺货" : "无配件查看权限", tone: canReadParts.value && risky.value.length > 0 ? "danger" : "success", icon: "box" }
    ];
  }
  if (activeRole.value === "CS") {
    return [
      { ...common, label: "全部工单", value: total.value, hint: "当前数据范围内", tone: "neutral", icon: "orders" },
      { ...common, label: "待受理", value: received.value, hint: "刚报修，尚未分派", tone: "primary", icon: "plus" },
      { ...common, label: "待客户确认", value: waitingQuote.value, hint: "报价等待客户回复", tone: "warning", icon: "clock" },
      { ...common, label: "待交付", value: ready.value, hint: "可通知客户取机", tone: "success", icon: "package" },
      { ...common, label: "平均交付时效", value: leadTime.value === null ? "—" : leadTime.value, unit: leadTime.value === null ? "" : "天", hint: leadHint.value, tone: "info", icon: "activity" },
      { ...common, label: "库存告警", value: canReadParts.value ? risky.value.length : 0, hint: canReadParts.value ? "可用量 ≤ 3 或已缺货" : "无配件查看权限", tone: canReadParts.value && risky.value.length > 0 ? "danger" : "success", icon: "box" }
    ];
  }
  if (activeRole.value === "TECH") {
    return [
      { ...common, label: "全部工单", value: total.value, hint: "当前数据范围内", tone: "neutral", icon: "orders" },
      { ...common, label: "诊断中", value: diagnosing.value, hint: "等待诊断结论", tone: "info", icon: "search" },
      { ...common, label: "维修中", value: repairing.value, hint: "报价已确认，正在维修", tone: "primary", icon: "wrench" },
      { ...common, label: "待质检", value: waitingQc.value, hint: "维修完成后等待质检", tone: "warning", icon: "check" },
      { ...common, label: "平均交付时效", value: leadTime.value === null ? "—" : leadTime.value, unit: leadTime.value === null ? "" : "天", hint: leadHint.value, tone: "info", icon: "activity" },
      { ...common, label: "库存告警", value: canReadParts.value ? risky.value.length : 0, hint: canReadParts.value ? "可用量 ≤ 3 或已缺货" : "无配件查看权限", tone: canReadParts.value && risky.value.length > 0 ? "danger" : "success", icon: "box" }
    ];
  }
  if (activeRole.value === "QC") {
    return [
      { ...common, label: "全部工单", value: total.value, hint: "当前数据范围内", tone: "neutral", icon: "orders" },
      { ...common, label: "待质检", value: waitingQc.value, hint: "等待质检结论", tone: "primary", icon: "check" },
      { ...common, label: "待交付", value: ready.value, hint: "质检通过后可交付", tone: "info", icon: "package" },
      { ...common, label: "已交付", value: deliveredCount.value, hint: "绝对终态，不可回退", tone: "success", icon: "shield" },
      { ...common, label: "平均交付时效", value: leadTime.value === null ? "—" : leadTime.value, unit: leadTime.value === null ? "" : "天", hint: leadHint.value, tone: "info", icon: "activity" },
      { ...common, label: "库存告警", value: canReadParts.value ? risky.value.length : 0, hint: canReadParts.value ? "可用量 ≤ 3 或已缺货" : "无配件查看权限", tone: canReadParts.value && risky.value.length > 0 ? "danger" : "success", icon: "box" }
    ];
  }
  if (activeRole.value === "WH") {
    return [
      { ...common, label: "已扫描配件", value: scannedParts.value, hint: totalParts.value > scannedParts.value ? `共 ${totalParts.value} 个配件` : "全部配件", tone: "neutral", icon: "box" },
      { ...common, label: "库存告警", value: risky.value.length, hint: "低库存 + 缺货（不含未初始化）", tone: risky.value.length > 0 ? "danger" : "success", icon: "alert" },
      { ...common, label: "未初始化库存", value: uninitializedStock.value, hint: "未录入台账，不能判为缺货", tone: uninitializedStock.value > 0 ? "warning" : "neutral", icon: "info" },
      { ...common, label: "维修中", value: repairing.value, hint: "业务背景，不推断用料", tone: "info", icon: "wrench" },
      { ...common, label: "待质检", value: waitingQc.value, hint: "业务背景", tone: "warning", icon: "check" },
      { ...common, label: "待交付", value: ready.value, hint: "业务背景", tone: "success", icon: "package" }
    ];
  }
  return [
    { ...common, label: "全部工单", value: total.value, hint: "当前数据范围内", tone: "neutral", icon: "orders" },
    { ...common, label: "待客户确认", value: waitingQuote.value, hint: "报价等待客户回复", tone: "warning", icon: "clock" },
    { ...common, label: "待交付", value: ready.value, hint: "交付前应收核对", tone: "info", icon: "package" },
    { ...common, label: "已交付", value: deliveredCount.value, hint: "金额明细在工单详情", tone: "success", icon: "shield" },
    { ...common, label: "平均交付时效", value: leadTime.value === null ? "—" : leadTime.value, unit: leadTime.value === null ? "" : "天", hint: leadHint.value, tone: "info", icon: "activity" },
    { ...common, label: "最近工单", value: recent.value.length, hint: "本页展示最近 6 条", tone: "neutral", icon: "list" }
  ];
});

/**
 * 相对时间（"2 小时前"）：列表里比绝对时间更容易扫。
 *
 * <p>基于服务端下发的 `createdAt` 计算，不引入本地时钟偏差修正——它只用于排序感知，
 * 精确时间在 tooltip 与详情页。
 */
function relativeTime(iso: string | null): string {
  if (!iso) {
    return "—";
  }
  const created = new Date(iso).getTime();
  if (Number.isNaN(created)) {
    return "—";
  }
  const minutes = Math.floor((Date.now() - created) / 60000);
  if (minutes < 1) {
    return "刚刚";
  }
  if (minutes < 60) {
    return `${minutes} 分钟前`;
  }
  const hours = Math.floor(minutes / 60);
  if (hours < 24) {
    return `${hours} 小时前`;
  }
  const days = Math.floor(hours / 24);
  return days < 30 ? `${days} 天前` : formatDate(iso);
}

const chartData = computed(() =>
  statusChartData(counts.value).map((item) => {
    const meta = statusMeta(item.code);
    const tone =
      item.code === 30 ? "warning"
        : item.code === 40 ? "primary"
          : item.code === 60 || item.code === 70 ? "success"
            : item.code === 80 || item.code === 10 ? "neutral" : "info";
    return { label: meta.label, value: item.value, tone };
  })
);

/** 有界并发的 map：避免一次性打出 N 个请求（`R39`/`R46` 的收敛动作之一）。 */
async function mapLimit<T, R>(items: T[], limit: number, fn: (item: T) => Promise<R>): Promise<R[]> {
  const results = new Array<R>(items.length);
  let cursor = 0;
  const workers = Array.from({ length: Math.min(limit, items.length) }, async () => {
    for (;;) {
      const index = cursor++;
      if (index >= items.length) {
        return;
      }
      results[index] = await fn(items[index]);
    }
  });
  await Promise.all(workers);
  return results;
}

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  stockError.value = null;
  try {
    const queueSpecs = roleSpec.value.queues;
    const [countPages, recentPage, deliveredPage, ...queuePages] = await Promise.all([
      Promise.all(STATUS_CODES.map((code) => orderApi.list({ status: [code], size: 1 }))),
      orderApi.list({ size: 6 }),
      orderApi.list({ status: [70], size: 100 }),
      ...queueSpecs.map((spec) => orderApi.list({ status: [spec.code], size: QUEUE_SIZE }))
    ]);

    const queueNext: Record<number, OrderListItem[]> = {};
    queueSpecs.forEach((spec, index) => {
      queueNext[spec.code] = queuePages[index]?.records ?? [];
    });
    queue.value = queueNext;
    counts.value = countPages.map((page, index) => ({ code: STATUS_CODES[index]!, count: page.total }));
    recent.value = recentPage.records;
    delivered.value = deliveredPage.records;
    parts.value = [];
    risks.value = [];
    totalParts.value = 0;
    scannedParts.value = 0;
    refreshedAt.value = new Date();

    // FIN 等无 part:read 的角色：零配件请求，不产生 403，也不显示假库存口径。
    if (canReadParts.value) {
      try {
        const partPage = await partApi.list({ size: 100 });
        parts.value = partPage.records;
        totalParts.value = partPage.total;
        const scanned = partPage.records.slice(0, STOCK_SCAN_LIMIT);
        scannedParts.value = scanned.length;
        const stocks = await mapLimit(scanned, STOCK_CONCURRENCY, (part: PartItem): Promise<PartStockView> =>
          partApi.stock(part.partId)
        );
        risks.value = scanned.map((part, index) => inventoryRisk(part, stocks[index]!));
      } catch (ex) {
        stockError.value = errorMessage(ex);
      }
    }
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <div class="page page-stack dash">
    <!-- 首屏叙事区：深色场景 + 真实调度焦点。不引入任何估算指标。 -->
    <section class="hero scene--ink" aria-label="运营态势">
      <div class="ambient" aria-hidden="true">
        <span class="ambient__orb ambient__orb--jade hero__orb hero__orb--1" />
        <span class="ambient__orb ambient__orb--blue hero__orb hero__orb--2" />
        <span class="ambient__grid" />
      </div>

      <div class="hero__inner">
        <div class="hero__main">
          <PageHeader
            :eyebrow="roleSpec.eyebrow"
            :title="roleSpec.title"
            :description="roleSpec.description"
          >
            <template #actions>
              <span class="refresh-time">{{ refreshedAt ? `更新于 ${refreshedAt.toLocaleTimeString("zh-CN", { hour12: false })}` : "" }}</span>
              <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
            </template>
          </PageHeader>

          <nav class="role-actions" aria-label="角色快捷入口">
            <RouterLink v-for="action in quickActions" :key="action.to" :to="action.to" class="role-actions__link">
              {{ action.label }}
              <AppIcon name="arrowRight" :size="12" />
            </RouterLink>
          </nav>

          <div class="hero__stats">
            <div class="hero__stat">
              <span class="hero__stat-label">全部工单</span>
              <strong class="hero__stat-value mono">{{ heroTotal }}</strong>
              <span class="hero__stat-hint">八态合计（逐态 COUNT）</span>
            </div>
            <div class="hero__divider" aria-hidden="true" />
            <div class="hero__stat">
              <span class="hero__stat-label">{{ roleSpec.heroSecondaryLabel }}</span>
              <strong class="hero__stat-value mono">{{ dispatchTotal }}</strong>
              <span class="hero__stat-hint">{{ roleSpec.queues.map((item) => item.label).join(" + ") }}</span>
            </div>
          </div>
        </div>

        <aside class="focus" aria-label="最久等待工单">
          <p class="focus__eyebrow"><span class="dot" aria-hidden="true" />队列焦点 · 较久等待</p>
          <template v-if="focusOrder">
            <RouterLink :to="`/orders/${focusOrder.orderId}`" class="focus__body">
              <span class="focus__no mono">{{ focusOrder.orderNo }}</span>
              <span class="focus__device">{{ focusOrder.deviceBrand }} {{ focusOrder.deviceModel }}</span>
              <span class="focus__meta">{{ focusOrder.customerName }} · 等待 {{ focusWait }}</span>
            </RouterLink>
            <div class="focus__foot">
              <StatusBadge :label="statusMeta(focusOrder.statusCode).label" :tone="statusMeta(focusOrder.statusCode).tone" />
              <RouterLink :to="`/orders/${focusOrder.orderId}`" class="focus__cta">
                立即处理 <AppIcon name="arrowRight" :size="13" />
              </RouterLink>
            </div>
          </template>
          <p v-else class="focus__empty">当前没有待处理工单。</p>
        </aside>
      </div>

      <div class="pipe" aria-label="处理链路">
        <div v-for="(step, index) in pipeline" :key="step.code" class="pipe__step">
          <span class="pipe__index mono">0{{ index + 1 }}</span>
          <span class="pipe__label">{{ step.label }}</span>
          <strong class="pipe__count mono">{{ step.count }}</strong>
          <span v-if="index < pipeline.length - 1" class="pipe__line" aria-hidden="true" />
        </div>
        <RouterLink to="/orders" class="pipe__all">全部工单 <AppIcon name="arrowRight" :size="13" /></RouterLink>
      </div>
    </section>

    <!-- 骨架与真实布局同形：各区块高度写死，数据到达时不产生纵向位移（T-P311 / R48 的治理手段之一） -->
    <div v-if="loading" class="dash-skeleton" role="status" aria-live="polite" aria-label="正在加载运营数据">
      <div class="dash-skeleton__dispatch">
        <div v-for="index in 3" :key="index" class="skeleton sk--col" />
      </div>
      <div class="dash-skeleton__kpis">
        <div v-for="index in 6" :key="index" class="skeleton sk--kpi" />
      </div>
      <div class="dash-skeleton__grid">
        <div class="skeleton sk--block" />
        <div class="skeleton sk--block" />
      </div>
      <span class="visually-hidden">正在加载数据</span>
    </div>
    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <template v-else>
      <section v-reveal class="dispatch" aria-labelledby="dispatch-title">
        <header class="dispatch__head">
          <div class="dispatch__heading">
            <h2 id="dispatch-title" class="dispatch__title">待处理调度</h2>
            <p class="dispatch__total">
              <strong>{{ dispatchTotal }}</strong> 单卡在下一步
            </p>
          </div>
          <p class="dispatch__formula">
            <span v-for="(line, index) in dispatchFormula" :key="index" :class="{ 'dispatch__formula-note': index === dispatchFormula.length - 1 }">
              {{ line }}
            </span>
          </p>
        </header>

        <div class="dispatch__cols">
          <article
            v-for="spec in roleSpec.queues"
            :key="spec.code"
            class="dispatch__col"
            :class="`dispatch__col--${spec.tone}`"
          >
            <div class="dispatch__col-head">
              <div class="dispatch__col-title">
                <span class="dispatch__stage" aria-hidden="true">{{ String(spec.code).padStart(2, "0") }}</span>
                <h3>{{ spec.label }}</h3>
              </div>
              <span class="dispatch__count">{{ countOf(counts, spec.code) }}</span>
            </div>
            <ul class="dispatch__list">
              <li v-for="order in queue[spec.code] ?? []" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="dispatch__no mono">{{ order.orderNo }}</span>
                  <span class="dispatch__time">{{ relativeTime(order.createdAt) }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                </RouterLink>
              </li>
              <li
                v-if="(queue[spec.code] ?? []).length > 0 && countOf(counts, spec.code) > (queue[spec.code] ?? []).length"
                class="dispatch__more"
              >
                另有 {{ countOf(counts, spec.code) - (queue[spec.code] ?? []).length }} 单未展开
              </li>
              <li v-if="(queue[spec.code] ?? []).length === 0" class="dispatch__empty">当前没有{{ spec.label }}工单</li>
            </ul>
            <RouterLink :to="`/orders?status=${spec.code}`" class="dispatch__all">
              查看全部 {{ countOf(counts, spec.code) }} 单 <AppIcon name="arrowRight" :size="12" />
            </RouterLink>
          </article>
        </div>
      </section>

      <section v-reveal="1" class="kpis" aria-label="关键指标">
        <StatCard
          v-for="metric in kpis"
          :key="metric.label"
          compact
          :label="metric.label"
          :value="metric.value"
          :unit="metric.unit ?? ''"
          :hint="metric.hint"
          :tone="metric.tone"
          :icon="metric.icon"
        />
      </section>

      <div class="dash-grid">
        <section v-reveal class="card dash-grid__recent" aria-labelledby="recent-title">
          <div class="card-header">
            <div>
              <h2 id="recent-title" class="card-title">最近工单</h2>
              <p class="card-subtitle">按创建时间倒序，最多 6 条；点单号进入详情。</p>
            </div>
            <RouterLink to="/orders" class="text-link">全部工单 <AppIcon name="arrowRight" :size="12" /></RouterLink>
          </div>
          <div class="table-wrap">
            <table class="recent-table">
              <caption class="visually-hidden">最近创建的 6 张工单</caption>
              <thead>
                <tr>
                  <th scope="col">单号</th>
                  <th scope="col">客户</th>
                  <th scope="col">设备</th>
                  <th scope="col">状态</th>
                  <th scope="col">质保</th>
                  <th scope="col" class="num">创建</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="order in recent" :key="order.orderId">
                  <td><RouterLink :to="`/orders/${order.orderId}`" class="mono order-link">{{ order.orderNo }}</RouterLink></td>
                  <td>{{ order.customerName }}</td>
                  <td class="muted-cell">{{ order.deviceBrand }} {{ order.deviceModel }}</td>
                  <td><StatusBadge :label="statusMeta(order.statusCode).label" :tone="statusMeta(order.statusCode).tone" /></td>
                  <td>
                    <span class="warranty" :class="`warranty--${warrantyLabel(order.warrantyStatus).tone}`">
                      {{ warrantyLabel(order.warrantyStatus).label }}
                    </span>
                  </td>
                  <td class="num muted-cell" :title="formatDateTime(order.createdAt)">{{ relativeTime(order.createdAt) }}</td>
                </tr>
                <tr v-if="recent.length === 0">
                  <td colspan="6" class="empty-cell">还没有工单。</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <aside class="dash-grid__side">
          <section v-reveal="1" class="card" aria-labelledby="status-title">
            <div class="card-header">
              <div>
                <h2 id="status-title" class="card-title">工单状态分布</h2>
                <p class="card-subtitle">横轴为工单数量；每行都带文字标签，颜色仅作辅助。</p>
              </div>
            </div>
            <div class="card-body">
              <BarChart :data="chartData" title="当前状态分布" description="按 repair_order.status 实时统计" unit="单" />
            </div>
          </section>

        </aside>
      </div>

      <!-- 库存风险：独立全宽条带。放在右列时，空状态会把右列拉得比左表高一截，形成"凸出来"的参差。 -->
      <section v-if="canReadParts" v-reveal="2" class="card risk-band" aria-labelledby="risk-title">
        <div class="risk-band__head">
          <div class="risk-band__title">
            <h2 id="risk-title" class="card-title">库存风险</h2>
            <p class="card-subtitle">
              可用量 ≤ 3 记为低库存；已扫描 {{ scannedParts }}<template v-if="totalParts > scannedParts"> / {{ totalParts }}</template> 个配件。
            </p>
          </div>
          <span class="risk-band__state" :class="risky.length === 0 ? 'is-ok' : 'is-alert'">
            <span class="status-dot" aria-hidden="true" />
            {{ risky.length === 0 ? "全部正常" : `${risky.length} 项待补货` }}
          </span>
          <RouterLink v-if="auth.hasPerm('part:read')" to="/parts" class="text-link">配件台账 <AppIcon name="arrowRight" :size="12" /></RouterLink>
        </div>

        <p v-if="stockError" class="risk-error" role="status">
          <AppIcon name="alert" :size="12" />
          <span>库存数据暂不可用：{{ stockError }}</span>
        </p>
        <p v-else-if="uninitializedStock > 0" class="risk-note" role="status">
          <AppIcon name="info" :size="12" />
          <span>{{ uninitializedStock }} 个配件未初始化库存台账，未计入缺货告警。</span>
        </p>

        <p v-if="risky.length === 0" class="risk-empty">
          <span class="risk-empty__icon" aria-hidden="true"><AppIcon name="check" :size="12" /></span>
          <span>已扫描范围内所有配件可用量均高于 3，无需补货。</span>
        </p>
        <ul v-else class="risk-list">
          <li v-for="risk in risky" :key="risk.partId" class="risk">
            <div class="risk__main">
              <span class="risk__name">{{ risk.name }}</span>
              <span class="mono risk__code">{{ risk.code }}</span>
            </div>
            <span class="mono risk__num">{{ risk.initialized ? `可用 ${risk.available}` : "未初始化" }}</span>
            <StatusBadge
              :label="!risk.initialized ? '未初始化' : risk.available <= 0 ? '缺货' : '低库存'"
              :tone="!risk.initialized ? 'neutral' : risk.available <= 0 ? 'danger' : 'warning'"
            />
          </li>
        </ul>
      </section>

      <details class="card metrics-doc">
        <summary class="metrics-doc__summary">指标口径与数据边界（展开）</summary>
        <dl class="definitions">
          <div>
            <dt>全部工单 / 待处理</dt>
            <dd><code>GET /api/orders?status=…&amp;size=1</code> 的 <code>total</code> 逐态求和；待处理 = 20 + 30 + 50。</dd>
          </div>
          <div>
            <dt>待处理调度</dt>
            <dd>待确认（30）+ 待质检（50）+ 待交付（60）。<strong>不含诊断中（20）</strong>，因此与「待处理」不相等。</dd>
          </div>
          <div>
            <dt>交付时效</dt>
            <dd>已交付工单的 <code>deliveredAt − createdAt</code> 自然日均值；无样本显示「—」，不写 0。</dd>
          </div>
          <div>
            <dt>库存风险</dt>
            <dd><code>GET /api/parts/{id}/stock</code> 的 <code>available</code>（服务端算）≤ 3 记为低库存，≤ 0 记为缺货；最多扫描 {{ STOCK_SCAN_LIMIT }} 个配件，并发 {{ STOCK_CONCURRENCY }}。</dd>
          </div>
          <div>
            <dt>金额展示</dt>
            <dd>列表页不展示金额（避免让人误以为是同一口径）；应收/实收只在工单详情与交付弹窗出现。</dd>
          </div>
          <div>
            <dt>边界</dt>
            <dd>后端暂无 <code>/stat/overview</code> 聚合端点，本页按现有接口并行聚合并如实标注；不构造假数据。</dd>
          </div>
        </dl>
      </details>
    </template>
  </div>
</template>

<style scoped>
/* ------------------------------------------------------------------ 首屏 */
.hero {
  position: relative;
  overflow: hidden;
  border-radius: var(--radius-2xl);
  border: 1px solid rgba(255, 255, 255, 0.08);
  background: radial-gradient(120% 120% at 12% 0%, #10201f 0%, #081011 55%, #050b0c 100%);
  padding: var(--space-6) var(--space-7) 0;
  color: var(--scene-text);
  box-shadow: 0 30px 70px -40px rgba(4, 12, 12, 0.9);
}
.hero__orb--1 { width: 520px; height: 520px; left: -10%; top: -50%; }
.hero__orb--2 { width: 420px; height: 420px; right: 6%; top: -30%; animation-duration: 24s; }
.hero__inner {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(280px, 0.85fr);
  gap: clamp(24px, 4vw, 56px);
  align-items: end;
  padding-bottom: var(--space-6);
}
.hero__main { min-width: 0; }
/* 让标准 PageHeader 在深色场景里成立（不复制一套标题结构） */
.hero :deep(.ph) { border-bottom-color: rgba(255, 255, 255, 0.1); padding-bottom: var(--space-4); }
.hero :deep(.ph__title) { color: #f4fbfa; font-size: var(--text-3xl); }
.hero :deep(.ph__description) { color: var(--scene-text-muted); }
.hero :deep(.ph__eyebrow) { color: var(--jade-300); }
.hero :deep(.ph::after) { background: linear-gradient(90deg, var(--jade-400), transparent); opacity: 0.8; }
.hero :deep(.refresh-time) { color: var(--scene-text-faint); }

.hero__stats { display: flex; align-items: stretch; gap: var(--space-6); margin-top: var(--space-5); }
.hero__stat { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.hero__stat-label { color: var(--scene-text-faint); font-size: 10px; letter-spacing: 0.12em; text-transform: uppercase; }
.hero__stat-value {
  font-family: var(--font-display);
  font-size: clamp(34px, 3.6vw, 46px);
  line-height: 1.02;
  letter-spacing: -0.04em;
  font-weight: var(--weight-semibold);
  color: #f6fdfc;
}
.hero__stat-hint { color: var(--scene-text-faint); font-size: 10px; }
.hero__divider { width: 1px; background: rgba(255, 255, 255, 0.12); }

.role-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: var(--space-4);
}
.role-actions__link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 11px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  border-radius: var(--radius-pill);
  background: rgba(255, 255, 255, 0.04);
  color: var(--scene-text-muted);
  font-size: 10px;
  white-space: nowrap;
}
.role-actions__link:hover {
  color: #fff;
  border-color: rgba(47, 208, 178, 0.4);
  background: rgba(47, 208, 178, 0.12);
  text-decoration: none;
}

.focus {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px 14px;
  border-radius: var(--radius-lg);
  border: 1px solid rgba(255, 255, 255, 0.12);
  background: linear-gradient(160deg, rgba(255, 255, 255, 0.07), rgba(255, 255, 255, 0.02));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(10px);
}
.focus__eyebrow {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--jade-300);
  font-size: 10px;
  letter-spacing: 0.1em;
  text-transform: uppercase;
}
.focus__eyebrow .dot { animation: wxxm-blink 2.4s var(--ease-inout) infinite; }
.focus__body { display: flex; flex-direction: column; gap: 3px; color: inherit; text-decoration: none; }
.focus__body:hover { text-decoration: none; }
.focus__no { font-size: var(--text-sm); color: #eaf6f4; }
.focus__device { font-size: var(--text-md); font-weight: var(--weight-medium); color: #fff; }
.focus__meta { color: var(--scene-text-muted); font-size: var(--text-xs); }
.focus__foot { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-top: 2px; }
.focus__cta { display: inline-flex; align-items: center; gap: 4px; color: var(--jade-300); font-size: var(--text-xs); }
.focus__cta:hover { text-decoration: none; color: #fff; }
.focus__empty { color: var(--scene-text-muted); font-size: var(--text-xs); }

.pipe {
  position: relative;
  display: flex;
  align-items: center;
  gap: clamp(14px, 2.6vw, 36px);
  padding: 14px var(--space-2) 16px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  flex-wrap: wrap;
}
.pipe__step { position: relative; display: flex; align-items: baseline; gap: 8px; }
.pipe__index { color: rgba(255, 255, 255, 0.28); font-size: 9px; }
.pipe__label { color: var(--scene-text-muted); font-size: var(--text-xs); }
.pipe__count { color: #f2fbf9; font-size: var(--text-md); }
.pipe__line {
  position: absolute;
  right: calc(-1 * clamp(14px, 2.6vw, 36px) / 2);
  top: 50%;
  width: clamp(14px, 2.6vw, 36px);
  height: 1px;
  background: linear-gradient(90deg, rgba(47, 208, 178, 0.4), rgba(47, 208, 178, 0.06));
}
.pipe__all {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--jade-300);
  font-size: var(--text-xs);
  white-space: nowrap;
}
.pipe__all:hover { color: #fff; text-decoration: none; }

/* ------------------------------------------------------------------ 骨架 */
.dash-skeleton { display: flex; flex-direction: column; gap: var(--space-5); }
.dash-skeleton__dispatch { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-4); }
.dash-skeleton__kpis { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--space-3); }
.dash-skeleton__grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1fr); gap: var(--space-5); }
.sk--col { height: 200px; }
.sk--kpi { height: 108px; }
.sk--block { height: 380px; }

/* ------------------------------------------------------------------ 调度 */
.dispatch { display: flex; flex-direction: column; gap: var(--space-3); }
.dispatch__head { display: flex; flex-direction: column; align-items: flex-start; gap: var(--space-2); }
.dispatch__heading { display: flex; align-items: baseline; gap: var(--space-3); }
.dispatch__title { margin: 0; font-size: var(--text-lg); font-weight: var(--weight-semibold); letter-spacing: -0.015em; }
.dispatch__total { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__total strong {
  color: var(--color-text);
  font-family: var(--font-display);
  font-size: var(--text-xl);
  font-weight: var(--weight-semibold);
  margin-right: var(--space-1);
  letter-spacing: -0.03em;
}
.dispatch__formula {
  max-width: 100%;
  padding-left: 10px;
  border-left: 2px solid var(--color-border);
  color: var(--color-text-tertiary);
  font-size: 11px;
  line-height: 1.6;
  text-align: left;
}
.dispatch__formula-note { color: var(--color-text-tertiary); }
.dispatch__cols { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-4); }
.dispatch__col {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-4) var(--space-4) var(--space-3);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  min-height: 176px; /* 不再用固定高度撑白：由三列中最长的一列决定 */
  overflow: hidden;
  transition: border-color var(--duration-base) var(--ease-standard), box-shadow var(--duration-base) var(--ease-standard);
}
.dispatch__col:hover { border-color: var(--color-border-strong); box-shadow: var(--shadow-md); }
.dispatch__col::before {
  content: "";
  position: absolute;
  left: 0; top: 0;
  width: 100%;
  height: 2px;
  background: var(--stage-color, var(--color-border-strong));
  opacity: 0.9;
}
.dispatch__col--warning { --stage-color: var(--color-warning); }
.dispatch__col--info { --stage-color: var(--color-info); }
.dispatch__col--success { --stage-color: var(--color-success); }
.dispatch__col--primary { --stage-color: var(--color-primary); }

.dispatch__col-head { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); }
.dispatch__col-title { display: flex; align-items: center; gap: 8px; }
.dispatch__stage {
  display: inline-grid;
  place-items: center;
  min-width: 20px; height: 18px;
  padding: 0 5px;
  border-radius: var(--radius-xs);
  background: color-mix(in srgb, var(--stage-color) 12%, var(--color-surface));
  color: var(--stage-color);
  font-family: var(--font-mono);
  font-size: 9px;
}
.dispatch__col-head h3 { margin: 0; font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.dispatch__count {
  font-family: var(--font-display);
  font-size: 24px;
  font-weight: var(--weight-semibold);
  letter-spacing: -0.03em;
  color: var(--color-text);
  font-variant-numeric: tabular-nums;
}
.dispatch__list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 2px; flex: 1; }
.dispatch__link {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 1px var(--space-3);
  padding: 7px var(--space-2);
  border-radius: var(--radius-sm);
  color: var(--color-text);
  text-decoration: none;
  transition: background-color var(--duration-fast) var(--ease-standard);
}
.dispatch__link:hover { background: var(--color-surface-sunken); text-decoration: none; }
.dispatch__no { font-size: var(--text-xs); color: var(--color-text); }
.dispatch__meta {
  grid-column: 1 / -1;
  font-size: 10px;
  color: var(--color-text-tertiary);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.dispatch__time { font-size: 10px; color: var(--color-text-tertiary); white-space: nowrap; }
.dispatch__empty { padding: var(--space-4) var(--space-2); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__more {
  margin-top: 4px;
  padding: 6px var(--space-2);
  border-radius: var(--radius-sm);
  border: 1px dashed var(--color-border);
  color: var(--color-text-tertiary);
  font-size: 10px;
  text-align: center;
}
.dispatch__all {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: auto;
  padding-top: var(--space-3);
  border-top: var(--border-default);
  color: var(--color-primary);
  font-size: var(--text-xs);
  text-decoration: none;
}
.dispatch__all:hover { text-decoration: none; gap: 7px; }

/* ------------------------------------------------------------------ 指标 */
.kpis { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--space-3); }

/* ------------------------------------------------------------------ 主栅格 */
.dash-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(320px, 1fr); gap: var(--space-5); align-items: start; }
.dash-grid__side { display: flex; flex-direction: column; gap: var(--space-5); min-width: 0; }
.text-link { display: inline-flex; align-items: center; gap: 3px; color: var(--color-primary); font-size: var(--text-xs); white-space: nowrap; }
.text-link:hover { text-decoration: none; gap: 6px; }
.refresh-time { min-width: 104px; text-align: right; color: var(--color-text-tertiary); font-size: 10px; white-space: nowrap; }

.table-wrap { overflow-x: auto; }
.recent-table { width: 100%; min-width: 640px; border-collapse: collapse; }
.recent-table thead th {
  padding: 9px var(--space-5);
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
  font-size: 10px; font-weight: var(--weight-semibold);
  letter-spacing: 0.06em; text-transform: uppercase;
  text-align: left; white-space: nowrap;
}
.recent-table tbody td {
  height: 48px;
  padding: 8px var(--space-5);
  border-top: 1px solid var(--color-border-subtle);
  font-size: var(--text-xs);
  color: var(--color-text-secondary);
  white-space: nowrap;
}
.recent-table tbody tr { transition: background-color var(--duration-fast) var(--ease-standard); }
.recent-table tbody tr:hover { background: var(--color-surface-sunken); }
.recent-table .num { text-align: right; }
.order-link { color: var(--color-primary); text-decoration: none; }
.order-link:hover { text-decoration: underline; }
.muted-cell { color: var(--color-text-tertiary); }
.empty-cell { text-align: center; color: var(--color-text-tertiary); padding: var(--space-6); }
.warranty { font-size: 10px; font-weight: var(--weight-medium); }
.warranty--success { color: var(--color-success); }
.warranty--warning { color: var(--color-warning); }
.warranty--info { color: var(--color-info); }
.warranty--neutral { color: var(--color-text-tertiary); }

/* ------------------------------------------------------------------ 库存 */
/* 全宽库存条带：正常时一行收住，告警时按网格铺开，不再靠大号空状态撑高度 */
.risk-band { overflow: hidden; }
.risk-band__head {
  display: flex;
  align-items: center;
  gap: var(--space-4);
  padding: 13px var(--space-5);
  flex-wrap: wrap;
}
.risk-band__title { flex: 1 1 340px; min-width: 0; }
.risk-band__state {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 10px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  font-size: 11px;
  white-space: nowrap;
}
.risk-band__state.is-ok { color: var(--color-success); background: var(--color-success-soft); border-color: var(--color-success-border); }
.risk-band__state.is-alert { color: var(--color-danger); background: var(--color-danger-soft); border-color: var(--color-danger-border); }
.risk-error,
.risk-note {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin: 0 var(--space-5) var(--space-4);
  padding: 8px var(--space-3);
  border-radius: var(--radius-sm);
  font-size: var(--text-xs);
}
.risk-error {
  background: var(--color-danger-soft);
  color: var(--color-danger);
}
.risk-note {
  background: var(--color-info-soft);
  color: var(--color-info);
}
.risk-empty {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  margin: 0 var(--space-5) var(--space-5);
  padding: 9px var(--space-4);
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.risk-empty__icon {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: var(--color-success-soft);
  color: var(--color-success);
  flex: 0 0 auto;
}
.risk-list {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  border-top: 1px solid var(--color-border-subtle);
}
.risk { display: flex; align-items: center; gap: var(--space-3); padding: 10px var(--space-5); border-bottom: 1px solid var(--color-border-subtle); flex-wrap: wrap; }
.risk__main { display: flex; flex-direction: column; min-width: 0; flex: 1; }
.risk__name { font-size: var(--text-xs); color: var(--color-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.risk__code { color: var(--color-text-tertiary); font-size: 10px; }
.risk__num { color: var(--color-text-secondary); font-size: var(--text-xs); }

/* ------------------------------------------------------------------ 口径折叠 */
.metrics-doc { padding: var(--space-3) var(--space-5); }
.metrics-doc__summary { cursor: pointer; color: var(--color-text-secondary); font-size: var(--text-xs); font-weight: var(--weight-medium); }
.metrics-doc__summary:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; border-radius: var(--radius-xs); }
.definitions { display: grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap: var(--space-4); margin: var(--space-4) 0 0; }
.definitions dt { color: var(--color-text-tertiary); font-size: 10px; }
.definitions dd { margin: var(--space-1) 0 0; color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.7; }
.definitions code { background: var(--color-surface-sunken); color: var(--color-text-secondary); padding: 1px 4px; border-radius: var(--radius-xs); font-size: 10px; }

/* ------------------------------------------------------------------ 响应式 */
@media (max-width: 1280px) {
  .kpis { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .dash-skeleton__kpis { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .dash-grid { grid-template-columns: 1fr; }
  .dash-skeleton__grid { grid-template-columns: 1fr; }
  .hero__inner { grid-template-columns: 1fr; align-items: start; }
  .focus { max-width: 520px; }
}
@media (max-width: 900px) {
  .dispatch__cols { grid-template-columns: 1fr; }
  .dispatch__col { min-height: auto; }
  .dash-skeleton__dispatch { grid-template-columns: 1fr; }
  .sk--col { height: 190px; }
  .hero { padding: var(--space-5) var(--space-5) 0; }
  .hero :deep(.ph__title) { font-size: var(--text-2xl); }
}
@media (max-width: 720px) {
  .kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dash-skeleton__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .recent-table thead th:nth-child(5), .recent-table tbody td:nth-child(5) { display: none; }
  .hero__stats { gap: var(--space-4); }
  .hero__stat-value { font-size: 34px; }
  .pipe { gap: 12px; }
  .pipe__line { display: none; }
  .pipe__all { margin-left: 0; }
}
</style>
