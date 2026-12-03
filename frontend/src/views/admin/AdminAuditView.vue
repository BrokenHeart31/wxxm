<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import { adminApi, type AdminAuditView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import { actorLabel } from "@/utils/format";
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
  { key: "detail", label: "", align: "right", width: "80px" }
];

const rows = ref<AdminAuditView[]>([]);
const total = ref(0);
const pages = ref(0);
const current = ref(1);
const size = ref(20);
const loading = ref(false);
const error = ref<string | null>(null);

const resultLabels: Record<string, string> = { OK: "成功", DENIED: "已拒绝", FAILED: "失败" };
const targetLabels: Record<string, string> = { USER: "员工账户", ROLE: "角色", BRANCH: "网点", CONFIG: "配置项", SESSION: "登录会话" };
const actionLabels: Record<string, string> = {
  "auth.login": "登录", "auth.logout": "退出登录", "auth.refresh": "续期登录",
  "sys.user": "员工账户管理", "sys.role": "角色管理", "sys.branch": "网点管理",
  "sys.config": "修改系统配置", "sys.ai": "配置模型服务",
  "sys.user.create": "新建员工账户", "sys.user.update": "修改账户资料",
  "sys.user.status": "更改账户状态", "sys.user.roles": "更改员工角色",
  "sys.user.revoke_sessions": "强制账户下线", "sys.user.password_reset": "重置口令",
  "sys.role.permissions": "更改角色权限", "sys.branch.create": "新建网点",
  "sys.branch.rename": "更改网点名称", "sys.branch.status": "更改网点状态"
};
const filterActions = ["auth.login", "sys.user", "sys.role", "sys.branch", "sys.config", "sys.ai"];

function actionLabel(action: string): string {
  return actionLabels[action] ?? actionLabels[action.split(".").slice(0, 2).join(".")] ?? "其他操作";
}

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
    error.value = errorMessage(ex, { operation: "查询审计记录" });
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
      description="查看账户、角色、网点与系统配置的变更记录。"
    />

    <FilterBar label="审计筛选" :busy="loading" @submit="search">
      <label class="field">
        <span class="field__label">操作人</span>
        <input v-model="filters.actor" type="search" placeholder="登录名" />
      </label>
      <label class="field">
        <span class="field__label">操作类型</span>
        <select v-model="filters.action">
          <option value="">全部</option>
          <option v-for="action in filterActions" :key="action" :value="action">{{ actionLabel(action) }}</option>
          <option v-if="filters.action && !filterActions.includes(filters.action)" :value="filters.action">自定义</option>
        </select>
      </label>
      <label class="field">
        <span class="field__label">结果</span>
        <select v-model="filters.result">
          <option value="">全部</option>
          <option v-for="(label, value) in resultLabels" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <label class="field">
        <span class="field__label">目标类型</span>
        <select v-model="filters.targetType">
          <option value="">全部</option>
          <option v-for="(label, value) in targetLabels" :key="value" :value="value">{{ label }}</option>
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
      <details class="field">
        <summary>按操作标识筛选</summary>
        <input v-model="filters.action" type="search" aria-label="操作标识" />
      </details>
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
      empty-description="试试调整筛选条件。"
      :skeleton-rows="size"
      min-width="760px"
      @retry="load"
    >
      <tr v-for="row in rows" :key="row.id">
        <td class="mono">{{ time(row.occurredAt) }}</td>
        <td>
          {{ actorLabel(row.actor) }}
        </td>
        <td>{{ actionLabel(row.action) }}</td>
        <td>
          <span class="mono">{{ row.targetType ? (targetLabels[row.targetType] ?? "其他目标") : "—" }}</span>
          <span v-if="row.targetId" class="muted">{{ row.targetId }}</span>
        </td>
        <td><StatusBadge :label="resultLabels[row.result] ?? '未知结果'" :tone="tone(row.result)" /></td>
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
        <dt>操作人</dt><dd>{{ actorLabel(detail.actor) }}</dd>
        <dt>操作</dt><dd>{{ actionLabel(detail.action) }}</dd>
        <dt>目标</dt><dd>{{ detail.targetType ? (targetLabels[detail.targetType] ?? "其他目标") : "—" }} {{ detail.targetId || "" }}</dd>
        <dt>结果</dt><dd>{{ resultLabels[detail.result] ?? "未知结果" }}</dd>
        <dt>网点</dt><dd>{{ detail.branchId ?? "—" }}</dd>
      </dl>
      <details v-if="detail">
        <summary>技术详情</summary>
        <dl class="detail">
          <dt>操作标识</dt><dd class="mono">{{ detail.action }}</dd>
          <dt>操作人角色标识</dt><dd class="mono">{{ detail.actorRoles || "—" }}</dd>
          <dt>目标类型标识</dt><dd class="mono">{{ detail.targetType || "—" }}</dd>
          <dt>跟踪编号</dt><dd class="mono">{{ detail.traceId || "—" }}</dd>
          <dt>来源 IP</dt><dd class="mono">{{ detail.ip || "—" }}</dd>
        </dl>
        <pre class="json">{{ JSON.stringify(detail.detail, null, 2) }}</pre>
      </details>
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
