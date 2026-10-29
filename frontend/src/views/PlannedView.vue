<script setup lang="ts">
import { useRouter } from "vue-router";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import PageHeader from "@/components/ui/PageHeader.vue";

const props = withDefaults(
  defineProps<{
    title: string;
    description: string;
    plannedTask?: string;
  }>(),
  { plannedTask: "" }
);
const router = useRouter();
</script>

<template>
  <div class="page page-stack">
    <PageHeader :title="props.title" eyebrow="未开放" description="该模块尚无可用后端接口，页面不伪造数据或成功结果。">
      <template #badge><span class="planned-badge">规划中</span></template>
    </PageHeader>

    <section class="card planned">
      <div class="planned__icon" aria-hidden="true"><AppIcon name="info" :size="24" /></div>
      <div class="planned__content">
        <h2>为什么现在不能使用</h2>
        <p>{{ props.description }}</p>
        <dl class="planned__facts">
          <div>
            <dt>计划任务</dt>
            <dd>{{ props.plannedTask || "未排期" }}</dd>
          </div>
          <div>
            <dt>当前状态</dt>
            <dd>无可用 API · 无可用数据模型 · 后端未实现</dd>
          </div>
          <div>
            <dt>页面原则</dt>
            <dd>宁可显示"未开放"，也不返回假数据或伪造按钮成功</dd>
          </div>
        </dl>
        <div class="planned__actions">
          <AppButton variant="primary" @click="router.push('/orders')">查看维修工单</AppButton>
          <AppButton variant="secondary" @click="router.push('/')">回到总览</AppButton>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.planned-badge { display: inline-flex; padding: 2px var(--space-3); border: 1px solid var(--color-neutral-border); border-radius: var(--radius-pill); background: var(--color-neutral-soft); color: var(--color-neutral); font-size: var(--text-xs); }
.planned { display: flex; gap: var(--space-6); padding: var(--space-8); align-items: flex-start; }
.planned__icon { display: inline-flex; align-items: center; justify-content: center; width: 44px; height: 44px; border-radius: 50%; background: var(--color-info-soft); color: var(--color-info); flex: 0 0 auto; }
.planned__content h2 { font-size: var(--text-md); margin-bottom: var(--space-2); }
.planned__content p { color: var(--color-text-secondary); font-size: var(--text-sm); line-height: 1.7; max-width: 76ch; }
.planned__facts { margin-top: var(--space-6); display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: var(--space-5); }
.planned__facts dt { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.planned__facts dd { margin: var(--space-1) 0 0; color: var(--color-text); font-size: var(--text-sm); }
.planned__actions { display: flex; gap: var(--space-3); margin-top: var(--space-7); flex-wrap: wrap; }
</style>
