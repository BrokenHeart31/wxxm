<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import AppModal from "@/components/ui/AppModal.vue";
import { useAuthStore } from "@/stores/auth";
import { useRoute, useRouter } from "vue-router";
import { partApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { PartItem, PartStockView } from "@/api/types";
import { deviceKindLabel, deviceKindLabels, type DeviceKind } from "@/utils/deviceKind";
import { partFitLabel } from "@/utils/partFit";
import { formatMoney } from "@/utils/format";
import { riskLevel, type InventoryRisk } from "@/utils/dashboard";
import AppButton from "@/components/ui/AppButton.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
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
  { key: "kind", label: "设备类型", width: "110px" },
  { key: "category", label: "配件子类", width: "110px" },
  { key: "compatibility", label: "型号适配", width: "150px" },
  { key: "unit", label: "单位", width: "70px" },
  { key: "price", label: "参考价", width: "100px", align: "right" },
  { key: "onHand", label: "在手", width: "90px", align: "right" },
  { key: "reserved", label: "预留", width: "90px", align: "right" },
  { key: "available", label: "可用", width: "100px", align: "right" },
  { key: "risk", label: "库存状态", width: "110px" },
  { key: "status", label: "主数据", width: "90px" }
];

const route = useRoute();
const keyword = ref(typeof route.query.keyword === "string" ? route.query.keyword.slice(0, 64) : "");
const status = ref<"" | "0" | "1">("");
const deviceKind = ref<DeviceKind | "">("");
const category = ref("");
const page = ref(1);
const size = ref(20);
const rows = ref<PartRow[]>([]);
const total = ref(0);
const pages = ref(0);
const loading = ref(true);
const error = ref<string | null>(null);
const router = useRouter();
const stockError = ref<string | null>(null);

const hasFilters = computed(() => keyword.value.trim() !== "" || status.value !== "" || deviceKind.value !== "" || category.value.trim() !== "");

let loadVersion = 0;
async function load(): Promise<void> {
  const requestId = ++loadVersion;
  loading.value = true;
  error.value = null;
  stockError.value = null;
  try {
    const result = await partApi.list({
      current: page.value,
      size: size.value,
      keyword: keyword.value.trim() || undefined,
      deviceKind: deviceKind.value || undefined,
      category: category.value.trim() || undefined,
      status: status.value === "" ? undefined : Number(status.value)
    });
    if (requestId !== loadVersion) return;
    let stocks = new Map<number, PartStockView>();
    try {
      stocks = await partApi.stocks(result.records.map((part) => part.partId));
    } catch (ex) {
      if (requestId !== loadVersion) return;
      if (ex instanceof ForbiddenError) throw ex;
      stockError.value = "库存暂时无法读取";
    }
    if (requestId !== loadVersion) return;
    rows.value = result.records.map((part) => {
      const stock = stocks.get(part.partId) ?? null;
      const risk = stock?.stockInitialized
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
    if (requestId !== loadVersion) return;
    if (ex instanceof ForbiddenError) {
      await router.replace({ name: "workspace-home" });
    } else {
      error.value = errorMessage(ex, { operation: "查询配件库存" });
    }
  } finally {
    if (requestId === loadVersion) loading.value = false;
  }
}

function apply(): void {
  page.value = 1;
  void load();
}

function reset(): void {
  keyword.value = "";
  deviceKind.value = "";
  category.value = "";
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

const auth = useAuthStore();
const canReceive = computed(() => auth.hasPerm("part:issue") && auth.hasPerm("part:read") &&
  auth.roles.some((role) => role === "ADMIN" || role === "WH"));
const dialog = ref(false);
const activePart = ref<PartItem | null>(null);
const saving = ref(false);
const receiptError = ref("");
const confirmation = ref("");
const newLine = () => ({
  code: "", receiptNo: "", qty: "", unit: "件", refPrice: "", deviceKind: "", category: "", name: "",
  compatibleBrand: "", compatibleModel: ""
});
const line = ref(newLine());
let lastAttempt = "";
let attemptKey = "";

function openReceipt(part: PartItem | null): void {
  line.value = { ...newLine(), code: part?.code ?? "" };
  activePart.value = part;
  receiptError.value = "";
  confirmation.value = "";
  dialog.value = true;
}

async function receive(): Promise<void> {
  if (saving.value || !canReceive.value) return;
  saving.value = true;
  receiptError.value = "";
  try {
    const { code, receiptNo, qty } = line.value;
    const body = activePart.value ? { code, receiptNo, qty } : { ...line.value };
    const attempt = JSON.stringify(body);
    if (attempt !== lastAttempt) {
      attemptKey = crypto.randomUUID();
      lastAttempt = attempt;
    }
    const result = await partApi.receive(body, attemptKey);
    lastAttempt = "";
    dialog.value = false;
    confirmation.value = `已入库 · ${result.receiptNo} · ${code} 在手 ${result.qtyOnHand} ${activePart.value?.unit ?? line.value.unit}`;
    keyword.value = code;
    deviceKind.value = "";
    category.value = "";
    status.value = "";
    apply();
  } catch (ex) {
    receiptError.value = errorMessage(ex, { operation: "登记入库" });
  } finally {
    saving.value = false;
  }
}

onMounted(load);
</script>

<template>
  <div class="page page-stack">
    <PageHeader title="配件库存" description="当前网点库存">
      <template #actions>
        <AppButton v-if="canReceive" variant="primary" icon="plus" @click="openReceipt(null)">新品入库</AppButton>
        <span class="result-count">共 <strong class="mono">{{ total }}</strong> 种</span>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <p v-if="confirmation" role="status">{{ confirmation }}</p>
    <FilterBar label="配件筛选" @submit="apply">
      <FormField label="编码 / 名称" for-id="part-keyword">
        <input id="part-keyword" v-model="keyword" class="control" placeholder="配件名称、编码或子类" />
      </FormField>
      <FormField label="设备类型" for-id="part-device-kind">
        <select id="part-device-kind" v-model="deviceKind" class="control">
          <option value="">全部类型</option>
          <option v-for="(label, value) in deviceKindLabels" :key="value" :value="value">{{ label }}</option>
        </select>
      </FormField>
      <FormField label="配件子类" for-id="part-category">
        <input id="part-category" v-model="category" class="control" maxlength="32" placeholder="如电池、充电接口" />
      </FormField>
      <FormField label="配件状态" for-id="part-status">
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

    <div v-if="stockError" role="alert">
      {{ stockError }} <AppButton variant="ghost" size="sm" @click="load">重试</AppButton>
    </div>
    <DataTable
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && rows.length === 0"
      :empty-title="hasFilters ? '没有匹配的配件' : '暂无配件'"
      :empty-description="hasFilters ? '请调整筛选条件。' : canReceive ? '收到配件后，选择新品入库。' : '仓管登记入库后即可查看。'"
      caption="配件库存列表"
      @retry="load"
    >
      <tr v-for="row in rows" :key="row.part.partId">
        <th scope="row" class="mono">{{ row.part.code }}</th>
        <td>
          {{ row.part.name }}
          <AppButton v-if="canReceive && row.part.status === 1" variant="ghost" size="sm" @click="openReceipt(row.part)">补货</AppButton>
        </td>
        <td>{{ row.part.deviceKind ? deviceKindLabel(row.part.deviceKind) : "待整理" }}</td>
        <td>{{ row.part.category ?? "待整理" }}</td>
        <td>{{ partFitLabel(row.part) }}</td>
        <td>{{ row.part.unit }}</td>
        <td class="num mono">{{ formatMoney(row.part.refPrice) }}</td>
        <td class="num mono">{{ row.stock?.stockInitialized ? row.stock.qtyOnHand : "—" }}</td>
        <td class="num mono">{{ row.stock?.stockInitialized ? row.stock.qtyReserved : "—" }}</td>
        <td class="num mono strong">{{ row.stock?.stockInitialized ? row.stock.available : "—" }}</td>
        <td>
          <StatusBadge
            v-if="row.risk"
            :label="riskLevel(row.risk) === 'danger' ? '缺货' : riskLevel(row.risk) === 'warning' ? '低库存' : '正常'"
            :tone="riskLevel(row.risk) === 'danger' ? 'danger' : riskLevel(row.risk) === 'warning' ? 'warning' : 'success'"
          />
          <span v-else class="muted">{{ row.stock ? "未建账" : "暂不可用" }}</span>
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

    <AppModal :open="dialog" :title="activePart ? '配件补货' : '新品入库'" @close="!saving && (dialog = false)">
      <form id="receipt-form" class="receipt" @submit.prevent="receive">
        <p v-if="activePart" class="wide">{{ activePart.name }} · {{ activePart.code }}</p>
        <FormField label="入库单号" for-id="receipt-no">
          <input id="receipt-no" v-model.trim="line.receiptNo" class="control" maxlength="64" required />
        </FormField>
        <FormField :label="activePart ? '入库数量（' + activePart.unit + '）' : '入库数量'" for-id="receipt-qty">
          <input id="receipt-qty" v-model.trim="line.qty" class="control" inputmode="decimal" maxlength="13" required />
        </FormField>
        <template v-if="!activePart">
          <FormField label="配件编码" for-id="receipt-code">
            <input id="receipt-code" v-model.trim="line.code" class="control" maxlength="64" required />
          </FormField>
          <FormField label="配件名称" for-id="receipt-name">
            <input id="receipt-name" v-model.trim="line.name" class="control" maxlength="128" required />
          </FormField>
          <FormField label="设备类型" for-id="receipt-kind">
            <select id="receipt-kind" v-model="line.deviceKind" class="control" required>
              <option disabled value="">请选择</option>
              <option v-for="(label, value) in deviceKindLabels" :key="value" :value="value">{{ label }}</option>
            </select>
          </FormField>
          <FormField label="配件子类" for-id="receipt-category">
            <input id="receipt-category" v-model.trim="line.category" class="control" maxlength="32" required />
          </FormField>
          <FormField label="参考价（元）" for-id="receipt-price">
            <input id="receipt-price" v-model.trim="line.refPrice" class="control" inputmode="decimal" maxlength="9" required />
          </FormField>
          <FormField label="单位" for-id="receipt-unit">
            <input id="receipt-unit" v-model.trim="line.unit" class="control" maxlength="16" required />
          </FormField>
          <FormField label="适配品牌（选填）" for-id="receipt-brand">
            <input id="receipt-brand" v-model.trim="line.compatibleBrand" class="control" maxlength="64" :required="!!line.compatibleModel" />
          </FormField>
          <FormField label="适配型号（选填）" for-id="receipt-model">
            <input id="receipt-model" v-model.trim="line.compatibleModel" class="control" maxlength="64" :required="!!line.compatibleBrand" />
          </FormField>
        </template>
        <p v-if="receiptError" class="wide" role="alert">{{ receiptError }}</p>
      </form>
      <template #footer>
        <AppButton variant="ghost" :disabled="saving" @click="dialog = false">取消</AppButton>
        <AppButton form="receipt-form" type="submit" variant="primary" :loading="saving">确认入库</AppButton>
      </template>
    </AppModal>
  </div>
</template>

<style scoped>
.receipt { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); }
.receipt .control { width: 100%; min-width: 0; }
.wide { grid-column: 1 / -1; }
.receipt [role="alert"] { color: var(--color-danger); }
@media (max-width: 560px) { .receipt { grid-template-columns: minmax(0, 1fr); } }
.result-count { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.result-count strong { color: var(--color-text); }
.control { min-width: 180px; }
.num { text-align: right; white-space: nowrap; }
.strong { color: var(--color-text); font-weight: var(--weight-medium); }
</style>
