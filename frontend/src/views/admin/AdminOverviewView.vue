<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { adminApi, type AdminOverview, type AdminSystemView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";

/**
 * 系统概览（`P6` / 六.1）。
 *
 * 只用**真实计数**：账号、角色、网点、今日审计、今日云端调用、助手会话。
 * 不做"看起来很厉害"的假 KPI（没有环比、没有目标值、没有编造的趋势）。
 */
const router = useRouter();
const overview = ref<AdminOverview | null>(null);
const system = ref<AdminSystemView | null>(null);
const loading = ref(false);
const error = ref<string | null>(null);

const entries = [
  { path: "/system/users", title: "员工账户", desc: "建号、分配角色与网点、启停、重置口令" },
  { path: "/system/roles", title: "角色与权限", desc: "七个岗位的权限矩阵（只读）" },
  { path: "/system/branches", title: "网点管理", desc: "网点人数、角色分布与员工归属" },
  { path: "/system/audit", title: "操作审计", desc: "账户/权限/配置操作的只追加留痕" },
  { path: "/system/config", title: "系统配置", desc: "数据库、存储、模型与限额的就绪状态" }
];

async function load() {
  loading.value = true;
  error.value = null;
  try {
    const [o, s] = await Promise.all([adminApi.overview(), adminApi.system()]);
    overview.value = o;
    system.value = s;
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="admin-overview">
    <PageHeader
      title="系统管理"
      eyebrow="P6"
      description="账户、角色、网点、审计与运行状态。这里的数字全部来自数据库实时计数，不是缓存或估算。"
    />

    <ErrorState v-if="error" :message="error" @retry="load" />
    <LoadingState v-else-if="loading" variant="table" :rows="4" />

    <template v-else-if="overview">
      <dl class="counts">
        <div><dt>账号总数</dt><dd>{{ overview.usersTotal }}</dd><span>启用 {{ overview.usersActive }} / 停用 {{ overview.usersDisabled }}</span></div>
        <div><dt>角色</dt><dd>{{ overview.roles }}</dd><span>七个岗位</span></div>
        <div><dt>网点</dt><dd>{{ overview.branches }}</dd><span>数据范围维度</span></div>
        <div><dt>今日审计</dt><dd>{{ overview.auditToday }}</dd><span>只追加</span></div>
        <div><dt>今日云端调用</dt><dd>{{ overview.cloudCallsToday }}</dd><span>非本地 Provider</span></div>
        <div><dt>助手会话</dt><dd>{{ overview.assistantConversations }}</dd><span>累计</span></div>
      </dl>

      <ul v-if="system && system.notices.length" class="notices">
        <li v-for="notice in system.notices" :key="notice">{{ notice }}</li>
      </ul>

      <nav class="entries" aria-label="系统管理入口">
        <button v-for="entry in entries" :key="entry.path" type="button" class="entry" @click="router.push(entry.path)">
          <strong>{{ entry.title }}</strong>
          <span>{{ entry.desc }}</span>
        </button>
      </nav>
    </template>
  </section>
</template>

<style scoped>
.admin-overview {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.counts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: var(--space-4);
  margin: 0;
}
.counts div {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  padding: var(--space-4) var(--space-5);
  box-shadow: var(--shadow-xs);
}
.counts dt {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.counts dd {
  margin: var(--space-1) 0 0;
  font-size: var(--text-2xl, 28px);
  font-weight: var(--weight-semibold);
  font-variant-numeric: tabular-nums;
}
.counts span {
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.notices {
  margin: 0;
  padding: var(--space-4) var(--space-6) var(--space-4) var(--space-10);
  border: 1px solid var(--color-warning-border, #f0d9a8);
  background: var(--color-warning-surface, #fffaeb);
  border-radius: var(--radius-lg);
  font-size: var(--text-sm);
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.entries {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: var(--space-4);
}
.entry {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  text-align: left;
  padding: var(--space-4) var(--space-5);
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-xs);
  cursor: pointer;
}
.entry:hover {
  border-color: var(--color-border-strong, #c9ced6);
}
.entry strong {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
  color: var(--color-text-primary);
}
.entry span {
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
</style>
