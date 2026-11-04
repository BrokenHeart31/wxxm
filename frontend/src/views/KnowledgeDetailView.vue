<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { knowledgeApi, type KnowledgeChunk, type KnowledgeDocument } from "@/api/knowledge";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import AppButton from "@/components/ui/AppButton.vue";
import EmptyState from "@/components/ui/EmptyState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const canManage = computed(() => auth.hasAnyPerm(["kb:manage"]));

const document = ref<KnowledgeDocument | null>(null);
const chunks = ref<KnowledgeChunk[]>([]);
const loading = ref(true);
const error = ref<string | null>(null);
const notice = ref<string | null>(null);

const id = computed(() => Number(route.params.id));

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const detail = await knowledgeApi.detail(id.value, true);
    document.value = detail.document;
    chunks.value = detail.chunks;
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    loading.value = false;
  }
}

async function reindex(): Promise<void> {
  notice.value = null;
  try {
    const updated = await knowledgeApi.reindex(id.value);
    notice.value = updated.status === 3 ? `重建失败：${updated.parseError ?? "未知原因"}` : "重建完成";
    await load();
  } catch (e) {
    error.value = errorMessage(e);
  }
}

async function toggle(): Promise<void> {
  if (!document.value) {
    return;
  }
  try {
    await knowledgeApi.setEnabled(id.value, !document.value.enabled);
    await load();
  } catch (e) {
    error.value = errorMessage(e);
  }
}

function blockLabel(type: number): string {
  return type === 3 ? "章节" : type === 2 ? "表格" : "正文";
}

function fmt(value: string | null): string {
  return value ? value.replace("T", " ").slice(0, 19) : "—";
}

onMounted(load);
</script>

<template>
  <div class="page">
    <PageHeader :title="document?.title ?? '知识文档'" description="文档元数据与片段预览（片段是检索的最小单位）">
      <template #actions>
        <AppButton variant="ghost" @click="router.push({ name: 'knowledge' })">返回列表</AppButton>
        <template v-if="canManage && document">
          <AppButton variant="secondary" @click="reindex">重建索引</AppButton>
          <AppButton variant="primary" @click="toggle">{{ document.enabled ? "停用" : "启用" }}</AppButton>
        </template>
      </template>
    </PageHeader>

    <LoadingState v-if="loading" />
    <p v-else-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>

    <template v-if="document">
      <section class="card meta">
        <div class="meta__row"><span>类型</span><strong>{{ document.docTypeLabel }}</strong></div>
        <div class="meta__row"><span>版本</span><strong class="mono">{{ document.docVersion }}</strong></div>
        <div class="meta__row"><span>品牌 / 型号</span><strong>{{ document.brand || "通用" }} / {{ document.deviceModel || "通用" }}</strong></div>
        <div class="meta__row"><span>状态</span><StatusBadge :label="document.statusLabel" :tone="document.status === 2 ? 'success' : document.status === 3 ? 'danger' : 'neutral'" /></div>
        <div class="meta__row"><span>片段数</span><strong class="mono">{{ document.chunkCount }}</strong></div>
        <div class="meta__row"><span>索引模型</span><strong class="mono">{{ document.embeddingModel || "—" }}<span v-if="document.embeddingDim"> / {{ document.embeddingDim }} 维</span></strong></div>
        <div class="meta__row"><span>来源</span><strong>{{ document.source || "—" }}</strong></div>
        <div class="meta__row"><span>文件</span><strong class="mono">{{ document.fileName }}</strong></div>
        <div class="meta__row"><span>解析 / 索引时间</span><strong>{{ fmt(document.parsedAt) }} / {{ fmt(document.indexedAt) }}</strong></div>
      </section>

      <p v-if="document.parseError" class="error" role="alert">索引失败原因：{{ document.parseError }}</p>

      <section class="card">
        <h2 class="section-title">片段预览（{{ chunks.length }}）</h2>
        <EmptyState v-if="chunks.length === 0" title="没有片段" description="该文档尚未成功索引，或解析结果为空。" />
        <ol v-else class="chunks">
          <li v-for="chunk in chunks" :key="chunk.chunkId" class="chunk">
            <div class="chunk__head">
              <StatusBadge :label="blockLabel(chunk.blockType)" :tone="chunk.blockType === 3 ? 'neutral' : 'success'" />
              <span class="muted mono">#{{ chunk.chunkNo }}</span>
              <span v-if="chunk.pageNo" class="muted">第 {{ chunk.pageNo }} 页</span>
              <span v-if="chunk.sectionPath" class="muted">{{ chunk.sectionPath }}</span>
              <span v-if="!chunk.embedded && chunk.blockType !== 3" class="muted">（无向量）</span>
            </div>
            <p class="chunk__content">{{ chunk.content }}</p>
            <p class="muted small mono">
              字符 {{ chunk.charStart }}–{{ chunk.charEnd }} · 约 {{ chunk.tokenEstimate }} token
            </p>
          </li>
        </ol>
      </section>
    </template>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: var(--space-4); }
.card { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: var(--space-4); }
.meta { display: grid; grid-template-columns: repeat(auto-fit, minmax(240px, 1fr)); gap: var(--space-3); }
.meta__row { display: flex; flex-direction: column; gap: var(--space-1); font-size: var(--text-sm); }
.meta__row span { color: var(--color-text-muted); font-size: var(--text-xs); }
.section-title { margin: 0 0 var(--space-3); font-size: var(--text-md); }
.chunks { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--space-3); }
.chunk { border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: var(--space-3); }
.chunk__head { display: flex; flex-wrap: wrap; gap: var(--space-2); align-items: center; font-size: var(--text-sm); }
.chunk__content { margin: var(--space-2) 0 0; white-space: pre-wrap; line-height: 1.65; }
.small { font-size: var(--text-xs); }
.error { color: var(--color-danger); }
.notice { padding: var(--space-3); border-radius: var(--radius-sm); background: var(--color-surface-muted); }
</style>
