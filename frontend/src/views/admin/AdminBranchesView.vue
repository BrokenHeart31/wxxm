<script setup lang="ts">
import { onMounted, ref } from "vue";
import { adminApi, type AdminBranchView, type AdminUserView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 网点管理（`P6` / 4.4）。
 *
 * 只读：网点清单 + 角色分布 + 网点内员工。
 * **不提供删除/停用网点**：网点编码进单号序列、停用会牵动在途工单与库存归属，
 * 业务规则未定前不开放（报告 §F 有说明）。
 */
const columns: TableColumn[] = [
  { key: "name", label: "网点", width: "180px" },
  { key: "code", label: "编码", width: "110px" },
  { key: "staff", label: "在用员工", width: "110px" },
  { key: "roles", label: "角色分布", width: "320px" },
  { key: "status", label: "状态", width: "90px" },
  { key: "actions", label: "操作", align: "right", width: "120px" }
];

const branches = ref<AdminBranchView[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);

const selected = ref<AdminBranchView | null>(null);
const staff = ref<AdminUserView[]>([]);
const staffLoading = ref(false);
const staffError = ref<string | null>(null);

async function load() {
  loading.value = true;
  error.value = null;
  try {
    branches.value = await adminApi.branches();
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

async function openStaff(branch: AdminBranchView) {
  selected.value = branch;
  staffLoading.value = true;
  staffError.value = null;
  try {
    const page = await adminApi.branchUsers(branch.id);
    staff.value = page.records;
  } catch (ex) {
    staffError.value = errorMessage(ex);
  } finally {
    staffLoading.value = false;
  }
}

function roleEntries(branch: AdminBranchView): Array<[string, number]> {
  return Object.entries(branch.roleCounts).sort((a, b) => b[1] - a[1]);
}

onMounted(load);
</script>

<template>
  <section class="admin-branches">
    <PageHeader
      title="网点管理"
      eyebrow="系统管理"
      description="网点是数据范围维度：员工只能看到本网点的工单/质检/库存。员工调动只改归属，不改写历史单据上的网点与操作人。"
    />

    <ErrorState v-if="error" :message="error" @retry="load" />

    <DataTable
      v-else
      caption="网点列表"
      :columns="columns"
      :loading="loading"
      :empty="!loading && branches.length === 0"
      empty-title="还没有网点"
      min-width="820px"
      @retry="load"
    >
      <tr v-for="branch in branches" :key="branch.id">
        <td>
          <strong>{{ branch.name }}</strong>
        </td>
        <td class="mono">{{ branch.code }}</td>
        <td>{{ branch.staffCount }}</td>
        <td>
          <span v-for="[role, count] in roleEntries(branch)" :key="role" class="pill">{{ role }} × {{ count }}</span>
          <span v-if="roleEntries(branch).length === 0" class="muted">暂无在用员工</span>
        </td>
        <td><StatusBadge :label="branch.status === 1 ? '启用' : '停用'" :tone="branch.status === 1 ? 'success' : 'neutral'" /></td>
        <td class="actions">
          <AppButton size="sm" variant="ghost" @click="openStaff(branch)">查看员工</AppButton>
        </td>
      </tr>
    </DataTable>

    <section v-if="selected" class="staff">
      <header class="staff__head">
        <div>
          <h2>{{ selected.name }} · 员工</h2>
          <p>{{ selected.staffCount }} 名在用员工；停用账号不计入。</p>
        </div>
        <AppButton variant="ghost" size="sm" @click="selected = null">收起</AppButton>
      </header>
      <ErrorState v-if="staffError" :message="staffError" @retry="openStaff(selected)" />
      <EmptyState v-else-if="!staffLoading && staff.length === 0" title="该网点暂无在用员工" />
      <table v-else class="staff__table">
        <caption class="visually-hidden">网点员工</caption>
        <thead>
          <tr>
            <th scope="col">登录名</th>
            <th scope="col">姓名</th>
            <th scope="col">角色</th>
            <th scope="col">最后登录</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="user in staff" :key="user.id">
            <td class="mono">{{ user.username }}</td>
            <td>{{ user.realName || "—" }}</td>
            <td>
              <span v-for="code in user.roles" :key="code" class="pill">{{ code }}</span>
            </td>
            <td class="muted">{{ user.lastLoginAt ? user.lastLoginAt.replace("T", " ").slice(0, 19) : "从未登录" }}</td>
          </tr>
        </tbody>
      </table>
    </section>
  </section>
</template>

<style scoped>
.admin-branches {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.mono {
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--text-sm);
}
.pill {
  display: inline-block;
  margin: 1px var(--space-1) 1px 0;
  padding: 1px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.muted {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.actions {
  text-align: right;
}
.staff {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-xs);
  overflow: hidden;
}
.staff__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  padding: var(--space-4) var(--space-6);
  border-bottom: var(--border-default);
  gap: var(--space-3);
}
.staff__head h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.staff__head p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.staff__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--text-sm);
}
.staff__table th,
.staff__table td {
  padding: var(--space-2) var(--space-6);
  border-bottom: 1px solid var(--color-border-subtle, #eef0f3);
  text-align: left;
}
.staff__table thead th {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
</style>
