<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { adminApi, type AdminHome } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import AppButton from "@/components/ui/AppButton.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";
import type { Tone } from "@/utils/orderStatus";

/**
 * 系统管理首页（`ROUND-2` / 2.2）。
 *
 * <p><b>只保留三个区域</b>：核心状态 / 业务管理概况 / 系统健康。
 * 删掉的东西比留下的更值得说明：
 * <ul>
 *   <li>与侧边栏重复的五张导航卡片 —— 侧边栏已经有了，重复一遍只是让页面看起来满；</li>
 *   <li>CLOUD_ONLY / BUDGET_ZERO / 启动参数来源 / 接管规则 —— 这些是运维与开发要看的信息，
 *       普通管理员读到只会困惑"我是不是配错了"；</li>
 *   <li>六张统计卡 —— 只有四件事真的会指导动作：在册多少人、当前哪个网点、今天多少单、多少异常。</li>
 * </ul>
 *
 * <p><b>每条管理事项都必须可点</b>：只报数字不给入口，等于把问题丢回给用户。
 */
const router = useRouter();
const auth = useAuthStore();
const home = ref<AdminHome | null>(null);
const loading = ref(true);
const error = ref<string | null>(null);
const managementItems = computed(() => (home.value?.manage ?? []).filter((item) =>
  !item.route || canOpen(item.route)
));

function canOpen(path: string): boolean {
  const route = router.resolve(path);
  return route.name !== "not-found" && auth.hasAnyPerm(route.meta.perms ?? []);
}

const TONE: Record<string, Tone> = {
  info: "info",
  warning: "warning",
  danger: "danger",
  neutral: "neutral"
};

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    home.value = await adminApi.home();
  } catch (ex) {
    error.value = errorMessage(ex, { operation: "加载管理总览" });
  } finally {
    loading.value = false;
  }
}

function go(route: string | null): void {
  if (route) {
    void router.push(route);
  }
}

onMounted(load);
</script>

<template>
  <section class="page page-stack admin-home">
    <PageHeader title="系统管理" eyebrow="系统" description="当前运行状况与待处理事项。" />

    <ErrorState v-if="error" :message="error" @retry="load" />
    <LoadingState v-else-if="loading" variant="table" :rows="4" />

    <template v-else-if="home">
      <!-- A. 核心状态 -->
      <section class="core" aria-label="核心状态">
        <div v-bento class="core__item">
          <span class="core__label">在册员工</span>
          <strong class="core__value">{{ home.core.staffActive }}</strong>
          <span class="core__hint">启用中的账号</span>
        </div>
        <div v-bento class="core__item">
          <span class="core__label">当前网点</span>
          <strong class="core__value core__value--text">{{ home.core.branchName ?? "全部网点" }}</strong>
          <span class="core__hint">数据权限范围</span>
        </div>
        <div v-bento class="core__item">
          <span class="core__label">今日工单</span>
          <strong class="core__value">{{ home.core.ordersToday }}</strong>
          <span class="core__hint">本网点今日新建</span>
        </div>
        <div v-bento class="core__item" :class="{ 'core__item--alert': home.core.exceptions > 0 }">
          <span class="core__label">待处理异常</span>
          <strong class="core__value">{{ home.core.exceptions }}</strong>
          <span class="core__hint">阻塞且未结束</span>
        </div>
      </section>

      <!-- B. 业务管理概况 -->
      <section v-bento class="card manage" aria-label="业务管理概况">
        <div class="card-header">
          <div>
            <h2 class="card-title">业务管理概况</h2>
          </div>
          <AppButton variant="ghost" size="sm" icon="refresh" @click="load">刷新</AppButton>
        </div>
        <EmptyState
          v-if="managementItems.length === 0"
          icon="check"
          title="没有待处理事项"
          description="保修裁决、质检、交付与账号都处于正常状态。"
        />
        <ul v-else class="manage__list">
          <li v-for="(item, index) in managementItems" :key="`${item.title}-${index}`" class="manage__row">
            <div class="manage__main">
              <StatusBadge :label="item.title" :tone="TONE[item.tone] ?? 'neutral'" />
              <p class="manage__detail">{{ item.detail }}</p>
            </div>
            <AppButton
              v-if="item.route"
              variant="secondary"
              size="sm"
              @click="go(item.route)"
            >{{ item.actionLabel ?? "查看" }}</AppButton>
          </li>
        </ul>
      </section>

      <!-- C. 系统健康 -->
      <section v-bento class="card health" aria-label="系统健康">
        <div class="card-header">
          <div>
            <h2 class="card-title">系统健康</h2>
          </div>
          <AppButton variant="ghost" size="sm" icon="sliders" @click="go('/system/config')">系统配置</AppButton>
        </div>
        <ul class="health__list">
          <li v-for="item in home.health" :key="item.key" class="health__row">
            <div class="health__name">
              <span class="health__dot" :data-status="item.status" aria-hidden="true"></span>
              {{ item.label }}
            </div>
            <span class="health__state">{{ item.statusLabel }}</span>
            <span class="health__detail">{{ item.detail ?? "—" }}</span>
            <button
              v-if="item.route && item.status !== 'ONLINE' && canOpen(item.route)"
              type="button"
              class="health__link"
              @click="go(item.route)"
            >去处理</button>
          </li>
        </ul>
      </section>
    </template>
  </section>
</template>

<style scoped>
.admin-home { display: flex; flex-direction: column; gap: var(--space-5); --bento-radius: var(--radius-xl); }

.core {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--space-4);
}
.core__item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--space-4) var(--space-5);
  border: var(--border-default);
  border-radius: var(--radius-xl);
  background: var(--bento-surface);
  box-shadow: var(--bento-shadow);
}
.core__item--alert {
  border-color: var(--color-danger-border, #f0c2c2);
  --bento-glow-rgb: var(--bento-glow-danger);
}
.core__label { color: var(--color-text-secondary); font-size: var(--text-xs); }
.core__value { font-size: 30px; font-weight: var(--weight-semibold); font-variant-numeric: tabular-nums; line-height: 1.2; }
.core__value--text { font-size: var(--text-lg); }
.core__hint { color: var(--color-text-tertiary); font-size: 10px; }

.manage__list { display: flex; flex-direction: column; margin: 0; padding: 0; list-style: none; }
.manage__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-6);
  border-top: var(--border-default);
}
.manage__main { display: flex; align-items: center; gap: var(--space-3); min-width: 0; flex-wrap: wrap; }
.manage__detail { margin: 0; color: var(--color-text-secondary); font-size: var(--text-sm); }

.health__list { display: flex; flex-direction: column; margin: 0; padding: 0; list-style: none; }
.health__row {
  display: grid;
  grid-template-columns: 160px 72px minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-3) var(--space-6);
  border-top: var(--border-default);
  font-size: var(--text-sm);
}
.health__name { display: flex; align-items: center; gap: 7px; color: var(--color-text); }
.health__dot { width: 7px; height: 7px; border-radius: 50%; background: var(--color-text-tertiary); }
.health__dot[data-status="ONLINE"] { background: var(--color-success, #1a9d5a); }
.health__dot[data-status="OFFLINE"] { background: var(--color-danger, #d64545); }
.health__dot[data-status="UNCONFIGURED"] { background: var(--color-warning, #c8871a); }
.health__state { color: var(--color-text-secondary); font-size: var(--text-xs); }
.health__detail { color: var(--color-text-tertiary); font-size: var(--text-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.health__link { border: none; background: none; padding: 0; color: var(--color-primary); font-size: var(--text-xs); text-decoration: underline; cursor: pointer; }

@media (max-width: 900px) {
  .core { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .health__row { grid-template-columns: minmax(0, 1fr) auto; row-gap: 2px; }
  .health__detail { grid-column: 1 / -1; white-space: normal; }
}
</style>
