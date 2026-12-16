<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  adminApi,
  type AdminConfigHistory,
  type AdminRuntimeConfig,
  type AdminSystemView
} from "@/api/admin";
import { aiAdminApi, CLEAR_KEY, type AiProvider, type AiTestResult } from "@/api/ai";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppModal from "@/components/ui/AppModal.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import FormField from "@/components/ui/FormField.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";
import type { Tone } from "@/utils/orderStatus";

/**
 * 系统配置（`ROUND-2` / 三 / 3.2 + 六）。
 *
 * <p><b>三块内容，按"谁能改"分开</b>：
 * <ol>
 *   <li><b>AI 服务</b>：管理员在线改，保存即生效（地址 / 模型 / 密钥 / 启用）；</li>
 *   <li><b>运行环境</b>：只读状态。只显示"能不能用"，不显示 schema 名、迁移版本、目录绝对路径；</li>
 *   <li><b>路由与限额</b>：改完数秒内生效，有版本与历史。</li>
 * </ol>
 *
 * <p><b>密钥纪律</b>：页面上永远看不到已保存的 Key。输入框留空 = 不变，"清除密钥"才删。
 * 接口不返回明文，因此这里也没有"显示/隐藏密钥"这种必然泄露的交互。
 */
const auth = useAuthStore();
const ui = useUiStore();

const view = ref<AdminSystemView | null>(null);
const runtimeConfigs = ref<AdminRuntimeConfig[]>([]);
const providers = ref<AiProvider[]>([]);
const loading = ref(true);
const error = ref<string | null>(null);

const canWriteConfig = computed(() => auth.hasPerm("sys:config:write"));
const canWriteAi = computed(() => auth.hasPerm("sys:ai:write"));

/* ------------------------------ AI 表单 ------------------------------ */

interface ProviderForm {
  baseUrl: string;
  model: string;
  models: string;
  structuredOutput: string;
  apiKey: string;
  enabled: boolean;
  version: number;
}

const forms = ref<Record<string, ProviderForm>>({});
const saving = ref<string | null>(null);
const testing = ref<string | null>(null);
const refreshing = ref<string | null>(null);
const testResults = ref<Record<string, AiTestResult | null>>({});

function isEdited(row: AiProvider): boolean {
  const draft = forms.value[row.code];
  return !!draft && (draft.apiKey !== "" || draft.baseUrl !== row.baseUrl || draft.model !== row.model
    || draft.enabled !== row.enabled || draft.structuredOutput !== row.structuredOutput);
}

function syncForms(rows: AiProvider[]): void {
  const next = { ...forms.value };
  for (const row of rows) {
    next[row.code] = {
      baseUrl: row.baseUrl,
      model: row.model,
      models: row.models.join(","),
      structuredOutput: row.structuredOutput,
      apiKey: "",
      enabled: row.enabled,
      version: row.version
    };
  }
  forms.value = next;
}

const localProvider = computed(() => providers.value.find((item) => item.kind === "LOCAL") ?? null);
const cloudProvider = computed(() => providers.value.find((item) => item.kind === "CLOUD") ?? null);
const shownProviders = computed(() =>
  [localProvider.value, cloudProvider.value].filter((item): item is AiProvider => !!item)
);

function toneOf(status: string): Tone {
  return status === "ONLINE" ? "success" : status === "OFFLINE" ? "danger"
    : status === "UNCONFIGURED" ? "warning" : "neutral";
}

async function saveProvider(row: AiProvider): Promise<void> {
  const form = forms.value[row.code];
  if (!form || saving.value) {
    return;
  }
  saving.value = row.code;
  try {
    const updated = await aiAdminApi.update(row.code, {
      baseUrl: form.baseUrl.trim(),
      model: form.model.trim(),
      models: form.models.split(",").map((item) => item.trim()).filter(Boolean),
      structuredOutput: form.structuredOutput,
      // 留空 = 保持原 Key；只有明确输入才覆盖
      apiKey: form.apiKey.trim() ? form.apiKey.trim() : undefined,
      enabled: form.enabled,
      expectedVersion: form.version
    });
    providers.value = providers.value.map((item) => (item.code === updated.code ? updated : item));
    syncForms([updated]);
    testResults.value[row.code] = null;
    ui.pushToast("success", `${updated.displayName} 已保存`);
  } catch (ex) {
    ui.pushToast("danger", "模型配置", errorMessage(ex, { operation: "保存模型配置", write: true }));
  } finally {
    saving.value = null;
  }
}

async function testProvider(row: AiProvider): Promise<void> {
  if (testing.value) {
    return;
  }
  testing.value = row.code;
  testResults.value = { ...testResults.value, [row.code]: null };
  try {
    const result = await aiAdminApi.test(row.code);
    testResults.value = { ...testResults.value, [row.code]: result };
    await reloadProviders();
  } catch (ex) {
    testResults.value = {
      ...testResults.value,
      [row.code]: { ok: false, status: "OFFLINE", message: errorMessage(ex), models: [], latencyMs: null }
    };
  } finally {
    testing.value = null;
  }
}

async function refreshModels(row: AiProvider): Promise<void> {
  if (refreshing.value) {
    return;
  }
  refreshing.value = row.code;
  try {
    const updated = await aiAdminApi.refreshModels(row.code);
    providers.value = providers.value.map((item) => (item.code === updated.code ? updated : item));
    syncForms([updated]);
    testResults.value[row.code] = null;
    ui.pushToast("success", "模型列表已刷新", `${updated.displayName} 当前可用 ${updated.models.length} 个模型。`);
  } catch (ex) {
    ui.pushToast("danger", "模型状态", errorMessage(ex, { operation: "刷新模型状态" }));
  } finally {
    refreshing.value = null;
  }
}

async function clearKey(row: AiProvider): Promise<void> {
  const form = forms.value[row.code];
  if (!form || saving.value) {
    return;
  }
  saving.value = row.code;
  try {
    const updated = await aiAdminApi.update(row.code, {
      baseUrl: form.baseUrl.trim(),
      model: form.model.trim(),
      models: form.models.split(",").map((item) => item.trim()).filter(Boolean),
      structuredOutput: form.structuredOutput,
      apiKey: CLEAR_KEY,
      enabled: false,
      expectedVersion: form.version
    });
    providers.value = providers.value.map((item) => (item.code === updated.code ? updated : item));
    syncForms([updated]);
    testResults.value[row.code] = null;
    ui.pushToast("info", "密钥已清除", "云端模型将显示为「未配置」，用户端会回落到本地模型。");
  } catch (ex) {
    ui.pushToast("danger", "模型配置", errorMessage(ex, { operation: "清除模型凭据", write: true }));
  } finally {
    saving.value = null;
  }
}

async function reloadProviders(): Promise<void> {
  try {
    const rows = await aiAdminApi.list();
    const changed = new Set(providers.value.filter(isEdited).map((row) => row.code));
    providers.value = rows;
    syncForms(rows.filter((row) => !changed.has(row.code)));
  } catch {
    // 状态刷新失败不影响其它配置区
  }
}

/* ------------------------------ 运行期参数编辑 ------------------------------ */

const editing = ref<AdminRuntimeConfig | null>(null);
const editValue = ref("");
const editReason = ref("");
const editBusy = ref(false);
const editError = ref<string | null>(null);

const historyTarget = ref<AdminRuntimeConfig | null>(null);
const history = ref<AdminConfigHistory[]>([]);
const historyLoading = ref(false);
const historyError = ref<string | null>(null);
const rollbackBusy = ref(false);

const editValid = computed(() => {
  const target = editing.value;
  if (!target) {
    return false;
  }
  const value = editValue.value.trim();
  if (value.length === 0 || editReason.value.trim().length < 2) {
    return false;
  }
  if (target.valueType === "INT") {
    const parsed = Number(value);
    if (!Number.isFinite(parsed)) return false;
    if (target.minValue !== null && parsed < target.minValue) return false;
    if (target.maxValue !== null && parsed > target.maxValue) return false;
  }
  return true;
});

function openEdit(config: AdminRuntimeConfig): void {
  editing.value = config;
  editValue.value = config.value;
  editReason.value = "";
  editError.value = null;
}

async function submitEdit(): Promise<void> {
  const target = editing.value;
  if (!target || !editValid.value || editBusy.value) {
    return;
  }
  editBusy.value = true;
  editError.value = null;
  try {
    const updated = await adminApi.updateConfig(target.key, {
      value: editValue.value.trim(),
      expectedVersion: target.version,
      reason: editReason.value.trim()
    });
    ui.pushToast("success", "配置已更新", `${updated.label} → ${updated.value}`);
    editing.value = null;
    await load();
  } catch (ex) {
    editError.value = errorMessage(ex, { operation: "保存系统设置", write: true });
  } finally {
    editBusy.value = false;
  }
}

async function openHistory(config: AdminRuntimeConfig): Promise<void> {
  historyTarget.value = config;
  history.value = [];
  historyError.value = null;
  historyLoading.value = true;
  try {
    history.value = await adminApi.configHistory(config.key);
  } catch (ex) {
    historyError.value = errorMessage(ex, { operation: "加载设置历史" });
  } finally {
    historyLoading.value = false;
  }
}

async function rollback(item: AdminConfigHistory): Promise<void> {
  const target = historyTarget.value;
  if (!target || rollbackBusy.value) {
    return;
  }
  rollbackBusy.value = true;
  historyError.value = null;
  try {
    const updated = await adminApi.rollbackConfig(target.key, {
      targetVersion: item.newVersion,
      reason: `回滚至 v${item.newVersion}`
    });
    ui.pushToast("success", "已回滚", `${updated.label} → ${updated.value}`);
    await openHistory(updated);
    await load();
  } catch (ex) {
    historyError.value = errorMessage(ex, { operation: "恢复系统设置", write: true });
  } finally {
    rollbackBusy.value = false;
  }
}

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const [system, configs, rows] = await Promise.all([
      adminApi.system(),
      adminApi.configs(),
      aiAdminApi.list()
    ]);
    view.value = system;
    runtimeConfigs.value = configs;
    providers.value = rows;
    syncForms(rows);
  } catch (ex) {
    error.value = errorMessage(ex, { operation: "加载系统设置" });
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="page page-stack admin-config">
    <PageHeader
      title="系统配置"
      eyebrow="系统"
    />

    <ErrorState v-if="error" :message="error" @retry="load" />
    <LoadingState v-else-if="loading" variant="table" :rows="6" />

    <template v-else-if="view">
      <!-- 1. AI 服务 -->
      <section class="card ai">
        <div class="card-header">
          <div>
            <h2 class="card-title">助手模型</h2>
            <p class="card-subtitle">
              云端模型会处理脱敏后的请求内容。
            </p>
          </div>
          <AppButton variant="ghost" size="sm" icon="refresh" @click="reloadProviders">刷新状态</AppButton>
        </div>

        <div class="ai__grid">
          <article v-for="row in shownProviders" :key="row.code" class="provider">
            <header class="provider__head">
              <div>
                <h3 class="provider__name">{{ row.displayName }}</h3>
                <p class="provider__meta">
                  {{ row.kind === "LOCAL" ? "本地服务" : "云端服务" }}
                </p>
              </div>
              <StatusBadge :label="row.statusLabel" :tone="toneOf(row.status)" />
            </header>

            <p v-if="row.statusDetail" class="provider__detail">{{ row.statusDetail }}</p>

            <div v-if="forms[row.code]" class="provider__fields">
              <label class="field">
                <span>服务地址</span>
                <input v-model="forms[row.code].baseUrl" type="text" :disabled="!canWriteAi || saving === row.code || refreshing === row.code" autocomplete="off" />
              </label>
              <label class="field">
                <span>默认模型</span>
                <input v-model="forms[row.code].model" type="text" :list="`models-${row.code}`"
                       :disabled="!canWriteAi || saving === row.code || refreshing === row.code" autocomplete="off" />
                <datalist :id="`models-${row.code}`">
                  <option v-for="model in row.models" :key="model" :value="model" />
                </datalist>
              </label>

              <label v-if="row.kind === 'CLOUD'" class="field field--wide">
                <span>
                  API Key
                  <em v-if="row.keyHint" class="field__hint">已保存：{{ row.keyHint }}</em>
                  <em v-else class="field__hint field__hint--warn">尚未配置</em>
                </span>
                <input
                  v-model="forms[row.code].apiKey"
                  type="password"
                  autocomplete="new-password"
                  :disabled="!canWriteAi || saving === row.code || refreshing === row.code"
                  placeholder="留空保留原密钥"
                />
              </label>

              <label v-if="row.kind === 'CLOUD'" class="field">
                <span>结构化输出</span>
                <select v-model="forms[row.code].structuredOutput" :disabled="!canWriteAi || saving === row.code || refreshing === row.code">
                  <option value="json_object">JSON 对象</option>
                  <option value="json_schema">严格格式</option>
                  <option value="none">不约束</option>
                </select>
              </label>

              <label class="field field--switch">
                <input v-model="forms[row.code].enabled" type="checkbox" :disabled="!canWriteAi || saving === row.code || refreshing === row.code" />
                <span>对用户开放切换</span>
              </label>
            </div>

            <p v-if="isEdited(row)" class="provider__detail">保存后可测试连接并刷新模型。</p>
            <p v-else-if="testResults[row.code]" class="provider__test" :class="{ 'is-ok': testResults[row.code]?.ok }">
              {{ testResults[row.code]?.message }}
              <span v-if="testResults[row.code]?.latencyMs !== null"> · {{ testResults[row.code]?.latencyMs }}ms</span>
            </p>

            <footer class="provider__actions">
              <AppButton
                v-if="canWriteAi"
                size="sm"
                :loading="saving === row.code"
                :disabled="!!saving || !!testing || !!refreshing"
                @click="saveProvider(row)"
              >
保存
</AppButton>
              <AppButton
                v-if="canWriteAi"
                size="sm"
                variant="secondary"
                :loading="testing === row.code"
                :disabled="isEdited(row) || !!saving || !!testing || !!refreshing"
                @click="testProvider(row)"
              >
连接测试
</AppButton>
              <AppButton
                v-if="canWriteAi"
                size="sm"
                variant="secondary"
                :loading="refreshing === row.code"
                :disabled="isEdited(row) || !!saving || !!testing || !!refreshing"
                @click="refreshModels(row)"
              >
刷新模型
</AppButton>
              <AppButton
                v-if="canWriteAi && row.kind === 'CLOUD' && row.keyHint"
                size="sm"
                variant="ghost"
                :disabled="isEdited(row) || !!saving || !!testing || !!refreshing"
                @click="clearKey(row)"
              >
清除密钥
</AppButton>
            </footer>
          </article>
        </div>
      </section>

      <!-- 2. 运行环境 -->
      <section class="card env">
        <div class="card-header">
          <div>
            <h2 class="card-title">运行环境</h2>
          </div>
        </div>
        <dl class="env__grid">
          <div>
            <dt>附件存储</dt>
            <dd>
              {{ view.runtime.storageWritable ? "可写" : "不可写" }}
              <StatusBadge :label="view.runtime.storageWritable ? '正常' : '异常'"
                           :tone="view.runtime.storageWritable ? 'success' : 'danger'" />
            </dd>
          </div>
          <div>
            <dt>附件安全扫描</dt>
            <dd>
              {{ view.runtime.scanProvider === "fake" ? "未启用（仅开发环境）" : "已启用" }}
              <StatusBadge v-if="view.runtime.scanProvider === 'fake'" label="需配置" tone="warning" />
            </dd>
          </div>
          <div>
            <dt>知识库向量模型</dt>
            <dd>{{ view.runtime.embeddingModel }}（{{ view.runtime.embeddingDimension }} 维）</dd>
          </div>
        </dl>
      </section>

      <!-- 3. 运行期参数 -->
      <section class="card runtime">
        <div class="card-header">
          <div>
            <h2 class="card-title">路由与限额</h2>
            <p class="card-subtitle">改完数秒内生效，每次修改都留版本与操作记录。</p>
          </div>
        </div>
        <table>
          <caption class="visually-hidden">运行期参数</caption>
          <thead>
            <tr>
              <th scope="col">参数</th>
              <th scope="col">当前值</th>
              <th scope="col">版本</th>
              <th scope="col">最近修改</th>
              <th scope="col" class="col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in runtimeConfigs" :key="item.key">
              <th scope="row">
                <span>{{ item.label }}</span>
                <p class="runtime__desc">{{ item.description }}</p>
              </th>
              <td class="mono">{{ item.value }}</td>
              <td class="mono">v{{ item.version }}</td>
              <td class="runtime__time">{{ item.updatedAt ?? "—" }}</td>
              <td class="col-actions">
                <AppButton v-if="canWriteConfig" variant="ghost" size="sm" @click="openEdit(item)">修改</AppButton>
                <AppButton variant="ghost" size="sm" @click="openHistory(item)">历史</AppButton>
              </td>
            </tr>
          </tbody>
        </table>
      </section>
    </template>

    <!-- 编辑弹窗 -->
    <AppModal :open="!!editing" :title="editing ? `修改「${editing.label}」` : '修改配置'" @close="editing = null">
      <div v-if="editing" class="edit">
        <p class="edit__now">当前值：<span class="mono">{{ editing.value }}</span></p>
        <FormField label="新值" :required="true">
          <input v-model="editValue" type="text" autocomplete="off" />
        </FormField>
        <FormField label="修改原因" :required="true" help="至少 2 个字；会写进变更历史。">
          <input v-model="editReason" type="text" maxlength="100" autocomplete="off" />
        </FormField>
        <p v-if="editError" class="edit__error">{{ editError }}</p>
        <div class="edit__actions">
          <AppButton variant="ghost" @click="editing = null">取消</AppButton>
          <AppButton :disabled="!editValid" :loading="editBusy" @click="submitEdit">保存</AppButton>
        </div>
      </div>
    </AppModal>

    <!-- 历史弹窗 -->
    <AppModal
      :open="!!historyTarget"
      :title="historyTarget ? `「${historyTarget.label}」变更历史` : '变更历史'"
      @close="historyTarget = null"
    >
      <LoadingState v-if="historyLoading" variant="table" :rows="4" />
      <ErrorState v-else-if="historyError" :message="historyError" :retryable="false" />
      <table v-else class="history">
        <thead><tr><th scope="col">版本</th><th scope="col">值</th><th scope="col">操作人</th><th scope="col">时间</th><th scope="col"></th></tr></thead>
        <tbody>
          <tr v-for="item in history" :key="item.newVersion">
            <td class="mono">v{{ item.newVersion }}</td>
            <td class="mono">{{ item.newValue }}</td>
            <td>{{ item.changedBy }}</td>
            <td>{{ item.changedAt ?? "—" }}</td>
            <td>
              <AppButton
                v-if="canWriteConfig && historyTarget && item.newVersion !== historyTarget.version"
                variant="ghost"
                size="sm"
                :loading="rollbackBusy"
                @click="rollback(item)"
              >
回滚
</AppButton>
            </td>
          </tr>
        </tbody>
      </table>
    </AppModal>
  </section>
</template>

<style scoped>
.admin-config { display: flex; flex-direction: column; gap: var(--space-5); }

.ai__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); padding: var(--space-4) var(--space-5); }
.provider { display: flex; flex-direction: column; gap: var(--space-3); padding: var(--space-4); border: var(--border-default); border-radius: var(--radius-lg); background: var(--color-surface-sunken); }
.provider__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-3); }
.provider__name { margin: 0; font-size: var(--text-base); font-weight: var(--weight-semibold); }
.provider__meta { margin: 2px 0 0; color: var(--color-text-tertiary); font-size: 10px; }
.provider__detail { margin: 0; color: var(--color-text-secondary); font-size: var(--text-xs); }
.provider__fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-3); }
.field { display: flex; flex-direction: column; gap: 4px; font-size: var(--text-xs); color: var(--color-text-secondary); }
.field--wide { grid-column: 1 / -1; }
.field input[type="text"],
.field input[type="password"],
.field select {
  padding: 6px 8px;
  border: var(--border-default);
  border-radius: var(--radius-xs);
  background: var(--color-surface);
  color: var(--color-text);
  font-size: var(--text-xs);
}
.field--switch { flex-direction: row; align-items: center; gap: 6px; grid-column: 1 / -1; }
.field__hint { margin-left: 6px; color: var(--color-text-tertiary); font-style: normal; font-size: 10px; }
.field__hint--warn { color: var(--color-warning); }
.provider__test { margin: 0; padding: 6px 8px; border-radius: var(--radius-xs); background: var(--color-danger-soft, #fdf1f1); color: var(--color-danger, #d64545); font-size: 11px; }
.provider__test.is-ok { background: var(--color-success-soft, #eef8f1); color: var(--color-success, #1a9d5a); }
.provider__actions { display: flex; flex-wrap: wrap; gap: var(--space-2); }

.env__grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--space-4); margin: 0; padding: var(--space-4) var(--space-5); }
.env__grid dt { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.env__grid dd { margin: var(--space-1) 0 0; display: flex; align-items: center; gap: 6px; font-size: var(--text-sm); }

table { width: 100%; border-collapse: collapse; }
thead th { padding: var(--space-3) var(--space-5); background: var(--color-surface-sunken); color: var(--color-text-tertiary); font-size: var(--text-xs); text-align: left; }
tbody th, tbody td { padding: var(--space-3) var(--space-5); border-top: var(--border-default); font-size: var(--text-sm); color: var(--color-text-secondary); text-align: left; vertical-align: top; }
tbody th { font-weight: var(--weight-regular); color: var(--color-text); }
.runtime__desc { margin: 2px 0 0; color: var(--color-text-tertiary); font-size: 10px; font-weight: var(--weight-regular); }
.runtime__time { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.col-actions { text-align: right; white-space: nowrap; }

.edit { display: flex; flex-direction: column; gap: var(--space-3); }
.edit__now { margin: 0; color: var(--color-text-secondary); font-size: var(--text-xs); }
.edit__error { margin: 0; color: var(--color-danger, #d64545); font-size: var(--text-xs); }
.edit__actions { display: flex; justify-content: flex-end; gap: var(--space-2); }
.history { width: 100%; }

@media (max-width: 1100px) {
  .ai__grid, .env__grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
