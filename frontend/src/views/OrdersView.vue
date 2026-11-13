<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";
import { orderApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { OrderListItem } from "@/api/types";
import { formatDate, formatDateTime, warrantyLabel } from "@/utils/format";
import { ORDER_STATUS_LIST, statusMeta } from "@/utils/orderStatus";
import { useAuthStore } from "@/stores/auth";
import AppButton from "@/components/ui/AppButton.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import FilterBar from "@/components/ui/FilterBar.vue";
import FormField from "@/components/ui/FormField.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";
import OrderCreateDrawer from "@/components/domain/OrderCreateDrawer.vue";
import OrderImportDrawer from "@/components/domain/OrderImportDrawer.vue";

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();

const canCreate = computed(() => auth.hasPerm("order:create"));
const createOpen = ref(false);
const importOpen = ref(false);

const columns: TableColumn[] = [
  { key: "orderNo", label: "工单号", width: "170px" },
  { key: "status", label: "状态", width: "120px" },
  { key: "customer", label: "客户", width: "150px" },
  { key: "device", label: "设备", width: "220px" },
  { key: "warranty", label: "保修", width: "80px" },
  { key: "createdAt", label: "创建时间", width: "150px" },
  { key: "deliveredAt", label: "交付时间", width: "150px" },
  { key: "actions", label: "操作", width: "80px", align: "right" }
];

const filters = reactive({
  statuses: [] as number[],
  orderNo: "",
  deviceSn: "",
  createdFrom: "",
  createdTo: ""
});

const page = ref(1);
const size = ref(20);
const records = ref<OrderListItem[]>([]);
const total = ref(0);
const pages = ref(0);
const loading = ref(true);
const error = ref<string | null>(null);
const forbidden = ref(false);

const hasFilters = computed(
  () =>
    filters.statuses.length > 0 ||
    filters.orderNo.trim() !== "" ||
    filters.deviceSn.trim() !== "" ||
    filters.createdFrom !== "" ||
    filters.createdTo !== ""
);

function toggleStatus(code: number): void {
  const index = filters.statuses.indexOf(code);
  if (index >= 0) {
    filters.statuses.splice(index, 1);
  } else {
    filters.statuses.push(code);
  }
}

function clearFilters(): void {
  filters.statuses = [];
  filters.orderNo = "";
  filters.deviceSn = "";
  filters.createdFrom = "";
  filters.createdTo = "";
  applyFilters();
}

function readQuery(): void {
  const query = route.query;
  const rawStatus = query.status;
  const list = Array.isArray(rawStatus) ? rawStatus : rawStatus ? [rawStatus] : [];
  filters.statuses = list
    .map((value) => Number(value))
    .filter((value) => Number.isInteger(value) && ORDER_STATUS_LIST.some((status) => status.code === value));
  filters.orderNo = typeof query.orderNo === "string" ? query.orderNo : "";
  filters.deviceSn = typeof query.deviceSn === "string" ? query.deviceSn : "";
  filters.createdFrom = typeof query.createdFrom === "string" ? query.createdFrom : "";
  filters.createdTo = typeof query.createdTo === "string" ? query.createdTo : "";
  page.value = Math.max(1, Number(query.page ?? 1) || 1);
  const requestedSize = Number(query.size ?? 20) || 20;
  size.value = [10, 20, 50].includes(requestedSize) ? requestedSize : 20;
}

function buildQuery(): Record<string, string | string[]> {
  const query: Record<string, string | string[]> = { page: String(page.value), size: String(size.value) };
  if (filters.statuses.length > 0) {
    query.status = filters.statuses.map(String);
  }
  if (filters.orderNo.trim()) {
    query.orderNo = filters.orderNo.trim();
  }
  if (filters.deviceSn.trim()) {
    query.deviceSn = filters.deviceSn.trim();
  }
  if (filters.createdFrom) {
    query.createdFrom = filters.createdFrom;
  }
  if (filters.createdTo) {
    query.createdTo = filters.createdTo;
  }
  return query;
}

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  forbidden.value = false;
  try {
    const result = await orderApi.list({
      current: page.value,
      size: size.value,
      status: filters.statuses.length > 0 ? filters.statuses : undefined,
      orderNo: filters.orderNo.trim() || undefined,
      deviceSn: filters.deviceSn.trim() || undefined,
      createdFrom: filters.createdFrom ? `${filters.createdFrom}T00:00:00` : undefined,
      createdTo: filters.createdTo ? `${filters.createdTo}T23:59:59` : undefined
    });
    records.value = result.records;
    total.value = result.total;
    pages.value = result.pages;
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

function queryKey(query: Record<string, unknown>): string {
  const params = new URLSearchParams();
  for (const key of Object.keys(query).sort()) {
    const value = query[key];
    if (Array.isArray(value)) {
      for (const item of value) params.append(key, String(item));
    } else if (value !== undefined && value !== null && value !== "") {
      params.append(key, String(value));
    }
  }
  return params.toString();
}

function applyFilters(): void {
  page.value = 1;
  const query = buildQuery();
  if (queryKey(query) === queryKey(route.query)) {
    void load();
    return;
  }
  void router.replace({ name: "orders", query });
}

function changePage(next: number): void {
  if (next === page.value) return;
  page.value = next;
  void router.replace({ name: "orders", query: buildQuery() });
}

function changeSize(next: number): void {
  size.value = next;
  page.value = 1;
  void router.replace({ name: "orders", query: buildQuery() });
}

onMounted(() => {
  readQuery();
  void load();
});

watch(
  () => route.query,
  () => {
    if (route.name !== "orders") return;
    readQuery();
    void load();
  }
);
</script>

<template>
  <div class="page page-stack">
    <PageHeader eyebrow="业务" title="维修工单" description="接受理、检测、报价、维修、质检到交付的全流程登记；固定按创建时间倒序。">
      <template #actions>
        <span class="result-count">共 <strong class="mono">{{ total }}</strong> 单</span>
        <template v-if="canCreate">
          <AppButton variant="secondary" icon="upload" @click="importOpen = true">导入</AppButton>
          <AppButton variant="primary" icon="plus" @click="createOpen = true">新建维修单</AppButton>
        </template>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <OrderCreateDrawer :open="createOpen" :can-create="canCreate" @close="createOpen = false" @created="load" />
    <OrderImportDrawer :open="importOpen" :can-create="canCreate" @close="importOpen = false" @imported="load" />

    <FilterBar label="工单筛选" @submit="applyFilters">
      <div class="status-filter">
        <span class="status-filter__label">状态</span>
        <div class="status-filter__chips" role="group" aria-label="按状态筛选">
          <button
            type="button"
            class="chip"
            :class="{ 'chip--active': filters.statuses.length === 0 }"
            :aria-pressed="filters.statuses.length === 0"
            @click="filters.statuses = []"
          >
            全部
          </button>
          <button
            v-for="status in ORDER_STATUS_LIST"
            :key="status.code"
            type="button"
            class="chip"
            :class="{ 'chip--active': filters.statuses.includes(status.code) }"
            :aria-pressed="filters.statuses.includes(status.code)"
            @click="toggleStatus(status.code)"
          >
            <span class="dot" aria-hidden="true" />
            {{ status.label }}
          </button>
        </div>
      </div>

      <FormField label="工单号" for-id="filter-order-no">
        <input id="filter-order-no" v-model="filters.orderNo" class="control" placeholder="精确/模糊匹配 orderNo" />
      </FormField>
      <FormField label="设备序列号" for-id="filter-sn">
        <input id="filter-sn" v-model="filters.deviceSn" class="control" placeholder="设备 SN" />
      </FormField>
      <FormField label="创建时间起" for-id="filter-from">
        <input id="filter-from" v-model="filters.createdFrom" class="control" type="date" />
      </FormField>
      <FormField label="创建时间止" for-id="filter-to">
        <input id="filter-to" v-model="filters.createdTo" class="control" type="date" />
      </FormField>

      <template #actions>
        <AppButton variant="ghost" :disabled="loading" @click="clearFilters">重置</AppButton>
        <AppButton type="submit" variant="primary" icon="search" :loading="loading">查询</AppButton>
      </template>
    </FilterBar>

    <div v-if="forbidden" class="card">
      <EmptyState icon="shield" title="无权查看这些工单" description="当前账号不在该网点数据范围内。前端隐藏入口不等于接口授权，越权请求会被后端拒绝（403）。" />
    </div>

    <DataTable
      v-else
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && records.length === 0"
      :empty-title="hasFilters ? '没有匹配的工单' : '还没有工单'"
      :empty-description="hasFilters ? '尝试调整状态或时间范围；筛选条件会同步到地址栏。' : '工单由客服在受理入口创建；当前环境尚未导入演示数据时会为空。'"
      caption="维修工单列表"
      :skeleton-rows="size"
      @retry="load"
    >
      <template #toolbar>
        <div class="active-filters">
          <span v-for="code in filters.statuses" :key="code" class="active-filter">
            {{ statusMeta(code).label }}
            <button type="button" :aria-label="`移除 ${statusMeta(code).label} 筛选`" @click="toggleStatus(code)">×</button>
          </span>
          <span v-if="filters.orderNo" class="active-filter">单号：{{ filters.orderNo }}</span>
          <span v-if="filters.deviceSn" class="active-filter">SN：{{ filters.deviceSn }}</span>
          <span v-if="!hasFilters" class="muted">未设置筛选条件</span>
        </div>
      </template>

      <template #empty-action>
        <AppButton v-if="hasFilters" variant="secondary" @click="clearFilters">清除筛选</AppButton>
      </template>

      <tr v-for="order in records" :key="order.orderId">
        <th scope="row">
          <RouterLink :to="`/orders/${order.orderId}`" class="order-link mono">{{ order.orderNo }}</RouterLink>
        </th>
        <td><StatusBadge :label="statusMeta(order.statusCode).label" :tone="statusMeta(order.statusCode).tone" /></td>
        <td>
          <div class="cell-stack">
            <span>{{ order.customerName }}</span>
            <span class="cell-sub mono">{{ order.customerPhoneMasked }}</span>
          </div>
        </td>
        <td>
          <div class="cell-stack">
            <span>{{ order.deviceBrand }} {{ order.deviceModel }}</span>
            <span class="cell-sub mono">{{ order.deviceSn }}</span>
          </div>
        </td>
        <td>
          <span class="warranty" :class="`warranty--${warrantyLabel(order.warrantyStatus).tone}`">
            {{ warrantyLabel(order.warrantyStatus).label }}
          </span>
        </td>
        <td class="mono cell-time">{{ formatDateTime(order.createdAt) }}</td>
        <td class="mono cell-time">{{ order.deliveredAt ? formatDate(order.deliveredAt) : "—" }}</td>
        <td class="cell-actions">
          <RouterLink :to="`/orders/${order.orderId}`" class="row-action">查看</RouterLink>
        </td>
      </tr>

      <template #footer>
        <PaginationBar
          :current="page"
          :size="size"
          :total="total"
          :pages="pages"
          @update:page="changePage"
          @update:size="changeSize"
        />
      </template>
    </DataTable>
  </div>
</template>

<style scoped>
/* 固定最小宽度：总数从 0 变 306 时不会把右侧按钮挤走（R48 的位移源之一） */
.result-count { min-width: 96px; text-align: right; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.result-count strong { color: var(--color-text); }
.status-filter { display: flex; flex-direction: column; gap: var(--space-2); flex-basis: 100%; }
.status-filter__label { color: var(--color-text-secondary); font-size: var(--text-xs); font-weight: var(--weight-medium); }
.status-filter__chips { display: flex; flex-wrap: wrap; gap: var(--space-2); }
.chip {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  height: 28px;
  padding: 0 var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.chip:hover { border-color: var(--color-border-strong); background: var(--color-surface-sunken); }
.chip--active { border-color: var(--color-primary-soft-border); background: var(--color-primary-soft); color: var(--color-primary); }
.chip .dot { background: currentColor; }
.control { min-width: 160px; }
.active-filters { display: flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; font-size: var(--text-xs); }
.active-filter { display: inline-flex; align-items: center; gap: var(--space-2); padding: 1px var(--space-2); border: 1px solid var(--color-border); border-radius: var(--radius-xs); color: var(--color-text-secondary); }
.active-filter button { border: none; background: transparent; color: var(--color-text-tertiary); padding: 0 2px; }
.active-filter button:hover { color: var(--color-danger); }
.order-link { color: var(--color-primary); font-size: var(--text-sm); }
.cell-stack { display: flex; flex-direction: column; gap: 1px; }
.cell-sub { color: var(--color-text-tertiary); font-size: 10px; }
.cell-time { color: var(--color-text-secondary); font-size: var(--text-xs); white-space: nowrap; }
.cell-actions { text-align: right; }
.row-action { font-size: var(--text-xs); }
.warranty { font-size: var(--text-xs); }
.warranty--success { color: var(--color-success); }
.warranty--warning { color: var(--color-warning); }
.warranty--info { color: var(--color-info); }
.warranty--neutral { color: var(--color-text-tertiary); }
</style>