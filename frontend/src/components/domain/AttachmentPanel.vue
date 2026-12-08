<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from "vue";
import { attachmentApi } from "@/api/endpoints";
import { errorMessage } from "@/api/errors";
import type { AttachmentItem } from "@/api/types";
import { actorLabel, formatDateTime } from "@/utils/format";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import AppModal from "@/components/ui/AppModal.vue";
import EmptyState from "@/components/ui/EmptyState.vue";

const props = withDefaults(
  defineProps<{
    /** 上传时使用的业务类型：1 诊断证据 / 3 交付签名。 */
    bizType: number;
    /** 上传时的归属对象 id（工单 id）；不传则暂存（仅 `bizType=1` 允许）。 */
    ownerId?: number;
    attachments: AttachmentItem[];
    canUpload: boolean;
    /** 标题（签名件与证据件用不同措辞）。 */
    title?: string;
    description?: string;
    /** 列表为空时的说明。 */
    emptyText?: string;
    /** 紧凑模式：用于弹窗内嵌，不渲染外层卡片头。 */
    embedded?: boolean;
    hideHints?: boolean;
  }>(),
  {
    ownerId: undefined,
    title: "故障证据附件",
    description: "支持 JPG / PNG / WebP / PDF，单文件 ≤ 10MB。",
    emptyText: "还没有上传任何证据。",
    embedded: false,
    hideHints: false
  }
);

const emit = defineEmits<{ uploaded: [AttachmentItem]; removed: [] }>();

const uploading = ref(false);
const uploadError = ref<string | null>(null);
const uploadNote = ref<string | null>(null);
const fileInput = ref<HTMLInputElement | null>(null);
const downloadingId = ref<number | null>(null);
const downloadError = ref<{ attachmentId: number; message: string } | null>(null);

const previewItem = ref<AttachmentItem | null>(null);
const previewUrl = ref<string | null>(null);
const previewLoading = ref(false);
const previewError = ref<string | null>(null);
let previewRequest = 0;

const sorted = computed(() => [...props.attachments].sort((a, b) => a.attachmentId - b.attachmentId));

function isImage(contentType: string): boolean {
  return contentType === "image/jpeg" || contentType === "image/png" || contentType === "image/webp";
}

function sizeText(bytes: number): string {
  if (bytes >= 1024 * 1024) {
    return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  }
  if (bytes >= 1024) {
    return `${Math.round(bytes / 1024)} KB`;
  }
  return `${bytes} B`;
}

/** 类型说明只用于展示；真正的类型判定在服务端（嗅探文件头）。 */
function typeLabel(item: AttachmentItem): string {
  switch (item.contentType) {
    case "image/jpeg": return "JPEG";
    case "image/png": return "PNG";
    case "image/webp": return "WebP";
    case "application/pdf": return "PDF";
    default: return item.contentType || "未知";
  }
}

function pickFile(): void {
  uploadError.value = null;
  uploadNote.value = null;
  fileInput.value?.click();
}

async function onFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  // 允许连续选择同一个文件（否则第二次 change 不触发）
  input.value = "";
  if (!file) {
    return;
  }
  uploadError.value = null;
  uploadNote.value = null;
  if (file.size === 0) {
    uploadError.value = "文件为空，不能上传。";
    return;
  }
  if (file.size > 10 * 1024 * 1024) {
    uploadError.value = "文件超过 10MB，请压缩后重试。";
    return;
  }
  uploading.value = true;
  try {
    const result = await attachmentApi.upload(file, props.bizType, props.ownerId);
    uploadNote.value = result.deduped
      ? "该文件此前已上传过，已复用同一条记录（未重复存储）。"
      : "上传成功。";
    emit("uploaded", {
      attachmentId: result.attachmentId,
      bizType: result.bizType,
      bizId: result.bizId,
      fileName: result.fileName,
      contentType: result.contentType,
      sizeBytes: result.sizeBytes,
      uploadedBy: result.uploadedBy,
      createdAt: result.createdAt
    });
  } catch (ex) {
    // 失败必须可见且可重试：不吞异常，也不把失败渲染成"已上传"
    uploadError.value = errorMessage(ex);
  } finally {
    uploading.value = false;
  }
}

function triggerSave(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = fileName;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  // 交给浏览器读取后再释放
  window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

async function download(item: AttachmentItem): Promise<void> {
  if (downloadingId.value !== null) return;
  downloadingId.value = item.attachmentId;
  downloadError.value = null;
  try {
    const { blob, fileName } = await attachmentApi.fetch(item.attachmentId);
    triggerSave(blob, fileName || item.fileName);
  } catch (ex) {
    downloadError.value = { attachmentId: item.attachmentId, message: `下载失败：${errorMessage(ex)}` };
  } finally {
    downloadingId.value = null;
  }
}

async function preview(item: AttachmentItem): Promise<void> {
  const request = ++previewRequest;
  clearPreviewUrl();
  previewItem.value = item;
  previewError.value = null;
  previewLoading.value = true;
  try {
    const { blob } = await attachmentApi.fetch(item.attachmentId, true);
    if (request !== previewRequest) return;
    if (!isImage(blob.type)) {
      onPreviewImageError();
      return;
    }
    previewUrl.value = URL.createObjectURL(blob);
  } catch (ex) {
    if (request === previewRequest) previewError.value = `预览失败：${errorMessage(ex)}`;
  } finally {
    if (request === previewRequest) previewLoading.value = false;
  }
}

function clearPreviewUrl(): void {
  if (previewUrl.value) {
    URL.revokeObjectURL(previewUrl.value);
    previewUrl.value = null;
  }
}

function onPreviewImageError(): void {
  clearPreviewUrl();
  previewError.value = "无法显示这张图片。你可以下载原件查看。";
}

function closePreview(): void {
  previewRequest++;
  previewItem.value = null;
  clearPreviewUrl();
}

onBeforeUnmount(closePreview);
</script>

<template>
  <section :class="embedded ? 'att att--embedded' : 'card att'">
    <header v-if="!embedded" class="card-header">
      <div>
        <h2 class="card-title">{{ title }}</h2>
        <p class="card-subtitle">{{ description }}</p>
      </div>
      <AppButton v-if="canUpload" variant="secondary" size="sm" icon="plus" :loading="uploading" @click="pickFile">
        {{ uploading ? "上传中…" : "上传附件" }}
      </AppButton>
    </header>

    <div v-if="embedded" class="att__embedded-head">
      <div>
        <p class="att__embedded-title">{{ title }}</p>
        <p class="card-subtitle">{{ description }}</p>
      </div>
      <AppButton v-if="canUpload" variant="secondary" size="sm" icon="plus" :loading="uploading" @click="pickFile">
        {{ uploading ? "上传中…" : "上传" }}
      </AppButton>
    </div>

    <!-- 上传入口：label 关联隐藏 input，键盘可达 -->
    <input
      ref="fileInput"
      class="visually-hidden"
      type="file"
      accept="image/jpeg,image/png,image/webp,application/pdf"
      :aria-label="`选择要上传的附件（${title}）`"
      :disabled="!canUpload || uploading"
      @change="onFileChange"
    />

    <p v-if="!canUpload && !hideHints" class="att__hint">
      <AppIcon name="info" :size="14" /> 当前账号可以查看附件，无法上传。
    </p>

    <!-- 上传状态：aria-live 保证读屏能听到"上传中/成功/失败" -->
    <p v-if="uploading" class="att__status" role="status" aria-live="polite">正在上传，请勿关闭页面…</p>
    <p v-else-if="uploadNote" class="att__ok" role="status" aria-live="polite">
      <AppIcon name="check" :size="14" /> {{ uploadNote }}
    </p>
    <p v-if="uploadError" class="att__error" role="alert">
      <AppIcon name="alert" :size="14" /> {{ uploadError }}
      <button v-if="canUpload" type="button" class="att__retry" @click="pickFile">重新选择文件</button>
    </p>
    <p v-if="downloadError && !previewItem" class="att__error" role="alert">{{ downloadError.message }}</p>

    <EmptyState v-if="sorted.length === 0 && !hideHints" icon="file" :title="emptyText" description="上传后会显示在这里，可预览图片或下载原件。" />

    <ul v-else-if="sorted.length" class="att__list">
      <li v-for="item in sorted" :key="item.attachmentId" class="att__row">
        <span class="att__badge" aria-hidden="true">{{ typeLabel(item) }}</span>
        <div class="att__main">
          <p class="att__name" :title="item.fileName">{{ item.fileName }}</p>
          <p class="att__meta">
            {{ sizeText(item.sizeBytes) }} · {{ actorLabel(item.uploadedBy, item.uploadedByName, item.uploadedByActive) }} · {{ formatDateTime(item.createdAt) }}
            <span v-if="item.bizId === 0" class="att__staged">暂存（未归属业务对象）</span>
          </p>
        </div>
        <div class="att__actions">
          <AppButton
            v-if="isImage(item.contentType)"
            variant="ghost"
            size="sm"
            icon="external"
            :aria-label="`预览 ${item.fileName}`"
            @click="preview(item)"
          >
            预览
          </AppButton>
          <AppButton
            variant="ghost"
            size="sm"
            icon="file"
            :loading="downloadingId === item.attachmentId"
            :aria-label="`下载 ${item.fileName}`"
            :aria-disabled="downloadingId !== null || undefined"
            @click="download(item)"
          >
            下载
          </AppButton>
        </div>
      </li>
    </ul>

    <AppModal :open="previewItem !== null" :title="previewItem?.fileName ?? ''" size="lg" @close="closePreview">
      <p v-if="previewLoading" role="status" aria-live="polite">正在加载图片…</p>
      <p v-else-if="previewError" class="att__error" role="alert">{{ previewError }}</p>
      <img
        v-else-if="previewUrl && previewItem"
        class="att__preview"
        :src="previewUrl"
        :alt="`附件预览：${previewItem.fileName}`"
        @error="onPreviewImageError"
      />
      <p v-if="downloadError && downloadError.attachmentId === previewItem?.attachmentId" class="att__error" role="alert">
        {{ downloadError.message }}
      </p>
      <template #footer>
        <AppButton
          v-if="previewItem"
          variant="secondary"
          size="sm"
          icon="file"
          :aria-disabled="downloadingId !== null || undefined"
          :aria-busy="downloadingId === previewItem.attachmentId || undefined"
          @click="download(previewItem)"
        >
          {{ downloadingId === previewItem.attachmentId ? "正在下载…" : "下载原件" }}
        </AppButton>
      </template>
    </AppModal>
  </section>
</template>

<style scoped>
.att { display: flex; flex-direction: column; }
.att--embedded { gap: var(--space-3); }
.att__embedded-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); }
.att__embedded-title { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.att__hint { display: flex; align-items: center; gap: var(--space-2); padding: var(--space-3) var(--space-6); color: var(--color-text-secondary); font-size: var(--text-xs); }
.att__status,
.att__ok,
.att__error { display: flex; align-items: center; gap: var(--space-2); padding: var(--space-3) var(--space-6); font-size: var(--text-xs); }
.att__status { color: var(--color-text-secondary); }
.att__ok { color: var(--color-success); }
.att__error { color: var(--color-danger); flex-wrap: wrap; }
.att__retry { border: none; background: none; color: var(--color-primary); font-size: var(--text-xs); text-decoration: underline; }
.att__list { display: flex; flex-direction: column; }
.att__row { display: flex; align-items: center; gap: var(--space-4); padding: var(--space-3) var(--space-6); border-top: var(--border-default); flex-wrap: wrap; }
.att__badge { flex: 0 0 auto; padding: var(--space-1) var(--space-2); border: var(--border-default); border-radius: var(--radius-xs); background: var(--color-surface-sunken); color: var(--color-text-secondary); font-size: var(--text-xs); text-align: center; }
.att__main { min-width: 0; flex: 1; }
.att__name { font-size: var(--text-sm); color: var(--color-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.att__meta { margin-top: var(--space-1); color: var(--color-text-secondary); font-size: var(--text-xs); }
.att__staged { margin-left: var(--space-2); color: var(--color-warning); }
.att__actions { display: flex; gap: var(--space-1); margin-left: auto; }
.att__preview { display: block; width: 100%; max-height: 60vh; object-fit: contain; border-radius: var(--radius-sm); background: var(--color-surface-sunken); }
@media (max-width: 720px) {
  .att__row { align-items: flex-start; }
  .att__actions { margin-left: 0; width: 100%; justify-content: flex-end; }
}
</style>
