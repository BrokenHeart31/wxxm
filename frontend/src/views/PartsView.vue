<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { partApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { PartItem, PartStockView } from "@/api/types";
import { formatDateTime, formatMoney } from "@/utils/format";
import { riskLevel, type InventoryRisk } from "@/utils/dashboard";
import AppButton from "@/components/ui/AppButton.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import FilterBar from "@/components/ui/FilterBar.vue";
import FormField from "@/components/ui/FormField.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

interface PartRow {
  part: PartItem;
  stock: PartStockView | null;
  risk: InventoryRisk | null;
}

const columns: TableColumn[] = [
  { key: "code", label: "编码", width: "150px" },
  { key: "name", label: "名称", width: "160px" },
  { key: "unit", label: "单位", width: "70px" },
  { key: "price", label: "参考价", width: "100px", align: "right" },
  { key: "onHand", label: "在手", width: "90px", align: "right" },
  { key: "reserved", label: "预留", width: "90px", align: "right" },
  { key: "available", label: "可用", width: "100px", align: "right" },
  { key: "risk", label: "库存状态", width: "110px" },
  { key: "status", label: "主数据", width: "90px" }
];

const keyword = ref("");
const status = ref<"" | "0" | "1">("");
const page = ref(1);
const size = ref(20);
const rows = ref<PartRow[]>([]);
const total = ref(0);
const pages = ref(0);
const loading = ref(true);
const error = ref<string | null>(null);
const forbidden = ref(false);
const stockError = ref<string | null>(null);

const hasFilters = computed(() => keyword.value.trim() !== "" || status.value !== "");

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  stockError.value = null;
  forbidden.value = false;
  try {
    const result = await partApi.list({
      current: page.value,
      size: size.value,
      keyword: keyword.value.trim() || undefined,
      status: status.value === "" ? undefined : Number(status.value)
    });
    const stocks = await Promise.all(result.records.map((part) => partApi.stock(part.partId)));
    rows.value = result.records.map((part, index) => {
      const stock = stocks[index];
      const risk = stock
        ? {
            partId: part.partId,
            code: part.code,
            name: part.name,
            unit: part.unit,
            onHand: Number(stock.qtyOnHand),
            reserved: Number(stock.qtyReserved),
            available: Number(stock.available),
            initialized: stock.stockInitialized
          }
        : null;
      return { part, stock, risk };
    });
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

function apply(): void {
  page.value = 1;
  void load();
}

function reset(): void {
  keyword.value = "";
  status.value = "";
  page.value = 1;
  void load();
}

function changePage(next: number): void {
  page.value = next;
  void load();
}

function changeSize(next: number): void {
  size.value = next;
  page.value = 1;
  void load();
}

onMounted(load);
</script>

<template>
  <div class="page page-stack">
    <PageHeader eyebrow="业务" title="配件库存" description="配件主数据与当前网点库存余额。可用量由服务端计算，前端不自行相减。">
      <template #actions>
        <span class="result-count">共 <strong class="mono">{{ total }}</strong> 种</span>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <FilterBar label="配件筛选" @submit="apply">
      <FormField label="编码 / 名称" for-id="part-keyword">
        <input id="part-keyword" v-model="keyword" class="control" placeholder="模糊匹配 code 或 name" />
      </FormField>
      <FormField label="主数据状态" for-id="part-status">
        <select id="part-status" v-model="status" class="control">
          <option value="">全部</option>
          <option value="1">启用</option>
          <option value="0">停用</option>
        </select>
      </FormField>
      <template #actions>
        <AppButton variant="ghost" @click="reset">重置</AppButton>
        <AppButton type="submit" variant="primary" icon="search" :loading="loading">查询</AppButton>
      </template>
    </FilterBar>

    <div v-if="forbidden" class="card">
      <EmptyState icon="shield" title="无权查看库存" description="当前账号缺少 part:read，或不在该网点数据范围内。" />
    </div>

    <DataTable
      v-else
      :columns="columns"
      :loading="loading"
      :error="error ?? stockError"
      :empty="!loading && !error && rows.length === 0"
      :empty-title="hasFilters ? '没有匹配的配件' : '还没有配件主数据'"
      empty-description="配件主数据由种子/管理员维护；库存行不存在时显示为 0 且标记未初始化。"
      caption="配件库存列表"
      @retry="load"
    >
      <tr v-for="row in rows" :key="row.part.partId">
        <th scope="row" class="mono">{{ row.part.code }}</th>
        <td>{{ row.part.name }}</td>
        <td>{{ row.part.unit }}</td>
        <td class="num mono">{{ formatMoney(row.part.refPrice) }}</td>
        <td class="num mono">{{ row.stock?.qtyOnHand ?? "—" }}</td>
        <td class="num mono">{{ row.stock?.qtyReserved ?? "—" }}</td>
        <td class="num mono strong">{{ row.stock?.available ?? "—" }}</td>
        <td>
          <StatusBadge
            v-if="row.risk"
            :label="riskLevel(row.risk) === 'danger' ? '缺货' : riskLevel(row.risk) === 'warning' ? '低库存' : '正常'"
            :tone="riskLevel(row.risk) === 'danger' ? 'danger' : riskLevel(row.risk) === 'warning' ? 'warning' : 'success'"
          />
          <span v-else class="muted">未初始化</span>
        </td>
        <td>
          <StatusBadge :label="row.part.status === 1 ? '启用' : '停用'" :tone="row.part.status === 1 ? 'success' : 'neutral'" />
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

    <section class="card boundary">
      <div class="card-header"><h2 class="card-title">能力边界</h2></div>
      <div class="card-body">
        <dl class="boundary__defs">
          <div>
            <dt>已接入</dt>
            <dd><code>GET /api/parts</code> 主数据分页、<code>GET /api/parts/{id}/stock</code> 当前网点余额。</dd>
          </div>
          <div>
            <dt>未开放</dt>
            <dd>库存流水查询（无 <code>GET /parts/{id}/txns</code> 端点）、预留/消耗/退回/释放的写操作入口（API 已实现，页面写操作归后续任务）。</dd>
          </div>
          <div>
            <dt>库存口径</dt>
            <dd>可用量 = 服务端返回的 <code>available</code>；页面不做客户端重算，避免与服务端出现第二套真相。</dd>
          </div>
          <div v-if="rows.length > 0">
            <dt>最近更新</dt>
            <dd>{{ rows[0]?.stock?.updatedAt ? formatDateTime(rows[0].stock.updatedAt) : "—" }}</dd>
          </div>
        </dl>
      </div>
    </section>
  </div>
</template>

<style scoped>
.result-count { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.result-count strong { color: var(--color-text); }
.control { height: 34px; padding: 0 var(--space-3); border: 1px solid var(--color-border-strong); border-radius: var(--radius-sm); background: var(--color-surface); min-width: 180px; }
.control:focus { outline: none; border-color: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
.num { text-align: right; }
.strong { color: var(--color-text); font-weight: var(--weight-medium); }
.boundary__defs { display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr)); gap: var(--space-5); margin: 0; }
.boundary__defs dt { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.boundary__defs dd { margin: var(--space-1) 0 0; color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.7; }
code { background: var(--color-surface-sunken); padding: 1px 4px; border-radius: var(--radius-xs); font-size: 10px; }
</style>
