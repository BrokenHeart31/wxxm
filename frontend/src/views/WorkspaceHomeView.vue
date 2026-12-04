<script setup lang="ts">
import EmptyState from "@/components/ui/EmptyState.vue";
import { navItems } from "@/router/routes";
import { useAuthStore } from "@/stores/auth";

const auth = useAuthStore();
</script>

<template>
  <section class="page page-stack">
    <h1>工作台</h1>
    <EmptyState v-if="navItems.some((item) => auth.hasAnyPerm(item.perms))" icon="info"
      title="请选择工作区" description="从导航进入可用的业务页面。" />
    <EmptyState v-else icon="info" title="工作区待配置" description="请联系管理员设置工作岗位。" />
  </section>
</template>
