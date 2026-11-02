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
import AppButton from "@/components/ui/AppButton.vue";
import BarChart from "@/components/ui/BarChart.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatCard from "@/components/ui/StatCard.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 运营总览（`T-P208` / `T-P311`）。
 *
 * <p>**信息层级（按"下一步做什么"排，不按"卡片好不好看"排）**：
 * ① 待处理调度（谁卡在谁手上）→ ② 六个关键指标（现在什么规模）→ ③ 最近工单与状态分布（趋势）
 * → ④ 库存风险 → ⑤ 指标口径（折叠，不再占一屏）。
 *
 * <p>**为什么删掉了原来的「待处理工单」卡片**：它与调度队列是同一批单（`S20/S30/S50`）的第二次罗列，
 * 只是字段更全。两者并存会让人以为是两批不同的单，也让首屏多滚一屏。现在调度队列直接带时间与保修，
 * 一次看全。
 *
 * <p>**口径纪律**：页面上的每个数字都来自真实接口，且名称与口径写在同一个位置（见调度区的口径行与
 * 底部折叠说明）。后端没有的指标（超时率、一次修复率）不在这里出现。
 */
const STATUS_CODES = [10, 20, 30, 40, 50, 60, 70, 80];
/** 队列每列取几条：固定 4 条，配合固定行高，数据到达前后不改变卡片高度（CLS）。 */
const QUEUE_SIZE = 4;
/** 库存风险最多检查的配件数（避免"100 个配件 = 100 个请求"的扇出；超出时页面如实标注）。 */
const STOCK_SCAN_LIMIT = 60;
/** 库存请求并发上限：串行太慢，全并发会在首屏制造请求尖峰。 */
const STOCK_CONCURRENCY = 6;

const loading = ref(true);
const error = ref<string | null>(null);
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
const repairing = computed(() => countOf(counts.value, 40));
const ready = computed(() => countOf(counts.value, 60));
const deliveredCount = computed(() => countOf(counts.value, 70));
const leadTime = computed(() => averageLeadTimeDays(delivered.value));
const risky = computed(() => risks.value.filter((risk) => riskLevel(risk) !== "ok"));

const queue = ref<{ quote: OrderListItem[]; qc: OrderListItem[]; ready: OrderListItem[] }>({
  quote: [],
  qc: [],
  ready: []
});
const waitingQuote = computed(() => countOf(counts.value, 30));
const waitingQc = computed(() => countOf(counts.value, 50));
const waitingReady = computed(() => countOf(counts.value, 60));
const dispatchTotal = computed(() => waitingQuote.value + waitingQc.value + waitingReady.value);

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
  const results: R[] = new Array(items.length);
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
  try {
    const [countPages, recentPage, deliveredPage, partPage, quoteQueue, qcQueue, readyQueue] = await Promise.all([
      Promise.all(STATUS_CODES.map((code) => orderApi.list({ status: [code], size: 1 }))),
      orderApi.list({ size: 6 }),
      orderApi.list({ status: [70], size: 100 }),
      partApi.list({ size: 100 }),
      orderApi.list({ status: [30], size: QUEUE_SIZE }),
      orderApi.list({ status: [50], size: QUEUE_SIZE }),
      orderApi.list({ status: [60], size: QUEUE_SIZE })
    ]);
    queue.value = { quote: quoteQueue.records, qc: qcQueue.records, ready: readyQueue.records };

    counts.value = countPages.map((page, index) => ({ code: STATUS_CODES[index], count: page.total }));
    recent.value = recentPage.records;
    delivered.value = deliveredPage.records;
    parts.value = partPage.records;

    totalParts.value = partPage.total;
    const scanned = partPage.records.slice(0, STOCK_SCAN_LIMIT);
    scannedParts.value = scanned.length;
    const stocks = await mapLimit(scanned, STOCK_CONCURRENCY, (part: PartItem): Promise<PartStockView> =>
      partApi.stock(part.partId)
    );
    risks.value = scanned.map((part, index) => inventoryRisk(part, stocks[index]));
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
  <div class="page page-stack dash">
    <PageHeader
      eyebrow="运营"
      title="运营总览"
      description="先看待处理调度（谁在等下一步），再看整体面。所有数字来自实时接口，不缓存、不估算。"
    >
      <template #actions>
        <span class="refresh-time">{{ refreshedAt ? `更新于 ${refreshedAt.toLocaleTimeString("zh-CN", { hour12: false })}` : "" }}</span>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <!-- 骨架与真实布局同形：各区块高度写死，数据到达时不产生纵向位移（T-P311 / R48 的治理手段之一） -->
    <div v-if="loading" class="dash-skeleton" role="status" aria-live="polite" aria-label="正在加载运营数据">
      <div class="dash-skeleton__dispatch">
        <div v-for="index in 3" :key="index" class="sk sk--col" />
      </div>
      <div class="dash-skeleton__kpis">
        <div v-for="index in 6" :key="index" class="sk sk--kpi" />
      </div>
      <div class="dash-skeleton__grid">
        <div class="sk sk--block" />
        <div class="sk sk--block" />
      </div>
      <span class="visually-hidden">正在加载数据</span>
    </div>
    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <template v-else>
      <section class="dispatch" aria-labelledby="dispatch-title">
        <header class="dispatch__head">
          <div class="dispatch__heading">
            <h2 id="dispatch-title" class="dispatch__title">待处理调度</h2>
            <p class="dispatch__total">
              <strong>{{ dispatchTotal }}</strong> 单卡在下一步
            </p>
          </div>
          <p class="dispatch__formula">
            调度口径＝待确认 {{ waitingQuote }} ＋ 待质检 {{ waitingQc }} ＋ 待交付 {{ waitingReady }}；
            「待处理 {{ pending }}」＝诊断中 {{ diagnosing }} ＋ 待确认 {{ waitingQuote }} ＋ 待质检 {{ waitingQc }}。
            <span class="dispatch__formula-note">两个口径的成员不同，数字不相等是正常的，不是漏算。</span>
          </p>
        </header>

        <div class="dispatch__cols">
          <article class="dispatch__col">
            <div class="dispatch__col-head">
              <h3>待客户确认报价</h3>
              <span class="dispatch__count">{{ waitingQuote }}</span>
            </div>
            <ul class="dispatch__list">
              <li v-for="order in queue.quote" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="dispatch__no mono">{{ order.orderNo }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                  <span class="dispatch__time">{{ relativeTime(order.createdAt) }}</span>
                </RouterLink>
              </li>
              <li v-if="queue.quote.length === 0" class="dispatch__empty">没有待确认报价</li>
            </ul>
            <RouterLink to="/orders?status=30" class="dispatch__all">查看全部 {{ waitingQuote }} 单 →</RouterLink>
          </article>

          <article class="dispatch__col">
            <div class="dispatch__col-head">
              <h3>待质检</h3>
              <span class="dispatch__count">{{ waitingQc }}</span>
            </div>
            <ul class="dispatch__list">
              <li v-for="order in queue.qc" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="dispatch__no mono">{{ order.orderNo }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                  <span class="dispatch__time">{{ relativeTime(order.createdAt) }}</span>
                </RouterLink>
              </li>
              <li v-if="queue.qc.length === 0" class="dispatch__empty">没有待质检工单</li>
            </ul>
            <RouterLink to="/orders?status=50" class="dispatch__all">查看全部 {{ waitingQc }} 单 →</RouterLink>
          </article>

          <article class="dispatch__col">
            <div class="dispatch__col-head">
              <h3>待交付</h3>
              <span class="dispatch__count">{{ waitingReady }}</span>
            </div>
            <ul class="dispatch__list">
              <li v-for="order in queue.ready" :key="order.orderId">
                <RouterLink :to="`/orders/${order.orderId}`" class="dispatch__link">
                  <span class="dispatch__no mono">{{ order.orderNo }}</span>
                  <span class="dispatch__meta">{{ order.customerName }} · {{ order.deviceModel }}</span>
                  <span class="dispatch__time">{{ relativeTime(order.createdAt) }}</span>
                </RouterLink>
              </li>
              <li v-if="queue.ready.length === 0" class="dispatch__empty">没有待交付工单</li>
            </ul>
            <RouterLink to="/orders?status=60" class="dispatch__all">查看全部 {{ waitingReady }} 单 →</RouterLink>
          </article>
        </div>
      </section>

      <section class="kpis" aria-label="关键指标">
        <StatCard compact label="全部工单" :value="total" hint="八态合计（逐态 COUNT）" tone="neutral" />
        <StatCard compact label="待处理" :value="pending" hint="诊断中 + 待确认 + 待质检" tone="warning" />
        <StatCard compact label="维修中" :value="repairing" hint="报价已确认，正在维修" tone="primary" />
        <StatCard compact label="待交付" :value="ready" hint="质检通过或 NFF 结案" tone="success" />
        <StatCard
          compact
          label="平均交付时效"
          :value="leadTime === null ? '—' : `${leadTime} 天`"
          :hint="deliveredCount > 0 ? `基于 ${delivered.length} 个已交付样本` : '暂无已交付样本'"
          tone="neutral"
        />
        <StatCard compact label="库存告警" :value="risky.length" hint="可用量 ≤ 3 或已缺货" :tone="risky.length > 0 ? 'danger' : 'success'" />
      </section>

      <div class="dash-grid">
        <section class="card dash-grid__recent" aria-labelledby="recent-title">
          <div class="card-header">
            <div>
              <h2 id="recent-title" class="card-title">最近工单</h2>
              <p class="card-subtitle">按创建时间倒序，最多 6 条；点单号进入详情。</p>
            </div>
            <RouterLink to="/orders" class="text-link">全部工单 →</RouterLink>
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
          <section class="card" aria-labelledby="status-title">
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

          <section class="card" aria-labelledby="risk-title">
            <div class="card-header">
              <div>
                <h2 id="risk-title" class="card-title">库存风险</h2>
                <p class="card-subtitle">
                  可用量 ≤ 3 记为低库存。已扫描 {{ scannedParts }}<template v-if="totalParts > scannedParts"> / {{ totalParts }}</template> 个配件。
                </p>
              </div>
              <RouterLink to="/parts" class="text-link">配件台账 →</RouterLink>
            </div>
            <div v-if="risky.length === 0" class="card-body">
              <EmptyState icon="check" title="暂无库存告警" description="已扫描范围内所有配件可用量均高于 3。" />
            </div>
            <ul v-else class="risk-list">
              <li v-for="risk in risky" :key="risk.partId" class="risk">
                <div class="risk__main">
                  <span class="risk__name">{{ risk.name }}</span>
                  <span class="mono risk__code">{{ risk.code }}</span>
                </div>
                <span class="mono risk__num">可用 {{ risk.available }}</span>
                <StatusBadge :label="risk.available <= 0 ? '缺货' : '低库存'" :tone="risk.available <= 0 ? 'danger' : 'warning'" />
              </li>
            </ul>
          </section>
        </aside>
      </div>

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
/* ---------- 骨架（与真实布局同高） ---------- */
.dash-skeleton { display: flex; flex-direction: column; gap: var(--space-5); }
.dash-skeleton__dispatch { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-3); }
.dash-skeleton__kpis { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--space-3); }
.dash-skeleton__grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1fr); gap: var(--space-5); }
.sk { border-radius: var(--radius-md); background: linear-gradient(90deg, var(--color-surface-sunken) 25%, var(--color-bg-subtle) 37%, var(--color-surface-sunken) 63%); background-size: 400% 100%; animation: shimmer 1.4s ease infinite; }
.sk--col { height: 268px; }
.sk--kpi { height: 76px; }
.sk--block { height: 360px; }
@keyframes shimmer { 0% { background-position: 100% 50%; } 100% { background-position: 0 50%; } }
@media (prefers-reduced-motion: reduce) { .sk { animation: none; } }

/* ---------- 调度 ---------- */
.dispatch { display: flex; flex-direction: column; gap: var(--space-3); }
.dispatch__head { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--space-5); flex-wrap: wrap; }
.dispatch__heading { display: flex; align-items: baseline; gap: var(--space-3); }
.dispatch__title { margin: 0; font-size: var(--text-md); font-weight: var(--weight-semibold); letter-spacing: -0.01em; }
.dispatch__total { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__total strong { color: var(--color-text); font-size: var(--text-md); font-weight: var(--weight-semibold); margin-right: var(--space-1); }
.dispatch__formula { max-width: 62ch; color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; text-align: right; }
.dispatch__formula-note { color: var(--color-text-tertiary); }
.dispatch__cols { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-3); }
.dispatch__col {
  display: flex; flex-direction: column; gap: var(--space-2);
  padding: var(--space-3) var(--space-4) var(--space-3);
  border: var(--border-default); border-radius: var(--radius-md); background: var(--color-surface);
  min-height: 268px; /* 与骨架一致：列表 0~4 条都不改变卡片高度 */
}
.dispatch__col-head { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); }
.dispatch__col-head h3 { margin: 0; font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.dispatch__count { font-size: var(--text-lg); font-weight: var(--weight-semibold); color: var(--color-primary); font-variant-numeric: tabular-nums; }
.dispatch__list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 1px; flex: 1; }
.dispatch__link { display: grid; grid-template-columns: 1fr auto; gap: 0 var(--space-3); padding: 6px var(--space-2); border-radius: var(--radius-xs); color: var(--color-text); text-decoration: none; }
.dispatch__link:hover { background: var(--color-surface-sunken); }
.dispatch__no { font-size: var(--text-xs); color: var(--color-text); }
.dispatch__meta { grid-column: 1 / -1; font-size: 10px; color: var(--color-text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dispatch__time { font-size: 10px; color: var(--color-text-tertiary); white-space: nowrap; }
.dispatch__empty { padding: var(--space-3) var(--space-2); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.dispatch__all { margin-top: auto; padding-top: var(--space-2); border-top: var(--border-default); color: var(--color-primary); font-size: var(--text-xs); text-decoration: none; }
.dispatch__all:hover { text-decoration: underline; }

/* ---------- 指标 ---------- */
.kpis { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--space-3); }

/* ---------- 主栅格 ---------- */
.dash-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(300px, 1fr); gap: var(--space-5); align-items: start; }
.dash-grid__side { display: flex; flex-direction: column; gap: var(--space-5); min-width: 0; }
.text-link { color: var(--color-primary); font-size: var(--text-xs); white-space: nowrap; }
/* 预留"更新于 …"的宽度：文字出现时不推动右侧刷新按钮（CLS 唯一残留源） */
.refresh-time { min-width: 104px; text-align: right; color: var(--color-text-tertiary); font-size: 10px; white-space: nowrap; }
/* 预留"更新于 …"的宽度：文字出现时不推动右侧刷新按钮（CLS 唯一残留源） */
.refresh-time { min-width: 104px; text-align: right; color: var(--color-text-tertiary); font-size: 10px; white-space: nowrap; }
.table-wrap { overflow-x: auto; }
.recent-table { width: 100%; border-collapse: collapse; }
.recent-table thead th {
  padding: var(--space-2) var(--space-4); background: var(--color-surface-sunken);
  color: var(--color-text-tertiary); font-size: 10px; font-weight: var(--weight-medium);
  text-align: left; white-space: nowrap;
}
.recent-table tbody td { padding: var(--space-3) var(--space-4); border-top: var(--border-default); font-size: var(--text-xs); color: var(--color-text-secondary); white-space: nowrap; }
.recent-table tbody tr:hover { background: var(--color-surface-sunken); }
.recent-table .num { text-align: right; }
.order-link { color: var(--color-primary); text-decoration: none; }
.order-link:hover { text-decoration: underline; }
.muted-cell { color: var(--color-text-tertiary); }
.empty-cell { text-align: center; color: var(--color-text-tertiary); padding: var(--space-6); }
.warranty { font-size: 10px; }
.warranty--success { color: var(--color-success); }
.warranty--warning { color: var(--color-warning); }
.warranty--info { color: var(--color-info); }
.warranty--neutral { color: var(--color-text-tertiary); }

/* ---------- 库存 ---------- */
.risk-list { display: flex; flex-direction: column; }
.risk { display: flex; align-items: center; gap: var(--space-3); padding: var(--space-3) var(--space-5); border-top: var(--border-default); flex-wrap: wrap; }
.risk__main { display: flex; flex-direction: column; min-width: 0; flex: 1; }
.risk__name { font-size: var(--text-xs); color: var(--color-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.risk__code { color: var(--color-text-tertiary); font-size: 10px; }
.risk__num { color: var(--color-text-secondary); font-size: var(--text-xs); }

/* ---------- 口径折叠 ---------- */
.metrics-doc { padding: var(--space-3) var(--space-5); }
.metrics-doc__summary { cursor: pointer; color: var(--color-text-secondary); font-size: var(--text-xs); font-weight: var(--weight-medium); }
.metrics-doc__summary:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 2px; border-radius: var(--radius-xs); }
.definitions { display: grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap: var(--space-4); margin: var(--space-4) 0 0; }
.definitions dt { color: var(--color-text-tertiary); font-size: 10px; }
.definitions dd { margin: var(--space-1) 0 0; color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.7; }
code { background: var(--color-surface-sunken); color: var(--color-text-secondary); padding: 1px 4px; border-radius: var(--radius-xs); font-size: 10px; }

/* ---------- 响应式 ---------- */
@media (max-width: 1280px) {
  .kpis { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .dash-skeleton__kpis { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .dash-grid { grid-template-columns: 1fr; }
  .dash-skeleton__grid { grid-template-columns: 1fr; }
}
@media (max-width: 900px) {
  .dispatch__cols { grid-template-columns: 1fr; }
  .dispatch__col { min-height: auto; }
  .dispatch__formula { text-align: left; max-width: none; }
  .dash-skeleton__dispatch { grid-template-columns: 1fr; }
  .sk--col { height: 180px; }
}
@media (max-width: 720px) {
  .kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dash-skeleton__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .recent-table thead th:nth-child(5), .recent-table tbody td:nth-child(5) { display: none; }
}
</style>
