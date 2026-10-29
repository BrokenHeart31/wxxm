<script setup lang="ts">
import { useRouter } from "vue-router";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import { useAuthStore } from "@/stores/auth";

const router = useRouter();
const auth = useAuthStore();
</script>

<template>
  <div class="page">
    <div class="state card">
      <span class="state__icon" aria-hidden="true"><AppIcon name="shield" :size="24" /></span>
      <p class="state__code mono">403</p>
      <h1 class="state__title">当前账号无权访问此页面</h1>
      <p class="state__text">
        权限校验由后端 <code>@PreAuthorize</code> 与数据范围共同决定；前端隐藏入口不代表接口安全。
        如需访问，请联系管理员在 <code>sys_role_menu</code> 中授权。
      </p>
      <p v-if="auth.user" class="state__meta">当前角色：{{ auth.roles.join(" / ") || "无" }}</p>
      <div class="state__actions">
        <AppButton variant="primary" icon="arrowLeft" @click="router.back()">返回上一页</AppButton>
        <AppButton variant="secondary" @click="router.push('/')">回到总览</AppButton>
      </div>
    </div>
  </div>
</template>

<style scoped>
.state { display: flex; flex-direction: column; align-items: center; text-align: center; gap: var(--space-3); padding: var(--space-11) var(--space-6); max-width: 640px; margin: 8vh auto 0; }
.state__icon { display: inline-flex; align-items: center; justify-content: center; width: 52px; height: 52px; border-radius: 50%; background: var(--color-warning-soft); color: var(--color-warning); }
.state__code { color: var(--color-text-tertiary); font-size: var(--text-xs); letter-spacing: 0.16em; }
.state__title { font-size: var(--text-xl); }
.state__text { max-width: 56ch; color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.7; }
.state__meta { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.state__actions { display: flex; gap: var(--space-3); margin-top: var(--space-4); flex-wrap: wrap; justify-content: center; }
code { background: var(--color-surface-sunken); color: var(--color-text-secondary); padding: 1px 4px; border-radius: var(--radius-xs); font-size: var(--text-xs); }
</style>
