<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { adminApi, type AdminBranchView, type AdminUserView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppModal from "@/components/ui/AppModal.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import FormField from "@/components/ui/FormField.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 网点管理（`P6` 一轮只读；二轮 `T-P616` 增加创建/改名/启停）。
 *
 * <p>三条界面纪律：
 * <ol>
 *   <li>**没有删除按钮**：网点被历史工单引用，删除 = 制造孤儿数据；只提供停用。</li>
 *   <li>停用前把"还差什么"直接显示出来（未结束工单 / 在用员工），而不是点了才报错。</li>
 *   <li>编码输入框在创建后只读展示——编码进单号序列，不可改、不可复用。</li>
 * </ol>
 */
const auth = useAuthStore();
const ui = useUiStore();

const columns: TableColumn[] = [
  { key: "name", label: "网点", width: "180px" },
  { key: "code", label: "编码", width: "110px" },
  { key: "staff", label: "在用员工", width: "100px" },
  { key: "roles", label: "角色分布", width: "280px" },
  { key: "orders", label: "未结束工单", width: "120px" },
  { key: "status", label: "状态", width: "90px" },
  { key: "actions", label: "操作", align: "right", width: "220px" }
];

const branches = ref<AdminBranchView[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);

const selected = ref<AdminBranchView | null>(null);
const staff = ref<AdminUserView[]>([]);
const staffLoading = ref(false);
const staffError = ref<string | null>(null);

const canWrite = computed(() => auth.hasPerm("sys:branch:write"));

// ---------------------------------------------------------------- 新建
const createOpen = ref(false);
const createCode = ref("");
const createName = ref("");
const creating = ref(false);
const createError = ref<string | null>(null);

// ---------------------------------------------------------------- 改名
const renameTarget = ref<AdminBranchView | null>(null);
const renameName = ref("");
const renaming = ref(false);
const renameError = ref<string | null>(null);

// ---------------------------------------------------------------- 启停
const statusTarget = ref<AdminBranchView | null>(null);
const statusReason = ref("");
const statusBusy = ref(false);
const statusError = ref<string | null>(null);

const disableBlocked = computed(() => {
  const target = statusTarget.value;
  if (!target) {
    return null;
  }
  if (target.pendingOrders > 0) {
    return `还有 ${target.pendingOrders} 张未结束工单，必须先交付或取消`;
  }
  if (target.staffCount > 0) {
    return `还有 ${target.staffCount} 名在用员工，必须先把员工调到其它网点`;
  }
  return null;
});

async function load() {
  loading.value = true;
  error.value = null;
  try {
    branches.value = await adminApi.branches();
  } catch (ex) {
    error.value = errorMessage(ex, { operation: "加载服务网点" });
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
    staffError.value = errorMessage(ex, { operation: "加载网点员工" });
  } finally {
    staffLoading.value = false;
  }
}

function roleEntries(branch: AdminBranchView): Array<[string, number]> {
  return Object.entries(branch.roleCounts).sort((a, b) => b[1] - a[1]);
}

function openCreate(): void {
  createCode.value = "";
  createName.value = "";
  createError.value = null;
  createOpen.value = true;
}

async function submitCreate(): Promise<void> {
  if (creating.value) {
    return;
  }
  creating.value = true;
  createError.value = null;
  try {
    const branch = await adminApi.createBranch({ code: createCode.value.trim(), name: createName.value.trim() });
    ui.pushToast("success", "网点已创建", `${branch.name}（${branch.code}）`);
    createOpen.value = false;
    await load();
  } catch (ex) {
    createError.value = errorMessage(ex, { operation: "新建网点", write: true });
  } finally {
    creating.value = false;
  }
}

function openRename(branch: AdminBranchView): void {
  renameTarget.value = branch;
  renameName.value = branch.name;
  renameError.value = null;
}

async function submitRename(): Promise<void> {
  if (!renameTarget.value || renaming.value) {
    return;
  }
  renaming.value = true;
  renameError.value = null;
  try {
    const branch = await adminApi.renameBranch(renameTarget.value.id, renameName.value.trim());
    ui.pushToast("success", "名称已更新", `${branch.code} → ${branch.name}`);
    renameTarget.value = null;
    await load();
  } catch (ex) {
    renameError.value = errorMessage(ex, { operation: "修改网点名称", write: true });
  } finally {
    renaming.value = false;
  }
}

function openStatus(branch: AdminBranchView): void {
  statusTarget.value = branch;
  statusReason.value = "";
  statusError.value = null;
}

async function submitStatus(): Promise<void> {
  const target = statusTarget.value;
  if (!target || statusBusy.value) {
    return;
  }
  statusBusy.value = true;
  statusError.value = null;
  try {
    const enabling = target.status !== 1;
    const branch = await adminApi.setBranchStatus(target.id, enabling, statusReason.value.trim());
    ui.pushToast("success", enabling ? "网点已启用" : "网点已停用",
      enabling ? branch.name : `${branch.name}（历史工单仍可查）`);
    statusTarget.value = null;
    await load();
  } catch (ex) {
    statusError.value = errorMessage(ex, { operation: "更新网点状态", write: true });
  } finally {
    statusBusy.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="page page-stack admin-branches">
    <PageHeader
      title="网点管理"
      eyebrow="系统管理"
    >
      <template #actions>
        <AppButton v-if="canWrite" variant="primary" icon="plus" @click="openCreate">新建网点</AppButton>
      </template>
    </PageHeader>

    <ErrorState v-if="error" :message="error" @retry="load" />

    <DataTable
      v-else
      caption="网点列表"
      :columns="columns"
      :loading="loading"
      :empty="!loading && branches.length === 0"
      empty-title="还没有网点"
      min-width="980px"
      @retry="load"
    >
      <tr v-for="branch in branches" :key="branch.id">
        <td>
          <strong>{{ branch.name }}</strong>
          <div class="muted">历史工单 {{ branch.totalOrders }} 张</div>
        </td>
        <td class="mono">{{ branch.code }}</td>
        <td>{{ branch.staffCount }}</td>
        <td>
          <span v-for="[role, count] in roleEntries(branch)" :key="role" class="pill">{{ role }} × {{ count }}</span>
          <span v-if="roleEntries(branch).length === 0" class="muted">暂无在用员工</span>
        </td>
        <td>
          <span :class="{ 'warn-text': branch.pendingOrders > 0 }">{{ branch.pendingOrders }}</span>
        </td>
        <td><StatusBadge :label="branch.status === 1 ? '启用' : '停用'" :tone="branch.status === 1 ? 'success' : 'neutral'" /></td>
        <td class="actions">
          <AppButton size="sm" variant="ghost" @click="openStaff(branch)">查看员工</AppButton>
          <AppButton v-if="canWrite" size="sm" variant="ghost" @click="openRename(branch)">改名</AppButton>
          <AppButton
            v-if="canWrite"
            size="sm"
            :variant="branch.status === 1 ? 'ghost' : 'secondary'"
            @click="openStatus(branch)"
          >
            {{ branch.status === 1 ? "停用" : "启用" }}
          </AppButton>
        </td>
      </tr>
    </DataTable>

    <section v-if="selected" class="staff">
      <header class="staff__head">
        <div>
          <h2>{{ selected.name }} · 员工</h2>
          <p>{{ selected.staffCount }} 名在用员工；停用账号不计入。深色高亮为当前登录账号。</p>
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

    <!-- 新建 -->
    <AppModal :open="createOpen" title="新建网点" description="网点编码用于生成工单号，创建后不能修改。" size="sm" @close="createOpen = false">
      <div class="form">
        <FormField label="网点编码" for-id="branch-code" required hint="2~16 位大写字母/数字/下划线，以字母开头，例如 BR3">
          <input id="branch-code" v-model="createCode" class="input mono" maxlength="16" placeholder="BR3" />
        </FormField>
        <FormField label="网点名称" for-id="branch-name" required>
          <input id="branch-name" v-model="createName" class="input" maxlength="32" placeholder="例如 第三维修点" />
        </FormField>
        <div v-if="createError" class="form__error" role="alert">{{ createError }}</div>
      </div>
      <template #footer>
        <AppButton variant="ghost" :disabled="creating" @click="createOpen = false">取消</AppButton>
        <AppButton variant="primary" :loading="creating" :disabled="!createCode.trim() || createName.trim().length < 2" @click="submitCreate">
          创建
        </AppButton>
      </template>
    </AppModal>

    <!-- 改名 -->
    <AppModal
      :open="!!renameTarget"
      :title="renameTarget ? `改名 · ${renameTarget.code}` : '改名'"
      description="历史工单仍归属该网点。"
      size="sm"
      @close="renameTarget = null"
    >
      <div class="form">
        <FormField label="网点名称" for-id="branch-rename" required>
          <input id="branch-rename" v-model="renameName" class="input" maxlength="32" />
        </FormField>
        <div v-if="renameError" class="form__error" role="alert">{{ renameError }}</div>
      </div>
      <template #footer>
        <AppButton variant="ghost" :disabled="renaming" @click="renameTarget = null">取消</AppButton>
        <AppButton variant="primary" :loading="renaming" :disabled="renameName.trim().length < 2" @click="submitRename">
          保存
        </AppButton>
      </template>
    </AppModal>

    <!-- 启停 -->
    <AppModal
      :open="!!statusTarget"
      :title="statusTarget && statusTarget.status === 1 ? `停用网点 · ${statusTarget.name}` : `启用网点 · ${statusTarget?.name ?? ''}`"
      :description="statusTarget && statusTarget.status === 1 ? '停用后该网点不能再承接新工单；历史数据保留。' : '启用后该网点重新可承接工单。'"
      size="sm"
      @close="statusTarget = null"
    >
      <div v-if="statusTarget" class="form">
        <ul class="precheck">
          <li>未结束工单：<strong :class="{ 'warn-text': statusTarget.pendingOrders > 0 }">{{ statusTarget.pendingOrders }}</strong></li>
          <li>在用员工：<strong :class="{ 'warn-text': statusTarget.staffCount > 0 }">{{ statusTarget.staffCount }}</strong></li>
        </ul>
        <p v-if="statusTarget.status === 1 && disableBlocked" class="form__block" role="status">
          {{ disableBlocked }}。请先处理后再停用。
        </p>
        <FormField
          v-if="statusTarget.status === 1"
          label="停用原因"
          for-id="branch-status-reason"
          required
          hint="写入审计；2~200 字"
        >
          <input id="branch-status-reason" v-model="statusReason" class="input" maxlength="200" placeholder="例如：网点合并至 MAIN" />
        </FormField>
        <div v-if="statusError" class="form__error" role="alert">{{ statusError }}</div>
      </div>
      <template #footer>
        <AppButton variant="ghost" :disabled="statusBusy" @click="statusTarget = null">取消</AppButton>
        <AppButton
          :variant="statusTarget?.status === 1 ? 'danger' : 'primary'"
          :loading="statusBusy"
          :disabled="statusTarget?.status === 1 ? (!!disableBlocked || statusReason.trim().length < 2) : false"
          @click="submitStatus"
        >
          {{ statusTarget?.status === 1 ? "确认停用" : "确认启用" }}
        </AppButton>
      </template>
    </AppModal>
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
.warn-text {
  color: var(--color-danger, #b42318);
}
.actions {
  text-align: right;
  display: flex;
  gap: var(--space-1);
  justify-content: flex-end;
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
.form {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.form__error {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft, #fde8e8);
  color: var(--color-danger, #b42318);
  font-size: var(--text-sm);
}
.form__block {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-warning-soft, #fff7e6);
  color: var(--color-warning, #8a5a00);
  font-size: var(--text-sm);
}
.precheck {
  display: flex;
  gap: var(--space-4);
  padding: var(--space-3);
  border: var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--text-sm);
  list-style: none;
}
</style>
