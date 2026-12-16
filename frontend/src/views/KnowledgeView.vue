<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import { knowledgeApi, type KnowledgeDocument, type KnowledgeSearchResult } from "@/api/knowledge";
import { ForbiddenError, errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import AppButton from "@/components/ui/AppButton.vue";
import AppModal from "@/components/ui/AppModal.vue";
import DataTable, { type TableColumn } from "@/components/ui/DataTable.vue";
import FormField from "@/components/ui/FormField.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import PaginationBar from "@/components/ui/PaginationBar.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";
import KnowledgeIndexStatusPanel from "@/components/domain/KnowledgeIndexStatusPanel.vue";

const DOC_TYPES = [
  { value: 1, label: "维修手册" },
  { value: 2, label: "维修案例" },
  { value: 3, label: "操作 SOP" },
  { value: 4, label: "故障代码" },
  { value: 5, label: "质检规范" },
  { value: 6, label: "售后政策" }
];

const STATUS_TONES: Record<number, "success" | "warning" | "danger" | "neutral"> = {
  0: "neutral",
  1: "warning",
  2: "success",
  3: "danger",
  4: "neutral"
};

const columns: TableColumn[] = [
  { key: "title", label: "文档", width: "280px" },
  { key: "type", label: "类型", width: "110px" },
  { key: "scope", label: "品牌 / 型号", width: "150px" },
  { key: "version", label: "版本", width: "120px" },
  { key: "status", label: "状态", width: "110px" },
  { key: "updated", label: "更新时间", width: "170px" },
  { key: "actions", label: "操作", width: "200px" }
];

const auth = useAuthStore();
const router = useRouter();
const canManage = computed(() => auth.hasAnyPerm(["kb:manage"]));

const rows = ref<KnowledgeDocument[]>([]);
const total = ref(0);
const pages = ref(0);
const current = ref(1);
const size = ref(20);
const loading = ref(true);
const error = ref<string | null>(null);

const keyword = ref("");
const statusFilter = ref<"" | 0 | 1 | 2 | 3 | 4>("");
const typeFilter = ref<"" | number>("");

const searchQuery = ref("");
const searchBrand = ref("");
const searchModel = ref("");
const searching = ref(false);
const searchError = ref<string | null>(null);
const searchResult = ref<KnowledgeSearchResult | null>(null);

const importOpen = ref(false);
const importing = ref(false);
const importError = ref<string | null>(null);
const importNotice = ref<string | null>(null);
const indexPanel = ref<InstanceType<typeof KnowledgeIndexStatusPanel> | null>(null);
const emptyImport = () => ({
  title: "",
  docType: 1,
  source: "",
  brand: "",
  deviceModel: "",
  docVersion: "v1",
  desensitized: false,
  file: null as File | null
});

const importForm = reactive(emptyImport());

const hasFilters = computed(
  () => keyword.value.trim() !== "" || statusFilter.value !== "" || typeFilter.value !== ""
);

async function load(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const page = await knowledgeApi.list({
      current: current.value,
      size: size.value,
      keyword: keyword.value.trim() || undefined,
      status: statusFilter.value === "" ? undefined : statusFilter.value,
      docType: typeFilter.value === "" ? undefined : typeFilter.value
    });
    rows.value = page.records;
    total.value = page.total;
    pages.value = page.pages;
  } catch (e) {
    if (e instanceof ForbiddenError) {
      await router.replace({ name: "workspace-home" });
    } else {
      error.value = errorMessage(e);
    }
  } finally {
    loading.value = false;
  }
}

async function runSearch(): Promise<void> {
  if (!searchQuery.value.trim()) {
    return;
  }
  searching.value = true;
  searchError.value = null;
  try {
    searchResult.value = await knowledgeApi.search({
      query: searchQuery.value.trim(),
      brand: searchBrand.value.trim() || undefined,
      deviceModel: searchModel.value.trim() || undefined,
      topK: 5
    });
  } catch (e) {
    searchResult.value = null;
    searchError.value = errorMessage(e);
  } finally {
    searching.value = false;
  }
}

function applyFilters(): void {
  current.value = 1;
  void load();
}

function officialLink(url: string): boolean {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" && ["support.apple.com", "support.microsoft.com"].includes(parsed.host);
  } catch {
    return false;
  }
}

function resetFilters(): void {
  keyword.value = "";
  statusFilter.value = "";
  typeFilter.value = "";
  current.value = 1;
  void load();
}

function openImport(): void {
  if (importing.value) return;
  Object.assign(importForm, emptyImport());
  importError.value = null;
  importNotice.value = null;
  importOpen.value = true;
}

function onFile(event: Event): void {
  const input = event.target as HTMLInputElement;
  if (importForm.file) Object.assign(importForm, emptyImport());
  importForm.desensitized = false;
  importForm.file = input.files && input.files.length > 0 ? input.files[0] : null;
  if (importForm.file && !importForm.title.trim()) {
    importForm.title = importForm.file.name.replace(/\.[^.]+$/, "");
  }
}

async function submitImport(): Promise<void> {
  if (!importForm.file) {
    importError.value = "请选择文件";
    return;
  }
  if (!importForm.title.trim() || !importForm.source.trim()) {
    importError.value = "标题与来源必填";
    return;
  }
  if (importForm.docType === 2 && !importForm.desensitized) {
    importError.value = "维修案例必须先脱敏并勾选“已完成脱敏”";
    return;
  }
  importing.value = true;
  importError.value = null;
  importNotice.value = null;
  try {
    const document = await knowledgeApi.importDocument({
      file: importForm.file,
      title: importForm.title.trim(),
      docType: importForm.docType,
      source: importForm.source.trim(),
      brand: importForm.brand.trim() || undefined,
      deviceModel: importForm.deviceModel.trim() || undefined,
      docVersion: importForm.docVersion.trim() || undefined,
      desensitized: importForm.desensitized
    });
    if (document.status === 3) {
      importNotice.value = "文档已保存，索引失败。请在列表中重建索引。";
    } else {
      importNotice.value = "文档已导入，可检索。";
    }
    importOpen.value = false;
    current.value = 1;
    await Promise.all([load(), indexPanel.value?.load()]);
  } catch (e) {
    importError.value = errorMessage(e);
  } finally {
    importing.value = false;
  }
}

async function toggle(row: KnowledgeDocument): Promise<void> {
  try {
    await knowledgeApi.setEnabled(row.documentId, !row.enabled);
    await Promise.all([load(), indexPanel.value?.load()]);
  } catch (e) {
    error.value = errorMessage(e);
  }
}

async function reindex(row: KnowledgeDocument): Promise<void> {
  try {
    const updated = await knowledgeApi.reindex(row.documentId);
    await Promise.all([load(), indexPanel.value?.load()]);
    if (updated.status === 3) {
      error.value = "重建索引失败，请检查文档内容和检索服务。";
    }
  } catch (e) {
    error.value = errorMessage(e);
  }
}

function openDetail(row: KnowledgeDocument): void {
  void router.push({ name: "knowledge-detail", params: { id: row.documentId } });
}

function fmt(value: string | null): string {
  return value ? value.replace("T", " ").slice(0, 19) : "—";
}

onMounted(load);
</script>

<template>
  <div class="page">
    <PageHeader title="知识库">
      <template #actions>
        <AppButton v-if="canManage" variant="primary" @click="openImport">导入文档</AppButton>
      </template>
    </PageHeader>

    <KnowledgeIndexStatusPanel ref="indexPanel" :can-manage="canManage" @changed="load" />

    <section class="card search" aria-labelledby="kb-search-title">
      <div class="search__head">
        <h2 id="kb-search-title">查找维修资料</h2>
        <details v-if="searchResult" class="muted">
          <summary>检索详情</summary>
          {{ searchResult.embeddingModel }} · {{ searchResult.semantic ? "语义检索" : "关键词检索" }}
          · 已扫描 {{ searchResult.candidates }} 个片段
        </details>
      </div>
      <form class="search__form" @submit.prevent="runSearch">
        <FormField label="问题" for-id="kb-q" required>
          <input class="input" id="kb-q" v-model="searchQuery" placeholder="例如：屏幕闪烁怎么排查" maxlength="500" />
        </FormField>
        <FormField label="品牌" for-id="kb-brand">
          <input class="input" id="kb-brand" v-model="searchBrand" />
        </FormField>
        <FormField label="型号" for-id="kb-model">
          <input class="input" id="kb-model" v-model="searchModel" />
        </FormField>
        <AppButton type="submit" variant="primary" :disabled="searching">
          {{ searching ? "检索中…" : "检索" }}
        </AppButton>
      </form>

      <p v-if="searchError" class="error" role="alert">{{ searchError }}</p>
      <template v-if="searchResult">
        <p v-if="searchResult.truncated" class="warning" role="alert">
          仅显示部分结果，请补充品牌或型号后重试。
        </p>
        <p v-if="searchResult.scopeMatch === 'GENERIC'" class="notice" role="status">
          未找到该机型的专属资料。使用通用资料前请核对机型。
        </p>
        <p v-if="!searchResult.matched" class="empty-hint">
          未找到相关资料，请换用故障现象或部件名称检索。
        </p>
        <ol v-else class="hits">
          <li v-for="hit in searchResult.hits" :key="hit.chunkId" class="hit">
            <div class="hit__head">
              <strong>{{ hit.title }}</strong>
              <span class="muted">{{ hit.docTypeLabel }} · {{ hit.docVersion }}</span>
              <span v-if="hit.brand || hit.deviceModel" class="muted">
                {{ hit.brand || "通用" }} / {{ hit.deviceModel || "通用" }}
              </span>
              <span v-if="hit.pageNo" class="muted">第 {{ hit.pageNo }} 页</span>
              <StatusBadge
                :label="hit.scopeMatch === 'MODEL' ? '本机型资料' : '通用资料'"
                :tone="hit.scopeMatch === 'MODEL' ? 'success' : 'neutral'"
              />
              <StatusBadge v-if="hit.instructionRisk" label="含指令性文本" tone="warning" />
            </div>
            <p v-if="hit.sectionPath && hit.sectionPath !== hit.title" class="hit__path">{{ hit.sectionPath }}</p>
            <p class="hit__content">{{ hit.content }}</p>
            <p v-if="hit.source" class="hit__meta muted">
              <a v-if="officialLink(hit.source)" :href="hit.source" rel="noopener noreferrer" target="_blank">查看官方原文 ↗</a>
              <template v-else>{{ hit.source }}</template>
            </p>
          </li>
        </ol>
        <p class="disclaimer">维修资料仅供参考，保修和报价以工单为准。</p>
      </template>
    </section>

    <form class="filters" @submit.prevent="applyFilters">
      <input v-model="keyword" placeholder="搜索标题或来源" aria-label="关键字" />
      <select v-model="statusFilter" aria-label="索引状态">
        <option value="">全部状态</option>
        <option :value="0">待索引</option>
        <option :value="1">索引中</option>
        <option :value="2">已索引</option>
        <option :value="3">索引失败</option>
        <option :value="4">已停用</option>
      </select>
      <select v-model="typeFilter" aria-label="文档类型">
        <option value="">全部类型</option>
        <option v-for="type in DOC_TYPES" :key="type.value" :value="type.value">{{ type.label }}</option>
      </select>
      <AppButton type="submit" variant="secondary">筛选</AppButton>
      <AppButton v-if="hasFilters" variant="ghost" @click="resetFilters">清除</AppButton>
    </form>

    <p v-if="importNotice" class="notice" role="status">{{ importNotice }}</p>

    <DataTable
      :columns="columns"
      :loading="loading"
      :error="error"
      :empty="!loading && !error && rows.length === 0"
      :empty-title="hasFilters ? '没有匹配的知识文档' : '还没有知识文档'"
      :empty-description="hasFilters ? '请调整筛选条件。' : canManage ? '可导入维修手册或脱敏案例。' : undefined"
      :skeleton-rows="size"
      caption="知识文档列表"
      @retry="load"
    >
      <tr v-for="row in rows" :key="row.documentId">
        <th scope="row">
          <button class="link" type="button" @click="openDetail(row)">{{ row.title }}</button>
        </th>
        <td>{{ row.docTypeLabel }}</td>
        <td>
          <span>{{ row.brand || "通用" }}</span>
          <span v-if="row.deviceModel" class="muted"> / {{ row.deviceModel }}</span>
        </td>
        <td class="mono">{{ row.docVersion }}</td>
        <td>
          <StatusBadge :label="row.statusLabel" :tone="STATUS_TONES[row.status] ?? 'neutral'" />
          <p v-if="row.status === 3 && row.parseError" class="muted small" :title="row.parseError">
            {{ row.parseError.slice(0, 24) }}…
          </p>
        </td>
        <td class="muted">{{ fmt(row.updatedAt) }}</td>
        <td class="actions">
          <AppButton variant="ghost" size="sm" @click="openDetail(row)">详情</AppButton>
          <template v-if="canManage">
            <AppButton variant="ghost" size="sm" @click="reindex(row)">重建</AppButton>
            <AppButton variant="ghost" size="sm" @click="toggle(row)">
              {{ row.enabled ? "停用" : "启用" }}
            </AppButton>
          </template>
        </td>
      </tr>

      <template #footer>
        <PaginationBar
          :current="current"
          :size="size"
          :total="total"
          :pages="pages"
          @update:size="(limit) => { size = limit; current = 1; load(); }"
          @update:page="(page) => { current = page; load(); }"
        />
      </template>
    </DataTable>

    <AppModal :open="importOpen" title="导入知识文档" size="lg" @close="importOpen = false">
      <form class="import" @submit.prevent="submitImport">
        <FormField label="文件" for-id="kb-file" required hint="PDF、DOCX、TXT 或 Markdown，最大 10 MB">
          <input id="kb-file" type="file" accept=".pdf,.docx,.txt,.md,.markdown" @change="onFile" />
        </FormField>
        <FormField label="标题" for-id="kb-title" required>
          <input class="input" id="kb-title" v-model="importForm.title" maxlength="255" />
        </FormField>
        <div class="import__row">
          <FormField label="类型" for-id="kb-type" required>
            <select class="select" id="kb-type" v-model.number="importForm.docType">
              <option v-for="type in DOC_TYPES" :key="type.value" :value="type.value">{{ type.label }}</option>
            </select>
          </FormField>
          <FormField label="版本" for-id="kb-version">
            <input class="input" id="kb-version" v-model="importForm.docVersion" maxlength="32" />
          </FormField>
        </div>
        <div class="import__row">
          <FormField label="品牌" for-id="kb-import-brand" hint="留空表示通用">
            <input class="input" id="kb-import-brand" v-model="importForm.brand" />
          </FormField>
          <FormField label="适用型号" for-id="kb-import-model" hint="留空表示通用">
            <input class="input" id="kb-import-model" v-model="importForm.deviceModel" />
          </FormField>
        </div>
        <FormField label="来源" for-id="kb-source" required hint="填写原作者或文档出处">
          <input class="input" id="kb-source" v-model="importForm.source" maxlength="255" />
        </FormField>
        <label v-if="importForm.docType === 2" class="check">
          <input v-model="importForm.desensitized" type="checkbox" />
          该案例已完成脱敏（客户姓名/手机号/地址/序列号已移除）
        </label>
        <p v-if="importError" class="error" role="alert">{{ importError }}</p>
        <div class="import__actions">
          <AppButton variant="ghost" type="button" @click="importOpen = false">取消</AppButton>
          <AppButton variant="primary" type="submit" :disabled="importing">
            {{ importing ? "导入并索引中…" : "导入" }}
          </AppButton>
        </div>
      </form>
    </AppModal>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: var(--space-4); }
.card { background: var(--color-surface); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: var(--space-4); }
.search__head { display: flex; align-items: baseline; justify-content: space-between; gap: var(--space-3); flex-wrap: wrap; }
.search__head h2 { margin: 0; font-size: var(--text-md); }
.search__form { display: grid; grid-template-columns: 2fr 1fr 1fr auto; gap: var(--space-3); align-items: end; margin-top: var(--space-3); }
.filters { display: flex; gap: var(--space-3); flex-wrap: wrap; align-items: center; }
.filters input, .filters select { min-height: 34px; padding: 0 var(--space-3); border: 1px solid var(--color-border); border-radius: var(--radius-sm); background: var(--color-surface); }
.hits { list-style: none; margin: var(--space-3) 0 0; padding: 0; display: flex; flex-direction: column; gap: var(--space-3); }
.hit { border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: var(--space-3); }
.hit__head { display: flex; flex-wrap: wrap; gap: var(--space-2); align-items: center; }
.hit__path { margin: var(--space-2) 0 0; font-size: var(--text-sm); color: var(--color-text-muted); }
.hit__content { margin: var(--space-2) 0 0; white-space: pre-wrap; line-height: 1.65; }
.hit__meta { margin: var(--space-2) 0 0; font-size: var(--text-xs); }
.disclaimer { margin: var(--space-3) 0 0; padding: var(--space-3); background: var(--color-surface-muted); border-radius: var(--radius-sm); font-size: var(--text-sm); color: var(--color-text-muted); }
.empty-hint { margin: var(--space-3) 0 0; color: var(--color-text-muted); }
.notice { margin: 0; padding: var(--space-3); border-radius: var(--radius-sm); background: var(--color-surface-muted); }
.error { color: var(--color-danger); margin: var(--space-2) 0 0; }
.warning { margin: var(--space-2) 0 0; padding: var(--space-2) var(--space-3); border-left: 3px solid var(--color-warning-border); background: var(--color-warning-soft); color: var(--color-warning); font-size: var(--text-sm); }
.link { background: none; border: 0; padding: 0; color: var(--color-primary); cursor: pointer; font: inherit; text-align: left; }
.link:hover { text-decoration: underline; }
.small { font-size: var(--text-xs); }
.actions { display: flex; gap: var(--space-1); flex-wrap: wrap; }
.import { display: flex; flex-direction: column; gap: var(--space-3); }
.import__row { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-3); }
.import__actions { display: flex; justify-content: flex-end; gap: var(--space-2); }
.check { display: flex; gap: var(--space-2); align-items: center; font-size: var(--text-sm); }
@media (max-width: 900px) {
  .search__form { grid-template-columns: 1fr; }
  .import__row { grid-template-columns: 1fr; }
}
</style>
