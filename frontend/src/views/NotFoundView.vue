<script setup lang="ts">
import { useRouter } from "vue-router";
import AppButton from "@/components/ui/AppButton.vue";

const router = useRouter();
</script>

<template>
  <div class="page">
    <div class="state card">
      <p class="state__code mono">404</p>
      <h1 class="state__title">页面不存在</h1>
      <p class="state__text">地址可能已失效，或该工单/记录不在你的数据范围内。</p>
      <div class="state__actions">
        <AppButton variant="primary" @click="router.push('/orders')">前往工单列表</AppButton>
        <AppButton variant="secondary" @click="router.push('/')">回到总览</AppButton>
      </div>
    </div>
  </div>
</template>

<style scoped>
.state { display: flex; flex-direction: column; align-items: center; text-align: center; gap: var(--space-3); padding: var(--space-11) var(--space-6); max-width: 560px; margin: 10vh auto 0; }
.state__code { color: var(--color-text-tertiary); font-size: var(--text-xs); letter-spacing: 0.16em; }
.state__title { font-size: var(--text-xl); }
.state__text { color: var(--color-text-secondary); font-size: var(--text-sm); }
.state__actions { display: flex; gap: var(--space-3); margin-top: var(--space-4); }
</style>
