<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { RouterLink } from "vue-router";
import { orderApi, partApi } from "@/api/endpoints";
import { errorMessage } from "@/api/errors";
import type { OrderListItem, PartItem } from "@/api/types";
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
import { formatDateTime, warrantyLabel } from "@/utils/format";
import { statusMeta } from "@/utils/orderStatus";
import AppButton from "@/components/ui/AppButton.vue";
import BarChart from "@/components/ui/BarChart.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatCard from "@/components/ui/StatCard.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

const STATUS_CODES = [10, 20, 30, 40, 50, 60, 70, 80];

const loading = ref(true);
const error = ref<string | null>(null);
const counts = ref<StatusCount[]>([]);
const recent = ref<OrderListItem[]>([]);
const pendingOrders = ref<OrderListItem[]>([]);
const delivered = ref<OrderListItem[]>([]);
const parts = ref<PartItem[]>([]);
const risks = ref<InventoryRisk[]>([]);
const refreshedAt = ref<Date | null>(null);

const total = computed(() => totalOrders(counts.value));
const pending = computed(() => pendingCount(counts.value));
const repairing = computed(() => countOf(counts.value, 40));
const ready = computed(() => countOf(counts.value, 60));
const deliveredCount = computed(() => countOf(counts.value, 70));
const leadTime = computed(() => averageLeadTimeDays(delivered.value));
const risky = computed(() => risks.value.filter((risk) => riskLevel(risk) !== "ok"));

/** 待处理调度队列：按"卡在谁手上"分三列，各取最近 3 条真实数据（不伪造"超时"等后端没给的指标）。 */
const queue = ref<{ quote: OrderListItem[]; qc: OrderListItem[]; ready: OrderListItem[] }>({
  quote: [],
  qc: [],
  ready: []
});
const waitingQuote = computed(() => countOf(counts.value, 30));
const waitingQc = computed(() => countOf(counts.value, 50));
const waitingReady = computed(() => countOf(counts.value, 60));
const dispatchTotal = computed(() => waitingQuote.value + waitingQc.value + waitingReady.value);

const chartData = computed(() =>
  statusChartData(counts.value).map((item) => {
    const meta = statusMeta(item.code);
    const tone = item.code === 30 ? "warning" : item.code === 40 ? "primary" : item.code === 60 || item.code === 70 ? "success" : item.code === 80 || item.code === 10 ? "neutral" : "info";
    return { label: meta.label, value: item.value, tone };
  })
);

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const [countPages, recentPage, pendingPage, deliveredPage, partPage, quoteQueue, qcQueue, readyQueue] =
      await Promise.all([
        Promise.all(STATUS_CODES.map((code) => orderApi.list({ status: [code], size: 1 }))),
        orderApi.list({ size: 6 }),
        orderApi.list({ status: [20, 30, 50], size: 5 }),
        orderApi.list({ status: [70], size: 100 }),
        partApi.list({ size: 100 }),
        orderApi.list({ status: [30], size: 3 }),
        orderApi.list({ status: [50], size: 3 }),
        orderApi.list({ status: [60], size: 3 })
      ]);
    queue.value = { quote: quoteQueue.records, qc: qcQueue.records, ready: readyQueue.records };

    counts.value = countPages.map((page, index) => ({ code: STATUS_CODES[index], count: page.total }));
    recent.value = recentPage.records;
    pendingOrders.value = pendingPage.records;
    delivered.value = deliveredPage.records;
    parts.value = partPage.records;

    const stocks = await Promise.all(partPage.records.map((part) => partApi.stock(part.partId)));
    risks.value = partPage.records.map((part, index) => inventoryRisk(part, stocks[index]));
    refreshedAt.value = new Date();
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <div class="page page-stack">
    <PageHeader
      eyebrow="运营"
      title="运营总览"
      description="先看待处理调度，再看整体面。所有数字来自实时接口，不缓存、不估算；后端没有的指标（如超时率）不在此虚构。"
    >
      <template #actions>
        <span v-if="refreshedAt" class="refresh-time">更新于 {{ refreshedAt.toLocaleTimeString("zh-CN", { hour12: false }) }}</span>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <LoadingState v-if="loading" variant="cards" :rows="6" />
    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <template v-else>
      <section class="dispatch" aria-label="待处理调度">
        <header class="dispatch__head">
          <h2 class="dispatch__title">待处理调度</h2>
          <p class="dispatch__hint">
            共 <strong>{{ dispatchTotal }}</strong> 单卡在下一步：待客户确认 {{ waitingQuote }} · 待质检 {{ waitingQc }} · 待交付 {{ waitingReady }}
          </p>
        </header>
        <div class="dispatch__cols">
          <article class="dispatch__col">
            <div class="dispatch__col-head">
              <h3>待客户确认报价</h3>
              <span class="dispatch__count">{{ waitingQuote }}</span>
            </div>
            <ul v-if="queue.quote.length > 0" class="dispatch__list">
              <li v-for="order in queue.quote" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="mono">{{ order.orderNo }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                </RouterLink>
              </li>
            </ul>
            <p v-else class="dispatch__empty">没有待确认报价</p>
            <RouterLink to="/orders?status=30" class="dispatch__all">查看全部 →</RouterLink>
          </article>

          <article class="dispatch__col">
            <div class="dispatch__col-head">
              <h3>待质检</h3>
              <span class="dispatch__count">{{ waitingQc }}</span>
            </div>
            <ul v-if="queue.qc.length > 0" class="dispatch__list">
              <li v-for="order in queue.qc" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="mono">{{ order.orderNo }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                </RouterLink>
              </li>
            </ul>
            <p v-else class="dispatch__empty">没有待质检工单</p>
            <RouterLink to="/orders?status=50" class="dispatch__all">查看全部 →</RouterLink>
          </article>

          <article class="dispatch__col">
            <div class="dispatch__col-head">
              <h3>待交付</h3>
              <span class="dispatch__count">{{ waitingReady }}</span>
            </div>
            <ul v-if="queue.ready.length > 0" class="dispatch__list">
              <li v-for="order in queue.ready" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="mono">{{ order.orderNo }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                </RouterLink>
              </li>
            </ul>
            <p v-else class="dispatch__empty">没有待交付工单</p>
            <RouterLink to="/orders?status=60" class="dispatch__all">查看全部 →</RouterLink>
          </article>
        </div>
      </section>

      <section class="metrics" aria-label="关键指标">
        <StatCard label="全部工单" :value="total" hint="八态合计（实时 COUNT）" icon="orders" tone="neutral" />
        <StatCard label="待处理" :value="pending" hint="诊断中 / 待客户确认 / 待质检" icon="clock" tone="warning" />
        <StatCard label="维修中" :value="repairing" hint="报价已确认，正在维修" icon="wrench" tone="primary" />
        <StatCard label="待交付" :value="ready" hint="质检通过或 NFF 结案" icon="package" tone="success" />
        <StatCard
          label="平均交付时效"
          :value="leadTime === null ? '—' : `${leadTime} 天`"
          :hint="deliveredCount > 0 ? `基于 ${delivered.length} 个已交付样本` : '暂无已交付样本'"
          icon="chart"
          tone="neutral"
        />
        <StatCard label="库存告警" :value="risky.length" hint="可用量 ≤ 3 或已缺货" icon="alert" :tone="risky.length > 0 ? 'danger' : 'success'" />
      </section>

      <div class="grid">
        <section class="card">
          <div class="card-header">
            <div>
              <h2 class="card-title">工单状态分布</h2>
              <p class="card-subtitle">横轴为工单数量；每个状态都带文字标签，颜色仅作辅助。</p>
            </div>
          </div>
          <div class="card-body">
            <BarChart :data="chartData" title="当前状态分布" description="按 repair_order.status 实时统计" unit="单" />
          </div>
        </section>

        <section class="card">
          <div class="card-header">
            <div>
              <h2 class="card-title">库存风险</h2>
              <p class="card-subtitle">仅展示可用量 ≤ 3 的配件；库存余额取自 part_stock。</p>
            </div>
            <RouterLink to="/parts" class="text-link">查看全部配件</RouterLink>
          </div>
          <div v-if="risky.length === 0" class="card-body">
            <EmptyState icon="check" title="暂无库存告警" description="所有配件可用量均高于 3。该结论仅覆盖当前网点。" />
          </div>
          <ul v-else class="risk-list">
            <li v-for="risk in risky" :key="risk.partId" class="risk">
              <div class="risk__main">
                <strong>{{ risk.name }}</strong>
                <span class="mono risk__code">{{ risk.code }}</span>
              </div>
              <div class="risk__numbers mono">
                <span>可用 {{ risk.available }}</span>
                <span class="risk__sep">/</span>
                <span>在手 {{ risk.onHand }}</span>
                <span class="risk__sep">/</span>
                <span>预留 {{ risk.reserved }}</span>
              </div>
              <StatusBadge :label="risk.available <= 0 ? '缺货' : '低库存'" :tone="risk.available <= 0 ? 'danger' : 'warning'" />
            </li>
          </ul>
        </section>

        <section class="card grid__wide">
          <div class="card-header">
            <div>
              <h2 class="card-title">待处理工单</h2>
              <p class="card-subtitle">诊断中、待客户确认、待质检——每一单都有人在等下一步动作。</p>
            </div>
            <RouterLink to="/orders" class="text-link">全部工单</RouterLink>
          </div>
          <div v-if="pendingOrders.length === 0" class="card-body">
            <EmptyState icon="check" title="没有待处理工单" description="当前没有处于诊断中、待客户确认或待质检状态的工单。" />
          </div>
          <div v-else class="pending-list">
            <RouterLink v-for="order in pendingOrders" :key="order.orderId" :to="`/orders/${order.orderId}`" class="pending-item">
              <div class="pending-item__main">
                <span class="pending-item__no mono">{{ order.orderNo }}</span>
                <span class="pending-item__device">{{ order.deviceBrand }} {{ order.deviceModel }}</span>
                <span class="pending-item__customer">{{ order.customerName }} · {{ order.deviceSn }}</span>
              </div>
              <div class="pending-item__meta">
                <StatusBadge :label="statusMeta(order.statusCode).label" :tone="statusMeta(order.statusCode).tone" />
                <span class="pending-item__warranty" :class="`warranty--${warrantyLabel(order.warrantyStatus).tone}`">
                  {{ warrantyLabel(order.warrantyStatus).label }}
                </span>
                <span class="pending-item__time">{{ formatDateTime(order.createdAt) }}</span>
              </div>
            </RouterLink>
          </div>
        </section>

        <section class="card">
          <div class="card-header">
            <div>
              <h2 class="card-title">最近工单</h2>
              <p class="card-subtitle">按创建时间倒序，最多 6 条。</p>
            </div>
          </div>
          <ul class="recent-list">
            <li v-for="order in recent" :key="order.orderId">
              <RouterLink :to="`/orders/${order.orderId}`" class="recent-item">
                <span class="recent-item__no mono">{{ order.orderNo }}</span>
                <span class="recent-item__device">{{ order.deviceBrand }} {{ order.deviceModel }}</span>
                <StatusBadge :label="statusMeta(order.statusCode).label" :tone="statusMeta(order.statusCode).tone" />
              </RouterLink>
            </li>
          </ul>
        </section>

        <section class="card grid__wide">
          <div class="card-header">
            <h2 class="card-title">指标口径</h2>
          </div>
          <div class="card-body">
            <dl class="definitions">
              <div><dt>全部 / 待处理</dt><dd><code>GET /api/orders?status=…&amp;size=1</code> 的 <code>total</code> 逐态求和；待处理 = 20 + 30 + 50。</dd></div>
              <div><dt>交付时效</dt><dd>已交付工单的 <code>deliveredAt - createdAt</code> 自然日均值；无样本显示"—"，不写 0。</dd></div>
              <div><dt>库存风险</dt><dd><code>GET /api/parts/{id}/stock</code> 的 <code>available</code>（服务端算）≤ 3 记为低库存，≤ 0 记为缺货。</dd></div>
              <div><dt>边界</dt><dd>后端暂无 <code>/stat/overview</code> 聚合端点，本页按现有接口并行聚合并如实标注；不构造假数据。</dd></div>
            </dl>
          </div>
        </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.dispatch { display: flex; flex-direction: column; gap: var(--space-3); }
.dispatch__head { display: flex; flex-wrap: wrap; align-items: baseline; gap: var(--space-3); }
.dispatch__title { margin: 0; font-size: var(--text-md); font-weight: var(--weight-semibold); }
.dispatch__hint { margin: 0; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__cols { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-3); }
.dispatch__col { border: var(--border-width) solid var(--color-border); border-radius: var(--radius-md); background: var(--color-surface); padding: var(--space-3); display: flex; flex-direction: column; gap: var(--space-2); }
.dispatch__col-head { display: flex; align-items: center; justify-content: space-between; }
.dispatch__col-head h3 { margin: 0; font-size: var(--text-sm); font-weight: var(--weight-medium); }
.dispatch__count { font-size: var(--text-lg); font-weight: var(--weight-semibold); color: var(--color-primary-text); }
.dispatch__list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--space-1); }
.dispatch__link { display: flex; flex-direction: column; gap: 2px; padding: var(--space-2); border-radius: var(--radius-sm); color: var(--color-text); text-decoration: none; }
.dispatch__link:hover { background: var(--color-surface-sunken); }
.dispatch__meta { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__empty { margin: 0; padding: var(--space-3) 0; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__all { margin-top: auto; color: var(--color-primary-text); font-size: var(--text-xs); text-decoration: none; }
.dispatch__all:hover { text-decoration: underline; }
@media (max-width: 900px) {
  .dispatch__cols { grid-template-columns: 1fr; }
}
.refresh-time { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.metrics { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--space-4); }
@media (max-width: 1280px) { .metrics { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 720px) { .metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.grid { display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(320px, 0.85fr); gap: var(--space-5); align-items: start; }
.grid__wide { grid-column: 1 / -1; }
.text-link { color: var(--color-primary); font-size: var(--text-xs); white-space: nowrap; }
.risk-list { display: flex; flex-direction: column; }
.risk { display: flex; align-items: center; gap: var(--space-4); padding: var(--space-4) var(--space-6); border-bottom: var(--border-default); flex-wrap: wrap; }
.risk:last-child { border-bottom: none; }
.risk__main { display: flex; flex-direction: column; gap: 2px; min-width: 140px; }
.risk__main strong { font-size: var(--text-sm); }
.risk__code { color: var(--color-text-tertiary); font-size: 10px; }
.risk__numbers { display: flex; align-items: center; gap: var(--space-2); color: var(--color-text-secondary); font-size: var(--text-xs); margin-left: auto; }
.risk__sep { color: var(--color-border-strong); }
.pending-list { display: flex; flex-direction: column; }
.pending-item { display: flex; align-items: center; justify-content: space-between; gap: var(--space-4); padding: var(--space-4) var(--space-6); border-bottom: var(--border-default); text-decoration: none; color: inherit; flex-wrap: wrap; }
.pending-item:last-child { border-bottom: none; }
.pending-item:hover { background: var(--color-surface-sunken); text-decoration: none; }
.pending-item__main { display: flex; flex-direction: column; gap: 2px; min-width: 220px; }
.pending-item__no { font-size: var(--text-sm); color: var(--color-text); }
.pending-item__device { font-size: var(--text-xs); color: var(--color-text-secondary); }
.pending-item__customer { font-size: 10px; color: var(--color-text-tertiary); }
.pending-item__meta { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.pending-item__warranty { font-size: 10px; }
.warranty--success { color: var(--color-success); }
.warranty--warning { color: var(--color-warning); }
.warranty--info { color: var(--color-info); }
.warranty--neutral { color: var(--color-text-tertiary); }
.pending-item__time { color: var(--color-text-tertiary); font-size: 10px; }
.recent-list { display: flex; flex-direction: column; }
.recent-item { display: grid; grid-template-columns: 1fr auto; gap: var(--space-2) var(--space-3); align-items: center; padding: var(--space-3) var(--space-6); border-bottom: var(--border-default); text-decoration: none; color: inherit; }
.recent-item:last-child { border-bottom: none; }
.recent-item:hover { background: var(--color-surface-sunken); }
.recent-item__no { font-size: var(--text-xs); color: var(--color-text); }
.recent-item__device { grid-row: 2; font-size: 10px; color: var(--color-text-tertiary); }
.definitions { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: var(--space-5); margin: 0; }
.definitions dt { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.definitions dd { margin: var(--space-1) 0 0; color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.7; }
code { background: var(--color-surface-sunken); color: var(--color-text-secondary); padding: 1px 4px; border-radius: var(--radius-xs); font-size: 10px; }
@media (max-width: 1100px) { .grid { grid-template-columns: 1fr; } }
</style>
