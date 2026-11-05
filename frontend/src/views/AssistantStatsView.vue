<script setup lang="ts">
import { onMounted, ref } from "vue";
import { assistantApi, type AssistantStats } from "@/api/assistant";
import { errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import ErrorState from "@/components/ui/ErrorState.vue";

/**
 * 助手调用统计（`ADR-0074`，仅 `assistant:admin`）。
 *
 * <p>只展示聚合数字：调用量、成功率、延迟、token、估算成本、降级次数。
 * **不含 prompt、客户信息、凭据**；成本是"按配置价格估算"，不是账单。
 */
const stats = ref<AssistantStats | null>(null);
const loading = ref(false);
const error = ref<string | null>(null);
const from = ref("");
const to = ref("");

function money(micros: number | null | undefined, currency: string | null | undefined): string {
  if (micros === null || micros === undefined) {
    return "—";
  }
  return `${currency ?? ""} ${(micros / 1_000_000).toFixed(4)}`.trim();
}

function percent(value: number): string {
  return `${(value * 100).toFixed(1)}%`;
}

function ms(value: number): string {
  return value >= 1000 ? `${(value / 1000).toFixed(1)}s` : `${value}ms`;
}

async function load() {
  loading.value = true;
  error.value = null;
  try {
    stats.value = await assistantApi.stats(from.value || undefined, to.value || undefined);
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="stats">
    <header class="stats__head">
      <div>
        <h1 class="stats__title">助手调用统计</h1>
        <p class="stats__sub">
          本地/云端调用量、成功率、延迟、token、估算成本与降级次数。数据来自 model_call_log 聚合；
          成本按配置价格估算，不是账单金额；页面不含 prompt、客户信息与凭据。
        </p>
      </div>
      <div class="stats__filters">
        <label>起<input v-model="from" type="date" /></label>
        <label>止<input v-model="to" type="date" /></label>
        <AppButton icon="refresh" :loading="loading" @click="load">刷新</AppButton>
      </div>
    </header>

    <ErrorState v-if="error" :message="error" @retry="load" />

    <template v-if="stats">
      <div class="stats__cards">
        <article class="stat">
          <p class="stat__label">总调用</p>
          <p class="stat__value">{{ stats.totalCalls }}</p>
          <p class="stat__hint">真实调模型 {{ stats.modelCalls }} 次（含拒答未调 {{ stats.totalCalls - stats.modelCalls }} 次）</p>
        </article>
        <article class="stat">
          <p class="stat__label">本地 / 云端</p>
          <p class="stat__value">{{ stats.totalCalls - stats.cloudCalls }} / {{ stats.cloudCalls }}</p>
          <p class="stat__hint">降级 {{ stats.fallbackCalls }} 次 · 流式 {{ stats.streamedCalls }} 次</p>
        </article>
        <article class="stat">
          <p class="stat__label">成功率</p>
          <p class="stat__value">{{ percent(stats.successRate) }}</p>
          <p class="stat__hint">本地失败 {{ stats.localFailures }} 次</p>
        </article>
        <article class="stat">
          <p class="stat__label">平均 / P95 延迟</p>
          <p class="stat__value">{{ ms(stats.avgElapsedMs) }} / {{ ms(stats.p95ElapsedMs) }}</p>
          <p class="stat__hint">含检索耗时</p>
        </article>
        <article class="stat">
          <p class="stat__label">Token</p>
          <p class="stat__value">{{ stats.promptTokens }} / {{ stats.completionTokens }}</p>
          <p class="stat__hint">输入 / 输出（provider 未报告时为 0）</p>
        </article>
        <article class="stat">
          <p class="stat__label">估算成本</p>
          <p class="stat__value">{{ money(stats.estimatedCostMicros, stats.currency) }}</p>
          <p class="stat__hint">价格版本 {{ stats.config.priceVersion ?? "—" }}</p>
        </article>
      </div>

      <div class="stats__panels">
        <section class="panel" aria-label="预算与限额">
          <h2 class="panel__title">预算与限额</h2>
          <p class="panel__row">
            状态：<strong>{{ stats.budget.description }}</strong>
            <span :class="stats.budget.allowed ? 'tag tag--ok' : 'tag tag--warn'">
              {{ stats.budget.allowed ? "允许云端" : "云端受限" }}
            </span>
          </p>
          <p class="panel__row">今日：{{ money(stats.budget.dailyUsed, stats.currency) }} / {{ money(stats.budget.dailyLimit, stats.currency) }}</p>
          <p class="panel__row">本月：{{ money(stats.budget.monthlyUsed, stats.currency) }} / {{ money(stats.budget.monthlyLimit, stats.currency) }}</p>
          <p class="panel__note">限额 0 表示禁止云端花费；负数表示不限额。超预算时 AUTO 回退本地、CLOUD_ONLY 拒绝生成。</p>
        </section>

        <section class="panel" aria-label="路由配置">
          <h2 class="panel__title">路由配置（只读）</h2>
          <p class="panel__row">默认模式：<strong>{{ stats.config.mode }}</strong> · 允许：{{ stats.config.allowedModes.join(" / ") }}</p>
          <p class="panel__row">云端降级：{{ stats.config.allowCloudFallback ? "已开启" : "未开启" }}</p>
          <p class="panel__row">
            云端：{{ stats.config.cloudEnabled ? "已授权" : "未授权" }} ·
            {{ stats.config.cloudConfigured ? "配置完整" : "未配置" }} ·
            {{ stats.config.cloudProviderId ?? "—" }} / {{ stats.config.cloudModel ?? "—" }}
          </p>
          <p class="panel__row">流式：本地 {{ stats.config.localStreaming ? "支持" : "不支持" }} · 云端 {{ stats.config.cloudStreaming ? "支持" : "不支持" }}</p>
          <p class="panel__note">凭据只由部署环境管理，本页不读取、不展示、不回传。</p>
        </section>
      </div>

      <section class="panel" aria-label="按日汇总">
        <h2 class="panel__title">按日汇总</h2>
        <div class="table-wrap">
          <table class="table">
            <thead>
              <tr><th>日期</th><th>调用</th><th>云端</th><th>失败</th><th>平均延迟</th><th>估算成本</th></tr>
            </thead>
            <tbody>
              <tr v-for="row in stats.byDay" :key="row.date">
                <td>{{ row.date }}</td>
                <td>{{ row.calls }}</td>
                <td>{{ row.cloudCalls }}</td>
                <td>{{ row.failedCalls }}</td>
                <td>{{ ms(row.avgElapsedMs) }}</td>
                <td>{{ money(row.estimatedCostMicros, stats.currency) }}</td>
              </tr>
              <tr v-if="stats.byDay.length === 0"><td colspan="6" class="table__empty">区间内没有调用记录</td></tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="panel" aria-label="按模型汇总">
        <h2 class="panel__title">按模型汇总</h2>
        <div class="table-wrap">
          <table class="table">
            <thead>
              <tr><th>Provider</th><th>模型</th><th>调用</th><th>失败</th><th>平均延迟</th><th>输入/输出 token</th><th>估算成本</th></tr>
            </thead>
            <tbody>
              <tr v-for="row in stats.byModel" :key="`${row.provider}:${row.model}`">
                <td>{{ row.provider }}</td>
                <td>{{ row.model }}</td>
                <td>{{ row.calls }}</td>
                <td>{{ row.failedCalls }}</td>
                <td>{{ ms(row.avgElapsedMs) }}</td>
                <td>{{ row.promptTokens }} / {{ row.completionTokens }}</td>
                <td>{{ money(row.estimatedCostMicros, stats.currency) }}</td>
              </tr>
              <tr v-if="stats.byModel.length === 0"><td colspan="7" class="table__empty">区间内没有调用记录</td></tr>
            </tbody>
          </table>
        </div>
      </section>

      <p class="stats__foot">统计区间 {{ stats.from }} ~ {{ stats.to }}（默认最近 7 天，最长 90 天）。</p>
    </template>
  </section>
</template>

<style scoped>
.stats { display: flex; flex-direction: column; gap: var(--space-4); padding: var(--space-5) var(--space-6); }
.stats__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); flex-wrap: wrap; }
.stats__title { font-size: var(--text-xl); font-weight: var(--weight-semibold); color: var(--color-text); }
.stats__sub { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; max-width: 78ch; }
.stats__filters { display: flex; align-items: flex-end; gap: var(--space-2); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.stats__filters label { display: flex; flex-direction: column; gap: 2px; }
.stats__filters input { border: var(--border-default); border-radius: var(--radius-xs); background: var(--color-surface); color: var(--color-text); font-size: var(--text-xs); padding: 4px 6px; }
.stats__cards { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: var(--space-3); }
.stat { border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-3) var(--space-4); background: var(--color-surface); }
.stat__label { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.stat__value { margin-top: var(--space-1); color: var(--color-text); font-size: var(--text-lg); font-weight: var(--weight-semibold); font-variant-numeric: tabular-nums; }
.stat__hint { margin-top: 2px; color: var(--color-text-tertiary); font-size: 10px; line-height: 1.5; }
.stats__panels { display: grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap: var(--space-3); }
.panel { border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-4); background: var(--color-surface); display: flex; flex-direction: column; gap: var(--space-2); }
.panel__title { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.panel__row { color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.6; display: flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; }
.panel__note { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; }
.tag { padding: 0 var(--space-2); border-radius: var(--radius-pill); font-size: 10px; }
.tag--ok { background: var(--color-success-soft); color: var(--color-success); }
.tag--warn { background: var(--color-warning-soft); color: var(--color-warning); }
.table-wrap { overflow-x: auto; }
.table { width: 100%; border-collapse: collapse; font-size: var(--text-xs); }
.table th { text-align: left; color: var(--color-text-tertiary); font-weight: var(--weight-medium); padding: var(--space-2); border-bottom: var(--border-default); white-space: nowrap; }
.table td { padding: var(--space-2); border-bottom: 1px solid var(--color-border-subtle, var(--color-border)); color: var(--color-text-secondary); font-variant-numeric: tabular-nums; }
.table__empty { text-align: center; color: var(--color-text-tertiary); }
.stats__foot { color: var(--color-text-tertiary); font-size: 10px; }
</style>
