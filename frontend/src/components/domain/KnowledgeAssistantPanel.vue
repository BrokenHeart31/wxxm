<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { RouterLink } from "vue-router";
import { knowledgeApi, type KnowledgeHit, type KnowledgeOrderSuggestion } from "@/api/knowledge";
import { errorMessage } from "@/api/errors";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";

/**
 * 工单详情里的知识助手（`T-P403` 二轮）。
 *
 * <p>三条设计取舍：
 * <ol>
 *   <li><b>上下文来自服务端</b>：品牌/型号/故障由后端读工单得到，前端只负责展示与改写提问。
 *       前端自己拼参数等于绕过了工单数据权限；</li>
 *   <li><b>不做"AI 诊断"的样子</b>：这里只显示检索到的原始资料与出处，措辞上明确区分
 *       "资料片段"与"AI 建议（P5 才有）"，避免技师把检索结果当成结论；</li>
 *   <li><b>空结果要说清是"没搜到"还是"服务不可用"</b>：前者给改进建议，后者明确可重试。</li>
 * </ol>
 */
const props = defineProps<{
  orderId: number;
  /** 是否有 `kb:read`；无权限时父组件不渲染本组件，这里再兜一层。 */
  canRead: boolean;
}>();

const DOC_TYPES = [
  { value: 0, label: "全部" },
  { value: 1, label: "维修手册" },
  { value: 2, label: "维修案例" },
  { value: 3, label: "操作 SOP" },
  { value: 4, label: "故障代码" },
  { value: 5, label: "质检规范" },
  { value: 6, label: "售后政策" }
] as const;

const loading = ref(false);
const error = ref<string | null>(null);
const data = ref<KnowledgeOrderSuggestion | null>(null);
const draft = ref("");
const docType = ref(0);
const expanded = ref<Set<number>>(new Set());

const hits = computed<KnowledgeHit[]>(() => data.value?.search.hits ?? []);
const context = computed(() => data.value?.context ?? null);
const indexInfo = computed(() => data.value?.search.index ?? null);

const degradedNote = computed(() => {
  const index = indexInfo.value;
  if (!index) return null;
  if (!index.semantic) {
    return "当前索引使用离线词法向量（非语义模型），同义表述的召回有限；结果仅按字面与结构相关性排序。";
  }
  if (index.staleDocs > 0) {
    return `${index.staleDocs} 篇知识文档尚未按当前模型重建索引，暂时不会出现在结果中。`;
  }
  return null;
});

function similarityPercent(value: number): string {
  return `${Math.round(Math.max(0, Math.min(1, value)) * 100)}%`;
}

function toggle(chunkId: number) {
  const next = new Set(expanded.value);
  if (next.has(chunkId)) next.delete(chunkId);
  else next.add(chunkId);
  expanded.value = next;
}

async function load(query?: string) {
  if (!props.canRead) return;
  loading.value = true;
  error.value = null;
  try {
    const result = await knowledgeApi.suggestForOrder(props.orderId, {
      q: query,
      docTypes: docType.value === 0 ? undefined : [docType.value],
      topK: 5
    });
    data.value = result;
    draft.value = result.query;
    expanded.value = new Set();
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

function applyDocType(value: number) {
  docType.value = value;
  void load(draft.value || undefined);
}

function resetToSuggested() {
  docType.value = 0;
  void load(undefined);
}

onMounted(() => {
  void load();
});
</script>

<template>
  <section class="card kb" aria-labelledby="kb-assistant-title">
    <div class="kb__head">
      <div>
        <h2 id="kb-assistant-title" class="card-title">维修资料检索</h2>
        <p class="kb__sub">
          依据当前工单的设备与故障自动检索知识库；结果是指南/案例原文片段，<strong>不是诊断结论</strong>。
        </p>
      </div>
      <RouterLink class="kb__link" to="/knowledge">知识库管理</RouterLink>
    </div>

    <div v-if="context" class="kb__context" aria-label="工单上下文">
      <span v-if="context.deviceLabel" class="chip chip--strong">
        <AppIcon name="device" :size="12" />{{ context.deviceLabel }}
      </span>
      <span v-if="context.faultType" class="chip">故障分类：{{ context.faultType }}</span>
      <span v-if="context.faultDescription" class="chip chip--wide">现象：{{ context.faultDescription }}</span>
      <span class="chip chip--muted">已按品牌/型号过滤</span>
    </div>

    <div class="kb__query">
      <label class="kb__label" for="kb-query">检索内容（可修改）</label>
      <div class="kb__query-row">
        <textarea
          id="kb-query"
          v-model="draft"
          class="kb__input"
          rows="2"
          maxlength="500"
          placeholder="例如：花屏、竖线、充不进电"
          @keydown.ctrl.enter.prevent="load(draft)"
        />
        <div class="kb__query-actions">
          <AppButton icon="search" :loading="loading" @click="load(draft)">检索</AppButton>
          <AppButton variant="ghost" :disabled="loading" @click="resetToSuggested">恢复建议词</AppButton>
        </div>
      </div>
      <div class="kb__types" role="group" aria-label="资料类型过滤">
        <button
          v-for="item in DOC_TYPES"
          :key="item.value"
          type="button"
          class="kb__type"
          :class="{ 'kb__type--active': docType === item.value }"
          :aria-pressed="docType === item.value"
          @click="applyDocType(item.value)"
        >
          {{ item.label }}
        </button>
      </div>
    </div>

    <p v-if="degradedNote" class="kb__notice" role="status">
      <AppIcon name="info" :size="13" />{{ degradedNote }}
    </p>
    <p v-if="data?.search.truncated" class="kb__notice" role="alert">
      <AppIcon name="info" :size="13" />本次检索触发安全阀（已扫描
      {{ data.search.candidates }} 个片段），结果可能不完整。
    </p>
    <p v-if="data?.search.scopeMatch === 'GENERIC'" class="kb__notice" role="status">
      <AppIcon name="info" :size="13" />该机型没有检索到专属手册，以下为通用资料，请按机型核对后使用。
    </p>

    <LoadingState v-if="loading && !data" variant="cards" :rows="2" />
    <ErrorState v-else-if="error" :message="error" @retry="load(draft || undefined)" />

    <template v-else-if="data">
      <EmptyState
        v-if="hits.length === 0"
        icon="search"
        title="没有检索到相关资料"
        description="可以换个说法再试（例如用故障现象而不是型号），或确认该机型的维修手册是否已导入知识库。"
      >
        <AppButton variant="secondary" @click="resetToSuggested">用建议词重试</AppButton>
      </EmptyState>

      <ol v-else class="kb__hits">
        <li v-for="hit in hits" :key="hit.chunkId" class="hit">
          <div class="hit__head">
            <div class="hit__title">
              <span class="hit__type">{{ hit.docTypeLabel }}</span>
              <RouterLink :to="`/knowledge/${hit.documentId}`" class="hit__name">{{ hit.title }}</RouterLink>
              <span class="hit__version">{{ hit.docVersion }}</span>
              <span class="hit__scope" :class="{ 'hit__scope--generic': hit.scopeMatch === 'GENERIC' }">
                {{ hit.scopeMatch === "MODEL" ? "本机型" : "通用" }}
              </span>
            </div>
            <span class="hit__score" :title="`向量余弦 ${hit.similarity} / 词法 ${hit.lexicalScore}`">
              相关度 {{ similarityPercent(hit.similarity) }}
            </span>
          </div>

          <p class="hit__meta">
            <span v-if="hit.sectionPath">{{ hit.sectionPath }}</span>
            <span v-if="hit.pageNo">第 {{ hit.pageNo }} 页</span>
            <span v-if="hit.source">来源：{{ hit.source }}</span>
            <span v-if="hit.instructionRisk" class="hit__risk">含可疑指令特征，仅作资料参考</span>
          </p>

          <p class="hit__content" :class="{ 'hit__content--open': expanded.has(hit.chunkId) }">{{ hit.content }}</p>

          <div class="hit__actions">
            <button type="button" class="hit__toggle" @click="toggle(hit.chunkId)">
              {{ expanded.has(hit.chunkId) ? "收起原文" : "展开原文" }}
            </button>
            <RouterLink class="hit__open" :to="`/knowledge/${hit.documentId}`">查看文档与章节</RouterLink>
          </div>
        </li>
      </ol>

      <p class="kb__disclaimer">
        {{
          data.search.disclaimer
        }}（当前索引模型 {{ data.search.embeddingModel }}
        <template v-if="data.search.embeddingRevision">
          / {{ data.search.embeddingRevision.slice(0, 19) }}</template
        >）
      </p>
    </template>
  </section>
</template>

<style scoped>
.kb { padding: var(--space-5) var(--space-6); display: flex; flex-direction: column; gap: var(--space-4); }
.kb__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); }
.kb__sub { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; max-width: 64ch; }
.kb__link { color: var(--color-primary); font-size: var(--text-xs); white-space: nowrap; }
.kb__context { display: flex; flex-wrap: wrap; gap: var(--space-2); }
.chip { display: inline-flex; align-items: center; gap: 4px; padding: 2px var(--space-2); border: var(--border-default); border-radius: var(--radius-xs); background: var(--color-surface-sunken); color: var(--color-text-secondary); font-size: var(--text-xs); }
.chip--strong { border-color: var(--color-primary-soft-border); background: var(--color-primary-soft); color: var(--color-primary); }
.chip--wide { max-width: 100%; overflow-wrap: anywhere; }
.chip--muted { color: var(--color-text-tertiary); }
.kb__query { display: flex; flex-direction: column; gap: var(--space-2); }
.kb__label { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.kb__query-row { display: flex; gap: var(--space-3); align-items: stretch; }
.kb__input { flex: 1; min-width: 0; resize: vertical; padding: var(--space-3); border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-text); font: inherit; font-size: var(--text-sm); line-height: 1.6; }
.kb__input:focus-visible { outline: 2px solid var(--color-primary); outline-offset: 1px; }
.kb__query-actions { display: flex; flex-direction: column; gap: var(--space-2); justify-content: center; }
.kb__types { display: flex; flex-wrap: wrap; gap: var(--space-2); }
.kb__type { padding: 2px var(--space-3); border: var(--border-default); border-radius: 999px; background: transparent; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.kb__type:hover { color: var(--color-text); }
.kb__type--active { border-color: var(--color-primary-soft-border); background: var(--color-primary-soft); color: var(--color-primary); }
.kb__notice { display: flex; align-items: center; gap: 6px; padding: var(--space-2) var(--space-3); border-left: 3px solid var(--color-warning-border); background: var(--color-warning-soft); color: var(--color-warning); font-size: var(--text-xs); }
.kb__hits { display: flex; flex-direction: column; gap: var(--space-3); list-style: none; padding: 0; margin: 0; }
.hit { border: var(--border-default); border-radius: var(--radius-sm); padding: var(--space-4); display: flex; flex-direction: column; gap: var(--space-2); background: var(--color-surface); }
.hit__head { display: flex; align-items: baseline; justify-content: space-between; gap: var(--space-3); flex-wrap: wrap; }
.hit__title { display: flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; min-width: 0; }
.hit__type { padding: 0 var(--space-2); border: var(--border-default); border-radius: var(--radius-xs); color: var(--color-text-tertiary); font-size: 10px; }
.hit__name { color: var(--color-text); font-size: var(--text-sm); font-weight: var(--weight-medium); }
.hit__name:hover { color: var(--color-primary); }
.hit__version { color: var(--color-text-tertiary); font-size: 10px; }
.hit__scope { padding: 0 var(--space-2); border-radius: var(--radius-xs); background: var(--color-success-soft); color: var(--color-success); font-size: 10px; }
.hit__scope--generic { background: var(--color-surface-sunken); color: var(--color-text-tertiary); }
.hit__score { color: var(--color-text-tertiary); font-size: 10px; font-variant-numeric: tabular-nums; }
.hit__meta { display: flex; flex-wrap: wrap; gap: var(--space-2); color: var(--color-text-tertiary); font-size: 10px; }
.hit__risk { color: var(--color-warning); }
.hit__content { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.75; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; white-space: pre-wrap; }
.hit__content--open { -webkit-line-clamp: unset; display: block; }
.hit__actions { display: flex; gap: var(--space-4); }
.hit__toggle, .hit__open { background: none; border: none; padding: 0; color: var(--color-primary); font-size: var(--text-xs); cursor: pointer; }
.kb__disclaimer { color: var(--color-text-tertiary); font-size: 10px; line-height: 1.6; border-top: var(--border-default); padding-top: var(--space-3); }
@media (max-width: 720px) {
  .kb__query-row { flex-direction: column; }
  .kb__query-actions { flex-direction: row; }
}
</style>
