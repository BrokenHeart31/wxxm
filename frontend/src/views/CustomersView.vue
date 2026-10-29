<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { masterDataApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { CustomerItem } from "@/api/types";
import { formatDateTime } from "@/utils/format";
import AppButton from "@/components/ui/AppButton.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import FilterBar from "@/components/ui/FilterBar.vue";
import FormField from "@/components/ui/FormField.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

const columns: TableColumn[] = [
  { key: "name", label: "客户", width: "180px" },
  { key: "phone", label: "手机号（脱敏）", width: "160px" },
  { key: "type", label: "类型", width: "90px" },
  { key: "createdAt", label: "建档时间", width: "170px" }
];

const keyword = ref("");
const phone = ref("");
const page = ref(1);
const size = ref(20);
const records = ref<CustomerItem[]>([]);
const total = ref(0);
const pages = ref(0);
const loading = ref(true);
const error = ref<string | null>(null);
const forbidden = ref(false);

const hasFilters = computed(() => keyword.value.trim() !== "" || phone.value.trim() !== "");

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  forbidden.value = false;
  try {
    const result = await masterDataApi.customers({
      current: page.value,
      size: size.value,
      keyword: keyword.value.trim() || undefined,
      phone: phone.value.trim() || undefined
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

function apply(): void {
  page.value = 1;
  void load();
}

function reset(): void {
  keyword.value = "";
  phone.value = "";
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
    <PageHeader eyebrow="业务" title="客户档案" description="按姓名模糊或手机号精确检索。手机号出网一律脱敏（服务端处理），页面不存明文。">
      <template #actions>
        <span class="result-count">共 <strong class="mono">{{ total }}</strong> 位</span>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <FilterBar label="客户筛选" @submit="apply">
      <FormField label="客户姓名" for-id="customer-keyword">
        <input id="customer-keyword" v-model="keyword" class="control" placeholder="模糊匹配 name" />
      </FormField>
      <FormField label="手机号" for-id="customer-phone">
        <input id="customer-phone" v-model="phone" class="control" inputmode="tel" placeholder="精确匹配，11 位" />
      </FormField>
      <template #actions>
        <AppButton variant="ghost" @click="reset">重置</AppButton>
        <AppButton type="submit" variant="primary" icon="search" :loading="loading">查询</AppButton>
      </template>
    </FilterBar>

    <div v-if="forbidden" class="card">
      <EmptyState icon="shield" title="无权查看客户" description="当前账号缺少 customer:read；客户主体也不能访问员工端客户检索。" />
    </div>

    <DataTable
      v-else
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && records.length === 0"
      :empty-title="hasFilters ? '没有匹配的客户' : '还没有客户档案'"
      empty-description="客户在建单时按手机号复用，不重复建档。"
      caption="客户档案列表"
      @retry="load"
    >
      <tr v-for="customer in records" :key="customer.customerId">
        <th scope="row">{{ customer.name }}</th>
        <td class="mono">{{ customer.phoneMasked }}</td>
        <td><StatusBadge :label="customer.type === 2 ? '企业' : '个人'" tone="neutral" :dot="false" /></td>
        <td class="mono">{{ formatDateTime(customer.createdAt) }}</td>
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
.result-count { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.result-count strong { color: var(--color-text); }
.control { height: 34px; padding: 0 var(--space-3); border: 1px solid var(--color-border-strong); border-radius: var(--radius-sm); background: var(--color-surface); min-width: 200px; }
.control:focus { outline: none; border-color: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
</style>