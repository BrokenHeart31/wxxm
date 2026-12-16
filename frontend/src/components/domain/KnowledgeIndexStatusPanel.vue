<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { knowledgeApi, type KnowledgeIndexStatus } from "@/api/knowledge";
import { errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 索引状态面板（`P4` 四轮 / 审测 `P3-21`）。
 *
 * <p>为什么必须存在：在这之前，管理页只能看到"每篇文档的状态"，看不到"整个索引的状态"。
 * 换 embedding 模型后，未重建的文档按设计检索不到，页面却只会说"共 22 篇"——
 * 管理员无法判断"知识变少了"是模型没重建、还是文档被停用。
 *
 * <p>三条显示纪律：
 * <ol>
 *   <li>重建中显示**真实进度**（已处理 / 总数），不到 100% 不画满。</li>
 *   <li>模型不一致（staleDocs &gt; 0）用告警色写明"这些文档现在搜不到"，不是"待处理"。</li>
 *   <li>最近一次任务的失败原因原样展示——不吞掉运维唯一能拿到的线索。</li>
 * </ol>
 */
const props = defineProps<{ canManage: boolean }>();
const emit = defineEmits<{ (event: "changed"): void }>();

const status = ref<KnowledgeIndexStatus | null>(null);
const expanded = ref(false);
const loading = ref(false);
const error = ref<string | null>(null);
const starting = ref(false);
let timer: number | null = null;

const running = computed(() => status.value?.lastRun?.status === 0);
const run = computed(() => status.value?.lastRun ?? null);
const progress = computed(() => {
  const value = run.value;
  if (!value || !value.totalDocs) return 0;
  const done = value.succeededDocs + value.failedDocs + value.skippedDocs;
  return Math.min(100, Math.round((done / value.totalDocs) * 100));
});
const duration = computed(() => {
  const value = run.value;
  if (!value?.startedAt) return "—";
  const start = new Date(value.startedAt).getTime();
  const end = value.finishedAt ? new Date(value.finishedAt).getTime() : Date.now();
  const seconds = Math.max(0, Math.round((end - start) / 1000));
  return seconds < 60 ? `${seconds} 秒` : `${Math.floor(seconds / 60)} 分 ${seconds % 60} 秒`;
});

async function load(): Promise<void> {
  loading.value = true;
  try {
    status.value = await knowledgeApi.indexStatus();
    error.value = null;
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    loading.value = false;
    schedule();
  }
}

/** 只有"正在重建"时才轮询；空闲时停掉，避免管理页长期打接口。 */
function schedule(): void {
  if (timer !== null) {
    window.clearTimeout(timer);
    timer = null;
  }
  if (running.value) {
    timer = window.setTimeout(() => void load(), 2000);
  }
}

async function rebuild(scope: "ALL" | "STALE"): Promise<void> {
  starting.value = true;
  error.value = null;
  try {
    await knowledgeApi.rebuild({ scope });
    await load();
    emit("changed");
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    starting.value = false;
  }
}

onMounted(load);
onBeforeUnmount(() => {
  if (timer !== null) window.clearTimeout(timer);
});
defineExpose({ load });
</script>

<template>
  <section v-if="!status || status.totalDocs > 0 || running || error || run?.error || status.warning" class="card status" aria-labelledby="kb-index-status-title">
    <div class="status__head">
      <div>
        <h2 id="kb-index-status-title" class="status__title">
          <template v-if="status && status.consistent">{{ status.indexedDocs }} 篇资料可检索</template>
          <template v-else>索引状态</template>
        </h2>
      </div>
      <div class="status__actions">
        <AppButton v-if="status?.consistent" variant="ghost" size="sm" :aria-expanded="expanded" @click="expanded = !expanded">
          {{ expanded ? "收起" : "索引详情" }}
        </AppButton>
        <AppButton v-if="expanded || !status?.consistent" variant="ghost" size="sm" :disabled="loading" @click="load">
          {{ loading ? "刷新中…" : "刷新" }}
        </AppButton>
        <template v-if="props.canManage && (expanded || !status?.consistent)">
          <AppButton
            variant="secondary"
            size="sm"
            :disabled="starting || running"
            v-if="status && status.staleDocs > 0"
            @click="rebuild('STALE')"
          >
            继续重建
          </AppButton>
          <AppButton variant="primary" size="sm" :disabled="starting || running" @click="rebuild('ALL')">
            全量重建
          </AppButton>
        </template>
      </div>
    </div>

    <p v-if="error" class="error" role="alert">{{ error }}</p>

    <template v-if="status">
      <div v-if="expanded || !status.consistent" class="status__grid">
        <div class="metric">
          <span class="metric__label">当前模型</span>
          <strong class="metric__value mono">{{ status.modelId }}</strong>
          <span class="metric__hint">
            {{ status.dimension }} 维 · {{ status.semantic ? "语义向量" : "词法向量（非语义）" }}
            <template v-if="status.modelRevision">
              · {{ status.modelRevision.slice(0, 12) }}
            </template>
          </span>
        </div>
        <div class="metric">
          <span class="metric__label">可检索文档</span>
          <strong class="metric__value mono">{{ status.indexedDocs }} / {{ status.totalDocs }}</strong>
          <span class="metric__hint">{{ status.searchableChunks }} 个片段</span>
        </div>
        <div class="metric" :class="{ 'metric--warn': status.staleDocs > 0 }">
          <span class="metric__label">待重建文档</span>
          <strong class="metric__value mono">{{ status.staleDocs }}</strong>
          <span v-if="status.staleDocs" class="metric__hint">暂时无法检索</span>
        </div>
        <div class="metric" :class="{ 'metric--warn': status.failedDocs > 0 }">
          <span class="metric__label">索引失败</span>
          <strong class="metric__value mono">{{ status.failedDocs }}</strong>
          <span v-if="status.failedDocs" class="metric__hint">在文档列表查看原因</span>
        </div>
        <div class="metric">
          <span class="metric__label">待索引 / 索引中</span>
          <strong class="metric__value mono">{{ status.pendingDocs }}</strong>
        </div>
        <div class="metric">
          <span class="metric__label">一致性</span>
          <StatusBadge
            :label="status.consistent ? '全部在当前索引' : '存在缺口'"
            :tone="status.consistent ? 'success' : 'warning'"
          />
        </div>
      </div>

      <p v-if="status.warning" class="warning" role="status">
        <AppIcon name="alert" :size="14" />{{ status.warning }}
      </p>

      <div v-if="run" class="run" :class="{ 'run--active': running }">
        <div class="run__head">
          <strong>最近一次重建</strong>
          <StatusBadge
            :label="run.statusLabel"
            :tone="run.status === 1 ? 'success' : run.status === 2 ? 'warning' : run.status === 0 ? 'neutral' : 'danger'"
          />
          <span class="muted small">耗时 {{ duration }}</span>
          <details v-if="props.canManage" class="muted small">
            <summary>技术详情</summary>
            范围 {{ run.scope }}<template v-if="run.scopeValue">（{{ run.scopeValue }}）</template>
            · 模型 {{ run.modelId }} · 发起人 {{ run.createdBy }}
          </details>
        </div>

        <div class="run__bar" role="progressbar" aria-label="知识索引处理进度" :aria-valuenow="progress" aria-valuemin="0" aria-valuemax="100">
          <span class="run__fill" :style="{ width: progress + '%' }"></span>
        </div>
        <p class="run__counts small">
          已处理 <strong class="mono">{{ run.succeededDocs + run.failedDocs + run.skippedDocs }}</strong>
          / {{ run.totalDocs }}
          · 成功 <strong class="mono">{{ run.succeededDocs }}</strong>
          · 失败 <strong class="mono">{{ run.failedDocs }}</strong>
          · 跳过 <strong class="mono">{{ run.skippedDocs }}</strong>
          · 剩余 <strong class="mono">{{ run.remainingDocs }}</strong>
          · 片段 <strong class="mono">{{ run.chunksIndexed }}</strong>
          <template v-if="running && run.heartbeatAt"> · 最后心跳 {{ run.heartbeatAt.replace("T", " ").slice(0, 19) }}</template>
        </p>
        <p v-if="run.error" class="error small" role="alert">{{ run.error }}</p>
      </div>
    </template>
  </section>
</template>

<style scoped>
.card { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: var(--space-4); }
.status { display: flex; flex-direction: column; gap: var(--space-3); }
.status__head { display: flex; justify-content: space-between; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.status__title { margin: 0 0 var(--space-1); font-size: var(--text-md); }
.status__actions { display: flex; gap: var(--space-2); flex-wrap: wrap; }
.status__grid { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--space-3); }
@media (max-width: 1180px) { .status__grid { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 720px) { .status__grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.metric { display: flex; flex-direction: column; gap: 2px; padding: var(--space-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); }
.metric--warn { border-color: var(--color-warning-border); background: var(--color-warning-soft); }
.metric__label { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.metric__value { font-size: var(--text-lg); }
.metric__hint { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.run { display: flex; flex-direction: column; gap: var(--space-2); padding-top: var(--space-2); border-top: 1px solid var(--color-border); }
.run__head { display: flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; }
.run__bar { height: 6px; background: var(--color-surface-sunken); border-radius: 999px; overflow: hidden; }
.run__fill { display: block; height: 100%; background: var(--color-primary); transition: width 0.3s ease; }
.run--active .run__fill { background: var(--color-primary); }
.run__counts { margin: 0; color: var(--color-text-secondary); }
.warning { display: flex; align-items: center; gap: 6px; margin: 0; padding: var(--space-2) var(--space-3); border-left: 3px solid var(--color-warning-border); background: var(--color-warning-soft); color: var(--color-warning); font-size: var(--text-sm); }
.error { color: var(--color-danger); margin: 0; }
.small { font-size: var(--text-xs); }
.muted { color: var(--color-text-tertiary); }
.mono { font-variant-numeric: tabular-nums; }
</style>
