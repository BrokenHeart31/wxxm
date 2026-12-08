<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  adminApi,
  type AdminPermissionGroup,
  type AdminRolePermissionPreview,
  type AdminRoleView
} from "@/api/admin";
import { errorMessage } from "@/api/errors";
import { navItems } from "@/router/routes";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppModal from "@/components/ui/AppModal.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import FormField from "@/components/ui/FormField.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";

/**
 * 角色与权限（`P6` 一轮只读矩阵；二轮 `T-P615` 在线改授权）。
 *
 * <p>三步式编辑，刻意不做"点勾就保存"：
 * <ol>
 *   <li>勾选目标权限集（本地态，不影响线上）；</li>
 *   <li>**服务端**算差异并给出影响人数（前端不自行计算 diff）；</li>
 *   <li>填写原因 → 二次确认 → 提交（角色代次 +1，持有者 3 秒内需重新登录）。</li>
 * </ol>
 *
 * <p>不能编辑自己持有的角色：后端会 403，前端也提前禁用并说明原因，
 * 避免管理员点了才看到失败。
 */
const auth = useAuthStore();
const ui = useUiStore();

const roles = ref<AdminRoleView[]>([]);
const groups = ref<AdminPermissionGroup[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);

const canWrite = computed(() => auth.hasPerm("sys:role:write"));

const menuNames = new Map([
  ...navItems.map(({ path, title }) => [path, title] as const),
  ["/qc", "质检"],
  ["/after-sales", "售后处理"],
  ["/reports", "维修报告"]
]);
const moduleNames: Record<string, string> = {
  ORDER: "工单", DIAGNOSIS: "故障诊断", QUOTE: "报价", QC: "质检", REPORT: "报告",
  PART: "配件库存", AFTER_SALES: "售后事件", REPAIR: "维修", CUSTOMER: "客户档案", DEVICE: "设备档案",
  KB: "知识库", ASSISTANT: "故障助手", SYS: "系统管理", ATTACHMENT: "附件", FINANCE: "财务"
};

const permissionNames = computed(() => new Map(
  groups.value.flatMap((group) => group.items.map(({ code, name }) => [code, name] as const))
));

function menuLabels(paths: string[]): string[] {
  return [...new Set(paths.map((path) => menuNames.get(path) ?? "其他页面"))];
}

const matrix = computed(() =>
  groups.value.map((group) => ({
    module: group.module,
    items: group.items.map((item) => ({
      code: item.code,
      name: item.name,
      granted: Object.fromEntries(roles.value.map((role) => [role.code, role.permissions.includes(item.code)]))
    }))
  }))
);

const totalPerms = computed(() => groups.value.reduce((sum, group) => sum + group.items.length, 0));

// ---------------------------------------------------------------- 编辑态
const editing = ref<AdminRoleView | null>(null);
const draft = ref<string[]>([]);
const preview = ref<AdminRolePermissionPreview | null>(null);
const reason = ref("");
const previewing = ref(false);
const submitting = ref(false);
const editError = ref<string | null>(null);

const draftSet = computed(() => new Set(draft.value));
const canPreview = computed(() => !!editing.value && !previewing.value && !submitting.value);
const canSubmit = computed(
  () => !!preview.value && reason.value.trim().length >= 2 && !submitting.value && !previewing.value
);

function holdsRole(code: string): boolean {
  return auth.roles.includes(code);
}

function openEdit(role: AdminRoleView): void {
  if (!canWrite.value) {
    return;
  }
  if (holdsRole(role.code)) {
    ui.pushToast("danger", "不能编辑自己持有的角色", "请由另一位管理员操作（防自我提权）");
    return;
  }
  editing.value = role;
  draft.value = [...role.permissions];
  preview.value = null;
  reason.value = "";
  editError.value = null;
}

function closeEdit(): void {
  if (submitting.value) {
    return;
  }
  editing.value = null;
  preview.value = null;
}

function toggle(code: string): void {
  if (draftSet.value.has(code)) {
    draft.value = draft.value.filter((item) => item !== code);
  } else {
    draft.value = [...draft.value, code];
  }
  // 任何勾选变化都会让旧预览失效：防止"看的是 A 方案、提交的是 B 方案"。
  preview.value = null;
}

async function doPreview(): Promise<void> {
  if (!editing.value || !canPreview.value) {
    return;
  }
  previewing.value = true;
  editError.value = null;
  try {
    preview.value = await adminApi.previewRolePermissions(editing.value.code, draft.value);
  } catch (ex) {
    editError.value = errorMessage(ex, { operation: "保存角色权限", write: true });
  } finally {
    previewing.value = false;
  }
}

async function submit(): Promise<void> {
  if (!editing.value || !preview.value || !canSubmit.value) {
    return;
  }
  submitting.value = true;
  editError.value = null;
  try {
    const result = await adminApi.updateRolePermissions(editing.value.code, {
      permCodes: draft.value,
      expectedVersion: preview.value.currentVersion,
      reason: reason.value.trim()
    });
    ui.pushToast("success", "授权已更新", result.message);
    editing.value = null;
    preview.value = null;
    await load();
  } catch (ex) {
    editError.value = errorMessage(ex, { operation: "更新角色状态", write: true });
  } finally {
    submitting.value = false;
  }
}

async function load() {
  loading.value = true;
  error.value = null;
  try {
    const [roleList, catalog] = await Promise.all([adminApi.roles(), adminApi.permissions()]);
    roles.value = roleList;
    groups.value = catalog;
  } catch (ex) {
    error.value = errorMessage(ex, { operation: "加载角色权限" });
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="page page-stack admin-roles">
    <PageHeader
      title="角色与权限"
      eyebrow="系统管理"
    />

    <ErrorState v-if="error" :message="error" @retry="load" />
    <LoadingState v-else-if="loading" variant="table" :rows="6" />

    <template v-else>
      <div class="summary">
        <article v-for="role in roles" :key="role.code" class="summary__card">
          <header>
            <h2>{{ role.name }}</h2>
          </header>
          <p class="summary__meta">{{ role.staffCount }} 名在用员工 · {{ role.permCount }} 项权限</p>
          <p class="summary__menus">
            <span v-for="menu in menuLabels(role.menus)" :key="menu" class="chip">{{ menu }}</span>
            <span v-if="role.menus.length === 0" class="muted">无页面入口</span>
          </p>
          <div v-if="canWrite" class="summary__actions">
            <AppButton
              size="sm"
              variant="secondary"
              :disabled="holdsRole(role.code)"
              :title="holdsRole(role.code) ? '你持有该角色，请由另一位管理员编辑' : '编辑该角色的权限集'"
              @click="openEdit(role)"
            >
              编辑授权
            </AppButton>
            <span v-if="holdsRole(role.code)" class="muted summary__hint">你持有该角色，需他人操作</span>
          </div>
        </article>
      </div>

      <section class="matrix">
        <header class="matrix__head">
          <h2>权限矩阵</h2>
          <p>{{ roles.length }} 个角色 · {{ totalPerms }} 项权限</p>
        </header>
        <div class="matrix__scroll" role="region" aria-label="权限矩阵（可横向滚动）" tabindex="0">
          <table>
            <caption class="visually-hidden">角色权限表</caption>
            <thead>
              <tr>
                <th scope="col" class="matrix__perm">权限</th>
                <th v-for="role in roles" :key="role.code" scope="col">{{ role.name }}</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="group in matrix" :key="group.module">
                <tr class="matrix__group">
                  <th scope="rowgroup" :colspan="roles.length + 1">{{ moduleNames[group.module] ?? "其他权限" }}</th>
                </tr>
                <tr v-for="item in group.items" :key="item.code">
                  <th scope="row" class="matrix__perm">
                    <span>{{ item.name || "未命名权限" }}</span>
                  </th>
                  <td v-for="role in roles" :key="role.code" :class="{ yes: item.granted[role.code] }">
                    <span v-if="item.granted[role.code]" aria-label="已授权">✓</span>
                    <span v-else class="no" aria-label="未授权">—</span>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>
        <p class="matrix__note">
          更改授权后，持有该角色的员工需要重新登录。
        </p>
      </section>

      <AppModal
        :open="!!editing"
        :title="editing ? `编辑授权 · ${editing.name}` : '编辑授权'"
        description="勾选目标权限集，预览变更，填写原因后提交。提交后相关账号需要重新登录。"
        size="lg"
        :close-on-backdrop="false"
        @close="closeEdit"
      >
        <div v-if="editing" class="editor">
          <p class="editor__meta">
            当前 {{ editing.permissions.length }} 项 · 目标 {{ draft.length }} 项
          </p>

          <div class="editor__groups">
            <section v-for="group in groups" :key="group.module" class="editor__group">
              <h3>{{ moduleNames[group.module] ?? "其他权限" }}</h3>
              <label v-for="item in group.items" :key="item.code" class="editor__row">
                <input
                  type="checkbox"
                  :checked="draftSet.has(item.code)"
                  :data-perm="item.code"
                  @change="toggle(item.code)"
                />
                <span>{{ item.name || "未命名权限" }}</span>
              </label>
            </section>
          </div>

          <div v-if="preview" class="diff" role="status">
            <p class="diff__title">变更预览</p>
            <p v-if="preview.added.length === 0 && preview.removed.length === 0" class="muted">没有变化。</p>
            <p v-if="preview.added.length" class="diff__line">
              <span class="diff__tag diff__tag--add">新增</span>
              <span v-for="code in preview.added" :key="code" class="chip chip--add">{{ permissionNames.get(code) ?? "未命名权限" }}</span>
            </p>
            <p v-if="preview.removed.length" class="diff__line">
              <span class="diff__tag diff__tag--remove">移除</span>
              <span v-for="code in preview.removed" :key="code" class="chip chip--remove">{{ permissionNames.get(code) ?? "未命名权限" }}</span>
            </p>
            <ul v-if="preview.warnings.length" class="diff__warnings">
              <li v-for="warning in preview.warnings" :key="warning">{{ warning }}</li>
            </ul>
          </div>

          <FormField label="变更原因" for-id="role-perm-reason" required>
            <input
              id="role-perm-reason"
              v-model="reason"
              class="input"
              maxlength="200"
              placeholder="例如：客服需要代客户确认报价"
            />
          </FormField>

          <div v-if="editError" class="editor__error" role="alert">{{ editError }}</div>
        </div>

        <template #footer>
          <AppButton variant="ghost" :disabled="submitting" @click="closeEdit">取消</AppButton>
          <AppButton variant="secondary" :loading="previewing" :disabled="!canPreview" @click="doPreview">
            预览差异
          </AppButton>
          <AppButton variant="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
            确认提交
          </AppButton>
        </template>
      </AppModal>
    </template>
  </section>
</template>

<style scoped>
.admin-roles {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.summary {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: var(--space-4);
}
.summary__card {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  padding: var(--space-4) var(--space-5);
  box-shadow: var(--shadow-xs);
}
.summary__card header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}
.summary__card h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.summary__meta {
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.summary__menus {
  margin-top: var(--space-3);
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1);
}
.summary__actions {
  margin-top: var(--space-3);
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}
.summary__hint {
  font-size: 11px;
}
.chip {
  padding: 1px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-tertiary);
  font-size: 11px;
}
.chip--add {
  background: var(--color-success-soft, #e6f4ea);
  color: var(--color-success, #1a7f37);
}
.chip--remove {
  background: var(--color-danger-soft, #fde8e8);
  color: var(--color-danger, #b42318);
  text-decoration: line-through;
}
.matrix {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-xs);
  overflow: hidden;
}
.matrix__head {
  padding: var(--space-4) var(--space-6);
  border-bottom: var(--border-default);
}
.matrix__head h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.matrix__head p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.matrix__scroll {
  overflow: auto;
  max-height: 620px;
}
table {
  width: 100%;
  border-collapse: collapse;
  min-width: 760px;
  font-size: var(--text-sm);
}
th,
td {
  padding: var(--space-2) var(--space-3);
  border-bottom: 1px solid var(--color-border-subtle, #eef0f3);
  text-align: left;
}
thead th {
  position: sticky;
  top: 0;
  background: var(--color-surface);
  z-index: 1;
  font-size: var(--text-xs);
  color: var(--color-text-secondary);
}
.matrix__perm {
  width: 320px;
}
.matrix__group th {
  background: var(--color-surface-muted, #f7f8fa);
  font-size: var(--text-xs);
  letter-spacing: 0.04em;
  color: var(--color-text-secondary);
}
td {
  text-align: center;
  color: var(--color-text-tertiary);
}
td.yes {
  color: var(--color-success, #1a7f37);
  font-weight: var(--weight-semibold);
}
.no {
  opacity: 0.4;
}
.matrix__note {
  padding: var(--space-3) var(--space-6) var(--space-4);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  border-top: var(--border-default);
}
.editor {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.editor__meta {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.editor__groups {
  max-height: 320px;
  overflow: auto;
  border: var(--border-default);
  border-radius: var(--radius-md);
  padding: var(--space-3);
}
.editor__group h3 {
  font-size: var(--text-xs);
  color: var(--color-text-tertiary);
  letter-spacing: 0.04em;
  margin: var(--space-2) 0 var(--space-1);
}
.editor__row {
  display: grid;
  grid-template-columns: auto minmax(180px, auto) 1fr;
  align-items: center;
  gap: var(--space-2);
  padding: 3px 0;
  font-size: var(--text-sm);
}
.diff {
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-md);
  padding: var(--space-3);
  font-size: var(--text-xs);
}
.diff__title {
  font-weight: var(--weight-semibold);
  margin-bottom: var(--space-2);
}
.diff__line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-1);
  margin-bottom: var(--space-1);
}
.diff__tag {
  font-weight: var(--weight-semibold);
}
.diff__tag--add {
  color: var(--color-success, #1a7f37);
}
.diff__tag--remove {
  color: var(--color-danger, #b42318);
}
.diff__warnings {
  margin-top: var(--space-2);
  padding-left: var(--space-4);
  color: var(--color-warning, #8a5a00);
  list-style: disc;
}
.editor__error {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft, #fde8e8);
  color: var(--color-danger, #b42318);
  font-size: var(--text-sm);
}
</style>
