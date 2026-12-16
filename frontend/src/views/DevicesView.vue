<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useAuthStore } from "@/stores/auth";
import { useRoute, useRouter } from "vue-router";
import { masterDataApi } from "@/api/endpoints";
import { ForbiddenError, errorMessage } from "@/api/errors";
import type { DeviceItem } from "@/api/types";
import { formatDate } from "@/utils/format";
import { deviceKindLabel } from "@/utils/deviceKind";
import AppButton from "@/components/ui/AppButton.vue";
import AppModal from "@/components/ui/AppModal.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import FilterBar from "@/components/ui/FilterBar.vue";
import FormField from "@/components/ui/FormField.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import Device3DPanel from "@/components/domain/Device3DPanel.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";

const columns: TableColumn[] = [
  { key: "brand", label: "品牌", width: "110px" },
  { key: "model", label: "型号", width: "180px" },
  { key: "kind", label: "设备类型", width: "110px" },
  { key: "sn", label: "序列号", width: "200px" },
  { key: "customer", label: "客户编号", width: "110px", align: "right" },
  { key: "purchase", label: "购买日期", width: "130px" },
  { key: "channel", label: "购买渠道", width: "150px" },
  { key: "warranty", label: "出厂质保", width: "100px", align: "right" },
  { key: "structure", label: "结构", width: "100px" }
];

const sn = ref("");
const route = useRoute();
const auth = useAuthStore();
const customerId = ref(typeof route.query.customerId === "string" ? route.query.customerId : "");
const brand = ref("");
const page = ref(1);
const size = ref(20);
const records = ref<DeviceItem[]>([]);
const total = ref(0);
const pages = ref(0);
const loading = ref(true);
const error = ref<string | null>(null);
const router = useRouter();

const selectedDeviceId = ref<number | null>(null);
const selectedDevice = computed(() => records.value.find((item) => item.deviceId === selectedDeviceId.value));
const selectedStructureKind = computed(() => selectedDevice.value?.deviceKind ?? selectedDevice.value?.structureKind);

const hasFilters = computed(() => sn.value.trim() !== "" || customerId.value.trim() !== "" || brand.value.trim() !== "");

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const parsedCustomer = customerId.value.trim() === "" ? undefined : Number(customerId.value);
    if (parsedCustomer !== undefined && (!Number.isInteger(parsedCustomer) || parsedCustomer <= 0)) {
      error.value = "客户编号请填写大于零的整数。";
      records.value = [];
      total.value = 0;
      pages.value = 0;
      return;
    }
    const result = await masterDataApi.devices({
      current: page.value,
      size: size.value,
      sn: sn.value.trim() || undefined,
      customerId: parsedCustomer,
      brand: brand.value.trim() || undefined
    });
    records.value = result.records;
    total.value = result.total;
    pages.value = result.pages;
  } catch (ex) {
    if (ex instanceof ForbiddenError) {
      await router.replace({ name: "workspace-home" });
    } else {
      error.value = errorMessage(ex, { operation: "查询设备档案" });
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
  sn.value = "";
  customerId.value = "";
  brand.value = "";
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
    <PageHeader title="设备档案">
      <template #actions>
        <span class="result-count">共 <strong class="mono">{{ total }}</strong> 台</span>
        <AppButton variant="secondary" icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </template>
    </PageHeader>

    <AppModal :open="!!selectedStructureKind" title="3D 结构" size="lg" @close="selectedDeviceId = null">
      <Device3DPanel v-if="selectedDevice && selectedStructureKind" :key="selectedDevice.deviceId" compact
        :brand="selectedDevice.brand" :model="selectedDevice.model" :device-kind="selectedStructureKind"
        :catalog-preview="!selectedDevice.deviceKind" />
    </AppModal>

    <FilterBar label="设备筛选" @submit="apply">
      <FormField label="序列号" for-id="device-sn">
        <input id="device-sn" v-model="sn" class="input" placeholder="完整序列号" />
      </FormField>
      <FormField label="客户编号" for-id="device-customer">
        <input id="device-customer" v-model="customerId" class="input" inputmode="numeric" />
      </FormField>
      <FormField label="品牌" for-id="device-brand">
        <input id="device-brand" v-model="brand" class="input" placeholder="品牌名称" />
      </FormField>
      <template #actions>
        <AppButton variant="ghost" @click="reset">重置</AppButton>
        <AppButton type="submit" variant="primary" icon="search" :loading="loading">查询</AppButton>
      </template>
    </FilterBar>

    <DataTable
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && records.length === 0"
      :empty-title="hasFilters ? '没有匹配的设备' : '还没有设备档案'"
      :empty-description="hasFilters ? '请核对序列号或调整筛选条件。' : '新建维修单时可登记设备。'"
      caption="设备档案列表"
      @retry="load"
    >
      <tr v-for="device in records" :key="device.deviceId">
        <th scope="row">{{ device.brand }}</th>
        <td>{{ device.model }}</td>
        <td>{{ deviceKindLabel(device.deviceKind) }}</td>
        <td class="mono">{{ device.sn }}</td>
        <td class="num mono">{{ device.customerId }}</td>
        <td>{{ formatDate(device.purchaseDate) }}</td>
        <td>{{ device.purchaseChannel ?? "—" }}</td>
        <td class="num">{{ device.warrantyMonths == null ? "—" : `${device.warrantyMonths} 个月` }}</td>
        <td>
          <AppButton v-if="device.deviceKind || device.structureKind"
            variant="link" size="sm" :aria-label="`查看 ${device.model} 的 3D 结构`" @click="selectedDeviceId = device.deviceId">
            3D 结构
          </AppButton>
          <span v-else class="muted">待确认类型</span>
          <AppButton v-if="auth.hasPerm('order:read')" variant="link" size="sm"
            @click="router.push({ path: '/orders', query: { deviceSn: device.sn } })">
维修记录
</AppButton>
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
.result-count { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.result-count strong { color: var(--color-text); }
.input { min-width: 180px; }
.num { text-align: right; }
</style>
