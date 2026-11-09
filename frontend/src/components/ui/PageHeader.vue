<script setup lang="ts">
/**
 * 页面标题区（全站唯一标题组合方式）。
 *
 * <p>层级：eyebrow（这是什么模块）→ 标题（我在哪）→ 描述（这一页能做什么）
 * → meta（口径/更新时间等次要信息）。操作区固定在右侧，窄屏自动换行到标题下方。
 */
withDefaults(
  defineProps<{
    title: string;
    description?: string;
    eyebrow?: string;
    /** 紧凑模式：详情页顶部使用，减少首屏占用。 */
    compact?: boolean;
  }>(),
  { description: "", eyebrow: "", compact: false }
);
</script>

<template>
  <header class="ph" :class="{ 'ph--compact': compact }">
    <div class="ph__main">
      <p v-if="eyebrow" class="ph__eyebrow">
        <span class="ph__tick" aria-hidden="true" />
        {{ eyebrow }}
      </p>
      <div class="ph__title-row">
        <h1 class="ph__title">{{ title }}</h1>
        <slot name="badge" />
      </div>
      <p v-if="description" class="ph__description">{{ description }}</p>
      <div v-if="$slots.meta" class="ph__meta"><slot name="meta" /></div>
    </div>
    <div v-if="$slots.actions" class="ph__actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.ph {
  position: relative;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-6);
  flex-wrap: wrap;
  padding-bottom: var(--space-5);
  border-bottom: 1px solid var(--color-border-subtle);
}
/* 标题下的“光轨”：从主色渐隐，给页面一个视觉起点 */
.ph::after {
  content: "";
  position: absolute;
  left: 0;
  bottom: -1px;
  width: 168px;
  height: 1px;
  background: linear-gradient(90deg, var(--color-primary), transparent);
  opacity: 0.55;
}
.ph__main { min-width: 0; flex: 1 1 420px; }
.ph__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2);
  margin-bottom: var(--space-2);
  color: var(--color-text-tertiary);
  font-size: var(--text-micro);
  font-weight: var(--weight-semibold);
  letter-spacing: var(--tracking-caps);
  text-transform: uppercase;
}
.ph__tick {
  width: 14px;
  height: 1px;
  background: var(--color-primary);
  opacity: 0.85;
}
.ph__title-row { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.ph__title {
  font-size: var(--text-2xl);
  line-height: var(--leading-tight);
  letter-spacing: var(--tracking-tight);
  font-weight: var(--weight-semibold);
}
.ph__description {
  margin-top: var(--space-2);
  max-width: 76ch;
  color: var(--color-text-secondary);
  font-size: var(--text-sm);
  line-height: var(--leading-snug);
}
.ph__meta {
  margin-top: var(--space-3);
  display: flex;
  align-items: center;
  gap: var(--space-3);
  flex-wrap: wrap;
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.ph__actions { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.ph--compact { padding-bottom: var(--space-4); }
.ph--compact .ph__title { font-size: var(--text-xl); }
.ph--compact .ph__description { margin-top: var(--space-1); }

@media (max-width: 720px) {
  .ph { gap: var(--space-4); }
  .ph__title { font-size: var(--text-xl); }
  .ph__actions { width: 100%; }
}
</style>
