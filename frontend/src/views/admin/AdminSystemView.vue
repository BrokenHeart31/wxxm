<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { adminApi, type AdminConfigItem, type AdminSystemView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 系统配置与运行状态（`P6` / 4.6、六.7、六.8）。
 *
 * 本页**只读**：所有配置都来自进程启动参数，改配置 = 重启，页面不会假装能即时生效。
 * 敏感项（模型 Key / 数据库口令 / 存储密钥）只显示"是否就绪"，永不回显真实值。
 */
const view = ref<AdminSystemView | null>(null);
const loading = ref(false);
const error = ref<string | null>(null);

const groups = computed(() => {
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

async function load() {
  loading.value = true;
  error.value = null;
  try {
    view.value = await adminApi.system();
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="admin-system">
    <PageHeader
      title="系统配置与运行状态"
      eyebrow="系统管理"
      description="数据库、附件存储、扫描引擎、向量模型与生成模型的当前状态。所有配置来自启动参数，修改需重启；敏感值只显示是否就绪。"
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

      <section v-for="group in groups" :key="group.name" class="config">
        <header>
          <h2>{{ group.name }}</h2>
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
</style>
