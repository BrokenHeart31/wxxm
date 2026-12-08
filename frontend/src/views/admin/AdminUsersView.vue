<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { adminApi, type AdminBranchView, type AdminRoleView, type AdminUserView } from "@/api/admin";
import { errorMessage, isApiError } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import ConfirmDialog from "@/components/ui/ConfirmDialog.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import FilterBar from "@/components/ui/FilterBar.vue";
import FormField from "@/components/ui/FormField.vue";
import AppModal from "@/components/ui/AppModal.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 员工账户（`P6` / 4.1）。
 *
 * 三条产品规则写进界面而不是只写在文档里：
 * 1) 编辑资料**不能**改登录名/状态/角色 —— 想改走各自的专用入口，每个入口有自己的守卫与审计；
 * 2) 自己的账号不显示"停用/改角色"，避免管理员一键把自己锁在门外（后端也会拒绝）；
 * 3) 重置口令只回"已重置"，页面不显示、不记住新口令。
 */
const ui = useUiStore();
const auth = useAuthStore();
const canWrite = computed(() => auth.hasPerm("sys:user:write"));
const canReadRoles = computed(() => auth.hasPerm("sys:role:read"));
const canReadBranches = computed(() => auth.hasPerm("sys:branch:read"));

const columns = computed<TableColumn[]>(() => [
  { key: "username", label: "登录名", width: "150px" },
  { key: "realName", label: "姓名", width: "110px" },
  { key: "roles", label: "角色", width: "150px" },
  { key: "branch", label: "网点", width: "110px" },
  { key: "status", label: "状态", width: "90px" },
  { key: "lastLogin", label: "最后登录", width: "170px" },
  ...(canWrite.value ? [{ key: "actions", label: "操作", align: "right" as const, width: "260px" }] : [])
]);

const rows = ref<AdminUserView[]>([]);
const total = ref(0);
const pages = ref(0);
const current = ref(1);
const size = ref(20);
const loading = ref(false);
const error = ref<string | null>(null);

const roles = ref<AdminRoleView[]>([]);

/** 角色列展示中文名；后端新增角色未及时补充名称时回退代码，不隐藏信息。 */
function roleName(code: string): string {
  return roles.value.find((role) => role.code === code)?.name ?? code;
}

const branches = ref<AdminBranchView[]>([]);

const filters = reactive({
  keyword: "",
  roleCode: "",
  branchId: "" as string,
  status: "" as string
});

async function load() {
  loading.value = true;
  error.value = null;
  try {
    const page = await adminApi.users({
      keyword: filters.keyword || undefined,
      roleCode: filters.roleCode || undefined,
      branchId: filters.branchId ? Number(filters.branchId) : undefined,
      status: filters.status === "" ? undefined : Number(filters.status),
      current: current.value,
      size: size.value
    });
    rows.value = page.records;
    total.value = page.total;
    pages.value = page.pages;
  } catch (ex) {
    error.value = errorMessage(ex, { operation: "加载员工账号" });
  } finally {
    loading.value = false;
  }
}

async function loadRefs() {
  try {
    const [roleList, branchList] = await Promise.all([
      canReadRoles.value ? adminApi.roles() : [],
      canReadBranches.value ? adminApi.branches() : []
    ]);
    roles.value = roleList;
    branches.value = branchList;
  } catch {
    // 参考数据失败不阻塞列表；下拉为空即可
  }
}

function search() {
  current.value = 1;
  void load();
}

function resetFilters() {
  filters.keyword = "";
  filters.roleCode = "";
  filters.branchId = "";
  filters.status = "";
  search();
}

function changePage(page: number) {
  current.value = page;
  void load();
}

function changeSize(next: number) {
  size.value = next;
  current.value = 1;
  void load();
}

// ---------------------------------------------------------------- 新建
const createOpen = ref(false);
const createBusy = ref(false);
const createForm = reactive({
  username: "",
  realName: "",
  phone: "",
  branchId: "" as string,
  roleCodes: [] as string[],
  password: ""
});

function openCreate() {
  createForm.username = "";
  createForm.realName = "";
  createForm.phone = "";
  createForm.branchId = branches.value[0] ? String(branches.value[0].id) : "";
  createForm.roleCodes = [];
  createForm.password = "";
  createOpen.value = true;
}

async function submitCreate() {
  createBusy.value = true;
  try {
    await adminApi.createUser({
      username: createForm.username.trim(),
      realName: createForm.realName.trim(),
      phone: createForm.phone.trim() || undefined,
      branchId: Number(createForm.branchId),
      roleCodes: createForm.roleCodes,
      password: createForm.password
    });
    createOpen.value = false;
    ui.pushToast("success", "账号已创建", `登录名 ${createForm.username}`);
    void load();
  } catch (ex) {
    ui.pushToast("danger", "员工账号", errorMessage(ex, { operation: "创建员工账号", write: true }));
  } finally {
    createBusy.value = false;
  }
}

// ---------------------------------------------------------------- 编辑
const editOpen = ref(false);
const editBusy = ref(false);
const editing = ref<AdminUserView | null>(null);
const editForm = reactive({ realName: "", phone: "", branchId: "" as string });

function openEdit(user: AdminUserView) {
  editing.value = user;
  editForm.realName = user.realName ?? "";
  editForm.phone = "";
  editForm.branchId = String(user.branchId);
  editOpen.value = true;
}

async function submitEdit() {
  if (!editing.value) {
    return;
  }
  editBusy.value = true;
  try {
    await adminApi.updateUser(editing.value.id, {
      realName: editForm.realName.trim(),
      phone: editForm.phone.trim() || undefined,
      branchId: Number(editForm.branchId),
      // 行版本必须原样回传：别人先改过时后端返回 409，而不是静默覆盖
      expectedVersion: editing.value.version
    });
    editOpen.value = false;
    ui.pushToast("success", "资料已更新", editing.value.username);
    void load();
  } catch (ex) {
    if (isApiError(ex) && ex.isStaleVersion) {
      editOpen.value = false;
      ui.pushToast("warning", "资料已被他人修改", "已刷新最新数据，请确认后重新编辑");
      void load();
    } else {
      ui.pushToast("danger", "员工账号", errorMessage(ex, { operation: "更新员工资料", write: true }));
    }
  } finally {
    editBusy.value = false;
  }
}

// ---------------------------------------------------------------- 角色
const rolesOpen = ref(false);
const rolesBusy = ref(false);
const roleTarget = ref<AdminUserView | null>(null);
const roleSelection = ref<string[]>([]);

function openRoles(user: AdminUserView) {
  roleTarget.value = user;
  roleSelection.value = [...user.roles];
  rolesOpen.value = true;
}

function toggleRole(code: string) {
  const index = roleSelection.value.indexOf(code);
  if (index >= 0) {
    roleSelection.value.splice(index, 1);
  } else {
    roleSelection.value.push(code);
  }
}

async function submitRoles() {
  if (!roleTarget.value) {
    return;
  }
  rolesBusy.value = true;
  try {
    await adminApi.setRoles(roleTarget.value.id, roleSelection.value, roleTarget.value.version);
    rolesOpen.value = false;
    ui.pushToast("success", "角色已更新", `${roleTarget.value.username}：${roleSelection.value.join(" / ")}`);
    void load();
  } catch (ex) {
    if (isApiError(ex) && ex.isStaleVersion) {
      rolesOpen.value = false;
      ui.pushToast("warning", "角色已被他人修改", "已刷新最新数据，请确认后重新提交");
      void load();
    } else {
      ui.pushToast("danger", "员工角色", errorMessage(ex, { operation: "更新员工角色", write: true }));
    }
  } finally {
    rolesBusy.value = false;
  }
}

// ---------------------------------------------------------------- 启停
const statusOpen = ref(false);
const statusBusy = ref(false);
const statusTarget = ref<AdminUserView | null>(null);

function openStatus(user: AdminUserView) {
  statusTarget.value = user;
  statusOpen.value = true;
}

async function confirmStatus() {
  if (!statusTarget.value) {
    return;
  }
  statusBusy.value = true;
  const next = statusTarget.value.status !== 1;
  try {
    await adminApi.setStatus(statusTarget.value.id, next);
    statusOpen.value = false;
    ui.pushToast("success", next ? "账号已启用" : "账号已停用", statusTarget.value.username);
    void load();
  } catch (ex) {
    ui.pushToast("danger", "员工账号", errorMessage(ex, { operation: "变更账号状态", write: true }));
  } finally {
    statusBusy.value = false;
  }
}

// ---------------------------------------------------------------- 重置口令
const pwdOpen = ref(false);
const pwdBusy = ref(false);
const pwdTarget = ref<AdminUserView | null>(null);
const pwdValue = ref("");

function openReset(user: AdminUserView) {
  pwdTarget.value = user;
  pwdValue.value = "";
  pwdOpen.value = true;
}

async function submitReset() {
  if (!pwdTarget.value) {
    return;
  }
  pwdBusy.value = true;
  try {
    await adminApi.resetPassword(pwdTarget.value.id, pwdValue.value);
    pwdOpen.value = false;
    pwdValue.value = "";
    ui.pushToast("success", "口令已重置", "请通过安全渠道转交，页面不会再次显示");
    void load();
  } catch (ex) {
    ui.pushToast("danger", "员工账号", errorMessage(ex, { operation: "重置员工密码", write: true }));
  } finally {
    pwdBusy.value = false;
  }
}

const statusMessage = computed(() =>
  statusTarget.value && statusTarget.value.status === 1
    ? `停用后该账号将无法登录，已登录的令牌会在数秒内失效。确认停用 ${statusTarget.value.username}？`
    : `启用后该账号可重新登录。确认启用 ${statusTarget.value?.username ?? ""}？`
);

onMounted(async () => {
  await loadRefs();
  await load();
});
</script>

<template>
  <section class="page page-stack admin-users">
    <PageHeader
      title="员工账户"
      eyebrow="系统管理"
    />

    <FilterBar label="员工筛选" :busy="loading" @submit="search">
      <label class="field">
        <span class="field__label">关键字</span>
        <input v-model="filters.keyword" type="search" placeholder="登录名 / 姓名 / 手机号" />
      </label>
      <label v-if="canReadRoles" class="field">
        <span class="field__label">角色</span>
        <select v-model="filters.roleCode">
          <option value="">全部角色</option>
          <option v-for="role in roles" :key="role.code" :value="role.code">{{ role.name }}（{{ role.code }}）</option>
        </select>
      </label>
      <label v-if="canReadBranches" class="field">
        <span class="field__label">网点</span>
        <select v-model="filters.branchId">
          <option value="">全部网点</option>
          <option v-for="branch in branches" :key="branch.id" :value="String(branch.id)">{{ branch.name }}</option>
        </select>
      </label>
      <label class="field">
        <span class="field__label">状态</span>
        <select v-model="filters.status">
          <option value="">全部</option>
          <option value="1">启用</option>
          <option value="0">停用</option>
        </select>
      </label>
      <template #actions>
        <AppButton variant="ghost" @click="resetFilters">重置</AppButton>
        <AppButton type="submit" icon="search" :loading="loading">查询</AppButton>
        <AppButton v-if="canWrite && canReadRoles && canReadBranches" variant="primary" icon="plus" @click="openCreate">新建账号</AppButton>
      </template>
    </FilterBar>

    <DataTable
      caption="员工账户列表"
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && rows.length === 0"
      empty-title="没有匹配的员工"
      empty-description="调整筛选条件后重新查询。"
      :skeleton-rows="size"
      @retry="load"
    >
      <tr v-for="user in rows" :key="user.id">
        <td>
          <span class="mono">{{ user.username }}</span>
          <span v-if="user.self" class="tag">我</span>
        </td>
        <td>{{ user.realName || "—" }}</td>
        <td>
          <span v-for="code in user.roles" :key="code" class="pill">{{ roleName(code) }}</span>
          <span v-if="user.roles.length === 0" class="muted">未分配</span>
        </td>
        <td>{{ user.branchName }}</td>
        <td>
          <StatusBadge :label="user.statusLabel" :tone="user.status === 1 ? 'success' : 'neutral'" />
        </td>
        <td class="muted">{{ user.lastLoginAt ? user.lastLoginAt.replace("T", " ").slice(0, 19) : "从未登录" }}</td>
        <td v-if="canWrite" class="actions">
          <AppButton size="sm" variant="ghost" @click="openEdit(user)">资料</AppButton>
          <AppButton v-if="canReadRoles && !user.self" size="sm" variant="ghost" @click="openRoles(user)">角色</AppButton>
          <AppButton size="sm" variant="ghost" @click="openReset(user)">重置口令</AppButton>
          <AppButton
            v-if="!user.self"
            size="sm"
            :variant="user.status === 1 ? 'danger' : 'primary'"
            @click="openStatus(user)"
          >
            {{ user.status === 1 ? "停用" : "启用" }}
          </AppButton>
        </td>
      </tr>
      <template #footer>
        <PaginationBar
          :current="current"
          :size="size"
          :total="total"
          :pages="pages"
          @update:page="changePage"
          @update:size="changeSize"
        />
      </template>
    </DataTable>

    <!-- 新建 -->
    <AppModal :open="createOpen" title="新建员工账号" description="登录名创建后不可修改；口令至少 10 位且包含字母和数字。" @close="createOpen = false">
      <div class="form-grid">
        <FormField label="登录名" for-id="nu-username" required hint="小写字母开头，3~32 位">
          <input id="nu-username" v-model="createForm.username" autocomplete="off" />
        </FormField>
        <FormField label="姓名" for-id="nu-name" required>
          <input id="nu-name" v-model="createForm.realName" autocomplete="off" />
        </FormField>
        <FormField label="手机号" for-id="nu-phone" hint="可留空；只用于识别">
          <input id="nu-phone" v-model="createForm.phone" inputmode="numeric" autocomplete="off" />
        </FormField>
        <FormField label="所属网点" for-id="nu-branch" required>
          <select id="nu-branch" v-model="createForm.branchId">
            <option v-for="branch in branches" :key="branch.id" :value="String(branch.id)">{{ branch.name }}</option>
          </select>
        </FormField>
        <FormField label="初始口令" for-id="nu-pwd" required hint="至少 10 位，含字母与数字；创建后请让本人立即修改">
          <input id="nu-pwd" v-model="createForm.password" type="password" autocomplete="new-password" />
        </FormField>
      </div>
      <fieldset class="roles">
        <legend>角色（至少一个）</legend>
        <label v-for="role in roles" :key="role.code" class="roles__item">
          <input
            type="checkbox"
            :checked="createForm.roleCodes.includes(role.code)"
            @change="
              createForm.roleCodes.includes(role.code)
                ? createForm.roleCodes.splice(createForm.roleCodes.indexOf(role.code), 1)
                : createForm.roleCodes.push(role.code)
            "
          />
          <span>{{ role.name }}<em>{{ role.code }}</em></span>
        </label>
      </fieldset>
      <template #footer>
        <AppButton variant="ghost" @click="createOpen = false">取消</AppButton>
        <AppButton variant="primary" :loading="createBusy" @click="submitCreate">创建</AppButton>
      </template>
    </AppModal>

    <!-- 编辑资料 -->
    <AppModal :open="editOpen" :title="`编辑资料 · ${editing?.username ?? ''}`" description="只能改姓名、手机号与所属网点；登录名/状态/角色/口令各有专用入口。" @close="editOpen = false">
      <div class="form-grid">
        <FormField label="姓名" for-id="eu-name" required>
          <input id="eu-name" v-model="editForm.realName" />
        </FormField>
        <FormField label="手机号" for-id="eu-phone" hint="留空 = 清除">
          <input id="eu-phone" v-model="editForm.phone" inputmode="numeric" />
        </FormField>
        <FormField label="所属网点" for-id="eu-branch" required hint="调整网点不会改写历史单据上的网点与操作人">
          <select id="eu-branch" v-model="editForm.branchId">
            <option v-for="branch in branches" :key="branch.id" :value="String(branch.id)">{{ branch.name }}</option>
          </select>
        </FormField>
      </div>
      <template #footer>
        <AppButton variant="ghost" @click="editOpen = false">取消</AppButton>
        <AppButton variant="primary" :loading="editBusy" @click="submitEdit">保存</AppButton>
      </template>
    </AppModal>

    <!-- 角色 -->
    <AppModal :open="rolesOpen" :title="`分配角色 · ${roleTarget?.username ?? ''}`" description="保存后，员工需重新登录以使用新权限。" @close="rolesOpen = false">
      <div class="role-list">
        <label v-for="role in roles" :key="role.code" class="role-list__item">
          <input type="checkbox" :checked="roleSelection.includes(role.code)" @change="toggleRole(role.code)" />
          <span class="role-list__name">{{ role.name }}</span>
          <span class="role-list__meta">{{ role.permCount }} 项权限 · {{ role.staffCount }} 人</span>
        </label>
      </div>
      <template #footer>
        <AppButton variant="ghost" @click="rolesOpen = false">取消</AppButton>
        <AppButton variant="primary" :loading="rolesBusy" @click="submitRoles">保存角色</AppButton>
      </template>
    </AppModal>

    <!-- 重置口令 -->
    <AppModal :open="pwdOpen" :title="`重置口令 · ${pwdTarget?.username ?? ''}`" description="设置新口令后，请安全转交给员工。" @close="pwdOpen = false">
      <FormField label="新口令" for-id="rp-pwd" required hint="至少 10 位，含字母与数字，且不能包含登录名">
        <input id="rp-pwd" v-model="pwdValue" type="password" autocomplete="new-password" />
      </FormField>
      <template #footer>
        <AppButton variant="ghost" @click="pwdOpen = false">取消</AppButton>
        <AppButton variant="primary" :loading="pwdBusy" @click="submitReset">确认重置</AppButton>
      </template>
    </AppModal>

    <ConfirmDialog
      :open="statusOpen"
      :title="statusTarget?.status === 1 ? '停用账号' : '启用账号'"
      :message="statusMessage"
      :confirm-label="statusTarget?.status === 1 ? '停用' : '启用'"
      :tone="statusTarget?.status === 1 ? 'danger' : 'primary'"
      :loading="statusBusy"
      @cancel="statusOpen = false"
      @confirm="confirmStatus"
    />
  </section>
</template>

<style scoped>
.admin-users {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.field {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  min-width: 160px;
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
  font-size: var(--text-sm);
}
.tag {
  margin-left: var(--space-2);
  padding: 1px var(--space-2);
  border-radius: var(--radius-pill);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.pill {
  display: inline-block;
  margin-right: var(--space-1);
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
  display: flex;
  gap: var(--space-2);
  justify-content: flex-end;
  flex-wrap: wrap;
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--space-4);
}
.form-grid input,
.form-grid select {
  padding: var(--space-2) var(--space-3);
  border: var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  color: var(--color-text-primary);
}
.roles {
  margin-top: var(--space-4);
  border: var(--border-default);
  border-radius: var(--radius-md);
  padding: var(--space-3) var(--space-4);
}
.roles legend {
  padding: 0 var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.roles__item,
.role-list__item {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-2) 0;
}
.roles__item em,
.role-list__meta {
  margin-left: var(--space-2);
  color: var(--color-text-tertiary);
  font-style: normal;
  font-size: var(--text-xs);
}
.role-list {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}
.role-list__name {
  font-weight: var(--weight-medium);
}
</style>
