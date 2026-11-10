<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import { adminApi, type AdminAuditView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import AppModal from "@/components/ui/AppModal.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import FilterBar from "@/components/ui/FilterBar.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 操作审计（`P6` / 4.5）。
 *
 * 只读；数据来自只追加的 `sys_audit_log`（UPDATE/DELETE 会被触发器拒绝）。
 * 详情里不含口令 / Token / 密钥——写入时已由 AuditSanitizer 过滤，页面不再二次加工。
 */
const columns: TableColumn[] = [
  { key: "time", label: "时间", width: "168px" },
  { key: "actor", label: "操作人", width: "120px" },
  { key: "action", label: "动作", width: "190px" },
  { key: "target", label: "目标", width: "150px" },
  { key: "result", label: "结果", width: "90px" },
  { key: "trace", label: "TraceId", width: "150px" },
  { key: "ip", label: "IP", width: "120px" },
  { key: "detail", label: "", align: "right", width: "80px" }
];

const rows = ref<AdminAuditView[]>([]);
const total = ref(0);
const pages = ref(0);
const current = ref(1);
const size = ref(20);
const loading = ref(false);
const error = ref<string | null>(null);

const filters = reactive({ actor: "", action: "", result: "", targetType: "", from: "", to: "" });

async function load() {
  loading.value = true;
  error.value = null;
  try {
    const page = await adminApi.auditLogs({
      actor: filters.actor || undefined,
      action: filters.action || undefined,
      result: filters.result || undefined,
      targetType: filters.targetType || undefined,
      from: filters.from || undefined,
      to: filters.to || undefined,
      current: current.value,
      size: size.value
    });
    rows.value = page.records;
    total.value = page.total;
    pages.value = page.pages;
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

function search() {
  current.value = 1;
  void load();
}

function resetFilters() {
  filters.actor = "";
  filters.action = "";
  filters.result = "";
  filters.targetType = "";
  filters.from = "";
  filters.to = "";
  search();
}

const detailOpen = ref(false);
const detail = ref<AdminAuditView | null>(null);

function openDetail(row: AdminAuditView) {
  detail.value = row;
  detailOpen.value = true;
}

function tone(result: string): "success" | "danger" | "warning" | "neutral" {
  if (result === "OK") return "success";
  if (result === "DENIED") return "warning";
  if (result === "FAILED") return "danger";
  return "neutral";
}

function time(value: string): string {
  return value ? value.replace("T", " ").slice(0, 19) : "—";
}

onMounted(load);
</script>

<template>
  <section class="page page-stack admin-audit">
    <PageHeader
      title="操作审计"
      eyebrow="系统管理"
      description="账户、角色、网点与系统配置的操作留痕。只追加：数据库层禁止修改与删除。页面不展示口令、令牌、密钥与客户敏感信息。"
    />

    <FilterBar label="审计筛选" :busy="loading" @submit="search">
      <label class="field">
        <span class="field__label">操作人</span>
        <input v-model="filters.actor" type="search" placeholder="登录名" />
      </label>
      <label class="field">
        <span class="field__label">动作前缀</span>
        <input v-model="filters.action" type="search" placeholder="如 sys.user" />
      </label>
      <label class="field">
        <span class="field__label">结果</span>
        <select v-model="filters.result">
          <option value="">全部</option>
          <option value="OK">OK</option>
          <option value="DENIED">DENIED</option>
          <option value="FAILED">FAILED</option>
        </select>
      </label>
      <label class="field">
        <span class="field__label">目标类型</span>
        <select v-model="filters.targetType">
          <option value="">全部</option>
          <option value="USER">USER</option>
          <option value="ROLE">ROLE</option>
          <option value="BRANCH">BRANCH</option>
          <option value="CONFIG">CONFIG</option>
          <option value="SESSION">SESSION</option>
        </select>
      </label>
      <label class="field">
        <span class="field__label">起</span>
        <input v-model="filters.from" type="date" />
      </label>
      <label class="field">
        <span class="field__label">止</span>
        <input v-model="filters.to" type="date" />
      </label>
      <template #actions>
        <AppButton variant="ghost" @click="resetFilters">重置</AppButton>
        <AppButton type="submit" icon="search" :loading="loading">查询</AppButton>
      </template>
    </FilterBar>

    <DataTable
      caption="操作审计列表"
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && rows.length === 0"
      empty-title="没有匹配的审计记录"
      empty-description="调整筛选条件，或先在账户页做一次操作。"
      :skeleton-rows="size"
      min-width="1080px"
      @retry="load"
    >
      <tr v-for="row in rows" :key="row.id">
        <td class="mono">{{ time(row.occurredAt) }}</td>
        <td>
          {{ row.actor }}
          <span v-if="row.actorRoles" class="muted">{{ row.actorRoles }}</span>
        </td>
        <td class="mono">{{ row.action }}</td>
        <td>
          <span class="mono">{{ row.targetType || "—" }}</span>
          <span v-if="row.targetId" class="muted">{{ row.targetId }}</span>
        </td>
        <td><StatusBadge :label="row.result" :tone="tone(row.result)" /></td>
        <td class="mono muted">{{ row.traceId || "—" }}</td>
        <td class="mono muted">{{ row.ip || "—" }}</td>
        <td class="actions">
          <AppButton size="sm" variant="ghost" @click="openDetail(row)">详情</AppButton>
        </td>
      </tr>
      <template #footer>
        <PaginationBar
          :current="current"
          :size="size"
          :total="total"
          :pages="pages"
          @update:page="(page: number) => { current = page; load(); }"
          @update:size="(next: number) => { size = next; current = 1; load(); }"
        />
      </template>
    </DataTable>

    <AppModal :open="detailOpen" title="审计详情" size="lg" @close="detailOpen = false">
      <dl v-if="detail" class="detail">
        <dt>时间</dt><dd class="mono">{{ time(detail.occurredAt) }}</dd>
        <dt>操作人</dt><dd>{{ detail.actor }} <span class="muted">{{ detail.actorRoles || "" }}</span></dd>
        <dt>动作</dt><dd class="mono">{{ detail.action }}</dd>
        <dt>目标</dt><dd class="mono">{{ detail.targetType || "—" }} / {{ detail.targetId || "—" }}</dd>
        <dt>结果</dt><dd>{{ detail.result }}</dd>
        <dt>网点</dt><dd>{{ detail.branchId ?? "—" }}</dd>
        <dt>TraceId</dt><dd class="mono">{{ detail.traceId || "—" }}</dd>
        <dt>IP</dt><dd class="mono">{{ detail.ip || "—" }}</dd>
      </dl>
      <pre v-if="detail" class="json">{{ JSON.stringify(detail.detail, null, 2) }}</pre>
      <template #footer>
        <AppButton variant="ghost" @click="detailOpen = false">关闭</AppButton>
      </template>
    </AppModal>
  </section>
</template>

<style scoped>
.admin-audit {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.field {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 140px;
}
.field__label {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
  font-weight: var(--weight-medium);
}
.field input,
.field select {
  padding: var(--space-2) var(--space-3);
  border: var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
}
.mono {
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--text-xs);
}
.muted {
  display: block;
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.actions {
  text-align: right;
}
.detail {
  display: grid;
  grid-template-columns: 90px 1fr;
  gap: var(--space-2) var(--space-4);
  font-size: var(--text-sm);
}
.detail dt {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.json {
  margin-top: var(--space-4);
  padding: var(--space-3) var(--space-4);
  background: var(--color-surface-muted, #f7f8fa);
  border-radius: var(--radius-md);
  font-size: var(--text-xs);
  overflow: auto;
  max-height: 320px;
}
</style>
