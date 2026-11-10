<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import {
  adminApi,
  type AdminConfigHistory,
  type AdminConfigItem,
  type AdminRuntimeConfig,
  type AdminSystemView
} from "@/api/admin";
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

/**
 * 系统配置与运行状态（`P6` 一轮只读；二轮 `T-P616` 增加运行期配置中心）。
 *
 * <p>两类配置**分开展示**，因为它们生效方式不同：
 * <ol>
 *   <li><b>运行期配置</b>（DB）：改完 5 秒内对所有实例生效，有版本、历史与回滚；</li>
 *   <li><b>部署配置</b>（环境变量）：改完要重启，页面只读——不做"改了没反应"的假入口。</li>
 * </ol>
 *
 * <p>敏感项（模型 Key / 数据库口令 / 存储密钥）永不回显，只显示"已配置/未配置"；
 * 它们也**不在**运行期配置表里，因此没有"在线改密钥"的入口。
 */
const auth = useAuthStore();
const ui = useUiStore();

const view = ref<AdminSystemView | null>(null);
const runtimeConfigs = ref<AdminRuntimeConfig[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);

const canWrite = computed(() => auth.hasPerm("sys:config:write"));

const deployGroups = computed(() => {
  if (!view.value) {
    return [] as Array<{ name: string; items: AdminConfigItem[] }>;
  }
  const bucket = new Map<string, AdminConfigItem[]>();
  for (const item of view.value.config) {
    const prefix = item.key.split(".")[0];
    const name = LABELS[prefix] ?? prefix;
    if (!bucket.has(name)) {
      bucket.set(name, []);
    }
    bucket.get(name)!.push(item);
  }
  return Array.from(bucket.entries()).map(([name, items]) => ({ name, items }));
});

const LABELS: Record<string, string> = {
  db: "数据库",
  storage: "附件存储",
  scan: "附件扫描",
  kb: "知识库",
  chat: "生成模型",
  routing: "路由与降级",
  limits: "限额与预算",
  upload: "上限制约"
};

function tone(state: string): "success" | "warning" | "danger" | "neutral" {
  if (state === "READY") return "success";
  if (state === "WARNING") return "warning";
  if (state === "MISSING") return "danger";
  return "neutral";
}

// ---------------------------------------------------------------- 编辑
const editing = ref<AdminRuntimeConfig | null>(null);
const editValue = ref("");
const editReason = ref("");
const editBusy = ref(false);
const editError = ref<string | null>(null);

// ---------------------------------------------------------------- 历史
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
    if (!Number.isFinite(parsed)) {
      return false;
    }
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
    ui.pushToast("success", "配置已更新", `${updated.label} → ${updated.value}（5 秒内对所有实例生效）`);
    editing.value = null;
    await load();
  } catch (ex) {
    editError.value = errorMessage(ex);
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
    historyError.value = errorMessage(ex);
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
    historyError.value = errorMessage(ex);
  } finally {
    rollbackBusy.value = false;
  }
}

async function load() {
  loading.value = true;
  error.value = null;
  try {
    const [system, configs] = await Promise.all([adminApi.system(), adminApi.configs()]);
    view.value = system;
    runtimeConfigs.value = configs;
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="page page-stack admin-system">
    <PageHeader
      title="系统配置与运行状态"
      eyebrow="系统管理"
      description="运行期配置改完 5 秒内生效（有版本、历史与回滚）；部署配置来自环境变量，修改需重启。敏感值只显示是否就绪，且不提供在线修改入口。"
    />

    <ErrorState v-if="error" :message="error" @retry="load" />
    <LoadingState v-else-if="loading" variant="table" :rows="6" />

    <template v-else-if="view">
      <ul v-if="view.notices.length" class="notices">
        <li v-for="notice in view.notices" :key="notice">{{ notice }}</li>
      </ul>

      <section class="runtime">
        <header>
          <h2>运行状态</h2>
          <p>真实连接与版本，不是配置回显。</p>
        </header>
        <dl>
          <div><dt>数据库</dt><dd class="mono">{{ view.runtime.dbSchema }}</dd></div>
          <div><dt>运行账号</dt><dd class="mono">{{ view.runtime.dbUser }}</dd></div>
          <div><dt>迁移版本</dt><dd class="mono">V{{ view.runtime.schemaVersion }}</dd></div>
          <div><dt>附件存储</dt><dd>{{ view.runtime.storageProvider }} · {{ view.runtime.storageRoot }}</dd></div>
          <div>
            <dt>附件扫描</dt>
            <dd>
              {{ view.runtime.scanProvider }}
              <StatusBadge v-if="view.runtime.scanProvider === 'fake'" label="仅测试" tone="warning" />
            </dd>
          </div>
          <div><dt>向量模型</dt><dd>{{ view.runtime.embeddingProvider }} / {{ view.runtime.embeddingModel }}（{{ view.runtime.embeddingDimension }}d）</dd></div>
          <div><dt>本地生成</dt><dd>{{ view.runtime.chatProvider }} / {{ view.runtime.chatModel }}</dd></div>
          <div>
            <dt>云端通道</dt>
            <dd>
              {{ view.runtime.cloudConfigured ? "凭据已配置" : "未配置" }} ·
              {{ view.runtime.cloudEnabled ? "管理员已授权" : "未授权" }}
            </dd>
          </div>
          <div><dt>默认路由</dt><dd>{{ view.runtime.routingMode }}（降级{{ view.runtime.allowCloudFallback ? "允许" : "禁止" }}）</dd></div>
        </dl>
      </section>

      <section class="config config--editable">
        <header>
          <div>
            <h2>运行期配置</h2>
            <p>存在数据库里，5 秒内对本实例与其它实例生效；每次修改有版本、操作人、原因与历史。</p>
          </div>
          <p class="config__hint">DB 值覆盖环境变量（仅限下表这些键）</p>
        </header>
        <table>
          <caption class="visually-hidden">运行期配置</caption>
          <thead>
            <tr>
              <th scope="col">配置</th>
              <th scope="col">当前值</th>
              <th scope="col">版本 / 来源</th>
              <th scope="col">最近修改</th>
              <th scope="col" class="col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in runtimeConfigs" :key="item.key">
              <th scope="row">
                <span>{{ item.label }}</span>
                <em class="mono">{{ item.key }}</em>
                <p class="config__desc">{{ item.description }}</p>
              </th>
              <td>
                <span class="value">{{ item.value }}</span>
                <span v-if="item.valueType === 'BOOL'" class="mono value__hint">{{ item.value === "true" ? "开启" : "关闭" }}</span>
              </td>
              <td>
                <span class="mono">v{{ item.version }}</span>
                <StatusBadge
                  :label="item.source === 'ENV' ? '部署配置' : item.source === 'DB' ? '配置中心' : item.source"
                  :tone="item.source === 'DB' ? 'success' : 'neutral'"
                  :dot="false"
                />
                <p v-if="item.deploymentDiffers" class="config__desc">
                  部署值为 <span class="mono">{{ item.deploymentValue }}</span>，该键已由配置中心接管，
                  环境变量不再覆盖；如需回退到部署值，请改回该值。
                </p>
              </td>
              <td class="note">
                {{ item.updatedBy || "—" }}<br />
                <span class="mono">{{ item.updatedAt ? item.updatedAt.replace("T", " ").slice(0, 19) : "—" }}</span>
              </td>
              <td class="col-actions">
                <AppButton v-if="canWrite" size="sm" variant="secondary" @click="openEdit(item)">修改</AppButton>
                <AppButton size="sm" variant="ghost" @click="openHistory(item)">历史</AppButton>
              </td>
            </tr>
          </tbody>
        </table>
      </section>

      <section v-for="group in deployGroups" :key="group.name" class="config">
        <header>
          <h2>{{ group.name }}<span class="config__badge">部署配置 · 只读</span></h2>
        </header>
        <table>
          <caption class="visually-hidden">{{ group.name }} 配置</caption>
          <thead>
            <tr>
              <th scope="col">配置</th>
              <th scope="col">当前值</th>
              <th scope="col">状态</th>
              <th scope="col">说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in group.items" :key="item.key">
              <th scope="row">
                <span>{{ item.label }}</span>
                <em class="mono">{{ item.key }}</em>
              </th>
              <td class="mono">
                {{ item.sensitive ? (item.value === "已配置" ? "已配置（不显示）" : item.value) : item.value }}
              </td>
              <td>
                <StatusBadge :label="item.state" :tone="tone(item.state)" />
                <span v-if="item.restartRequired" class="restart">重启生效</span>
              </td>
              <td class="note">{{ item.note }}</td>
            </tr>
          </tbody>
        </table>
      </section>
    </template>

    <!-- 修改配置 -->
    <AppModal
      :open="!!editing"
      :title="editing ? `修改配置 · ${editing.label}` : '修改配置'"
      :description="editing ? editing.description || '' : ''"
      size="sm"
      :close-on-backdrop="false"
      @close="editing = null"
    >
      <div v-if="editing" class="form">
        <FormField label="配置键" for-id="cfg-key">
          <input id="cfg-key" class="input mono" :value="editing.key" disabled />
        </FormField>
        <FormField label="新值" for-id="cfg-value" required :hint="`当前版本 v${editing.version}`">
          <select v-if="editing.valueType === 'ENUM'" id="cfg-value" v-model="editValue" class="input">
            <option v-for="option in editing.enumValues" :key="option" :value="option">{{ option }}</option>
          </select>
          <select v-else-if="editing.valueType === 'BOOL'" id="cfg-value" v-model="editValue" class="input">
            <option value="true">true（开启）</option>
            <option value="false">false（关闭）</option>
          </select>
          <input
            v-else-if="editing.valueType === 'INT'"
            id="cfg-value"
            v-model="editValue"
            class="input mono"
            type="number"
            :min="editing.minValue ?? undefined"
            :max="editing.maxValue ?? undefined"
          />
          <input v-else id="cfg-value" v-model="editValue" class="input" maxlength="200" />
        </FormField>
        <p class="form__hint">
          <template v-if="editing.valueType === 'INT'">
            取值 {{ editing.minValue ?? "不限" }} ~ {{ editing.maxValue ?? "不限" }}；当前部署默认 {{ editing.defaultValue }}。
          </template>
          <template v-else>改变会立即影响运行行为，请确认影响面。</template>
        </p>
        <FormField label="变更原因" for-id="cfg-reason" required hint="2~200 字，写入审计与历史">
          <input id="cfg-reason" v-model="editReason" class="input" maxlength="200" placeholder="例如：启用云端预算 10 元/日" />
        </FormField>
        <div v-if="editError" class="form__error" role="alert">{{ editError }}</div>
      </div>
      <template #footer>
        <AppButton variant="ghost" :disabled="editBusy" @click="editing = null">取消</AppButton>
        <AppButton variant="primary" :loading="editBusy" :disabled="!editValid" @click="submitEdit">保存并生效</AppButton>
      </template>
    </AppModal>

    <!-- 历史与回滚 -->
    <AppModal
      :open="!!historyTarget"
      :title="historyTarget ? `变更历史 · ${historyTarget.label}` : '变更历史'"
      description="只追加记录。回滚 = 用旧值再写一次（版本继续递增），不会删除任何历史。"
      size="lg"
      @close="historyTarget = null"
    >
      <div class="history">
        <ErrorState v-if="historyError" :message="historyError" @retry="historyTarget && openHistory(historyTarget)" />
        <LoadingState v-else-if="historyLoading" variant="table" :rows="4" />
        <p v-else-if="history.length === 0" class="muted">还没有修改记录。</p>
        <table v-else class="history__table">
          <caption class="visually-hidden">配置变更历史</caption>
          <thead>
            <tr>
              <th scope="col">时间</th>
              <th scope="col">动作</th>
              <th scope="col">变化</th>
              <th scope="col">操作人 / 原因</th>
              <th scope="col" class="col-actions">回滚</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in history" :key="item.id">
              <td class="mono">{{ item.changedAt ? item.changedAt.replace("T", " ").slice(0, 19) : "—" }}</td>
              <td>
                <StatusBadge :label="item.action" :tone="item.action === 'ROLLBACK' ? 'warning' : 'neutral'" :dot="false" />
                <span class="mono"> v{{ item.oldVersion }} → v{{ item.newVersion }}</span>
              </td>
              <td class="mono change">
                <span class="change__old">{{ item.oldValue ?? "—" }}</span>
                <span aria-hidden="true"> → </span>
                <span class="change__new">{{ item.newValue }}</span>
              </td>
              <td class="note">
                {{ item.changedBy }}<br />
                <span>{{ item.reason || "—" }}</span>
              </td>
              <td class="col-actions">
                <AppButton
                  v-if="canWrite"
                  size="sm"
                  variant="ghost"
                  :loading="rollbackBusy"
                  :disabled="item.newVersion === historyTarget?.version"
                  @click="rollback(item)"
                >
                  回到此值
                </AppButton>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </AppModal>
  </section>
</template>

<style scoped>
.admin-system {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.notices {
  margin: 0;
  padding: var(--space-4) var(--space-6) var(--space-4) var(--space-10);
  border: 1px solid var(--color-warning-border, #f0d9a8);
  background: var(--color-warning-surface, #fffaeb);
  border-radius: var(--radius-lg);
  color: var(--color-text-primary);
  font-size: var(--text-sm);
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.runtime,
.config {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-xs);
  overflow: hidden;
}
.runtime header,
.config header {
  padding: var(--space-4) var(--space-6);
  border-bottom: var(--border-default);
}
.config--editable header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}
.config header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.config__hint {
  white-space: nowrap;
}
.config__badge {
  margin-left: var(--space-2);
  padding: 1px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-tertiary);
  font-size: 11px;
  font-weight: 400;
}
.runtime h2,
.config h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.runtime header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.runtime dl {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: var(--space-4);
  padding: var(--space-4) var(--space-6);
}
.runtime dt {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.runtime dd {
  margin-top: var(--space-1);
  font-size: var(--text-sm);
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--text-sm);
}
th,
td {
  padding: var(--space-3) var(--space-6);
  border-bottom: 1px solid var(--color-border-subtle, #eef0f3);
  text-align: left;
  vertical-align: top;
}
thead th {
  font-size: var(--text-xs);
  color: var(--color-text-secondary);
  background: var(--color-surface-muted, #f9fafb);
}
tbody th span {
  font-weight: var(--weight-medium);
}
tbody th em {
  display: block;
  color: var(--color-text-tertiary);
  font-style: normal;
  font-size: 11px;
}
.mono {
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--text-xs);
}
.restart {
  display: inline-block;
  margin-left: var(--space-2);
  color: var(--color-text-tertiary);
  font-size: 11px;
}
.note {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.config__desc {
  margin-top: var(--space-1);
  color: var(--color-text-tertiary);
  font-size: 11px;
  font-weight: 400;
  max-width: 420px;
  line-height: 1.5;
}
.value {
  display: inline-block;
  padding: 1px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--text-xs);
}
.value__hint {
  margin-left: var(--space-2);
  color: var(--color-text-tertiary);
}
.col-actions {
  text-align: right;
  white-space: nowrap;
}
.form {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.form__error {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft, #fde8e8);
  color: var(--color-danger, #b42318);
  font-size: var(--text-sm);
}
.form__hint {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.history__table th,
.history__table td {
  padding: var(--space-2) var(--space-3);
}
.change {
  max-width: 260px;
  word-break: break-all;
}
.change__old {
  color: var(--color-text-tertiary);
  text-decoration: line-through;
}
.change__new {
  color: var(--color-text-primary);
}
.muted {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
</style>
