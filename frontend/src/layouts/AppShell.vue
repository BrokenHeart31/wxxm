<script setup lang="ts">
import { computed, watch } from "vue";
import { RouterLink, RouterView, useRoute, useRouter } from "vue-router";
import { navItems, type NavGroup } from "@/router/routes";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppIcon from "@/components/ui/AppIcon.vue";

const auth = useAuthStore();
const ui = useUiStore();
const route = useRoute();
const router = useRouter();

const GROUP_ORDER: NavGroup[] = ["运营", "业务", "知识", "系统"];
const ROLE_LABELS: Record<string, string> = {
  ADMIN: "管理员",
  MGR: "服务经理",
  CS: "客服",
  TECH: "技师",
  QC: "质检",
  WH: "仓管",
  FIN: "财务"
};

const visibleItems = computed(() => navItems.filter((item) => auth.hasAnyPerm(item.perms)));

const groups = computed(() =>
  GROUP_ORDER.map((group) => ({
    name: group,
    items: visibleItems.value.filter((item) => item.group === group)
  })).filter((group) => group.items.length > 0)
);

const roleText = computed(() => {
  const roles = auth.roles.map((role) => ROLE_LABELS[role] ?? role);
  return roles.length > 0 ? roles.join(" / ") : auth.isStaff ? "员工" : "客户";
});

const initials = computed(() => auth.displayName.slice(0, 1).toUpperCase());

const breadcrumbs = computed(() => {
  const title = route.meta.title;
  if (!title || route.name === "dashboard") {
    return [{ label: "运营总览", to: "/" }];
  }
  const crumbs = [{ label: "运营总览", to: "/" }];
  if (route.meta.breadcrumb) {
    crumbs.push({ label: route.meta.breadcrumb, to: route.name === "order-detail" ? "/orders" : route.path });
  }
  crumbs.push({ label: title, to: route.path });
  return crumbs;
});

async function logout(): Promise<void> {
  await auth.logout();
  await router.replace({ name: "login" });
}

watch(
  () => route.fullPath,
  () => ui.setMobileNav(false)
);
</script>

<template>
  <div class="shell" :class="{ 'shell--collapsed': ui.sidebarCollapsed }">
    <aside class="sidebar" :class="{ 'sidebar--open': ui.mobileNavOpen }" aria-label="侧边栏">
      <div class="brand">
        <span class="brand__mark" aria-hidden="true">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
            <path d="M4 7h7v10H4z" />
            <path d="M13 7h7v6h-7z" />
            <path d="M7.5 4v6M17.5 16v4" />
          </svg>
        </span>
        <span class="brand__text">
          <strong>维修台</strong>
          <small>售后维修 · 质保追溯</small>
        </span>
        <button class="brand__collapse" type="button" :aria-label="ui.sidebarCollapsed ? '展开导航' : '收起导航'" :aria-expanded="!ui.sidebarCollapsed" @click="ui.toggleSidebar()">
          <AppIcon :name="ui.sidebarCollapsed ? 'chevronRight' : 'chevronLeft'" :size="16" />
        </button>
      </div>

      <nav class="nav" aria-label="主导航">
        <div v-for="group in groups" :key="group.name" class="nav__group">
          <p class="nav__group-title">{{ group.name }}</p>
          <RouterLink
            v-for="item in group.items"
            :key="item.name"
            :to="item.path"
            class="nav__link"
            :class="{ 'nav__link--active': route.path === item.path || (item.name === 'orders' && route.name === 'order-detail') }"
            :aria-label="ui.sidebarCollapsed ? item.title : undefined"
            :aria-current="route.path === item.path || (item.name === 'orders' && route.name === 'order-detail') ? 'page' : undefined"
            :title="ui.sidebarCollapsed ? item.title : undefined"
          >
            <AppIcon :name="item.icon" :size="18" />
            <span class="nav__label">{{ item.title }}</span>
            <span v-if="item.planned" class="nav__badge">规划中</span>
          </RouterLink>
        </div>
      </nav>

      <div class="sidebar__footer">
        <div class="user-card">
          <span class="user-card__avatar" aria-hidden="true">{{ initials }}</span>
          <div class="user-card__text">
            <strong>{{ auth.displayName }}</strong>
            <small>{{ roleText }}</small>
          </div>
          <button type="button" class="user-card__logout" aria-label="退出登录" title="退出登录" @click="logout">
            <AppIcon name="logout" :size="16" />
          </button>
        </div>
      </div>
    </aside>

    <div v-if="ui.mobileNavOpen" class="nav-backdrop" aria-hidden="true" @click="ui.setMobileNav(false)" />

    <div class="main">
      <header class="topbar">
        <button class="topbar__menu" type="button" aria-label="打开导航" :aria-expanded="ui.mobileNavOpen" @click="ui.setMobileNav(true)">
          <AppIcon name="menu" :size="20" />
        </button>
        <nav class="crumbs" aria-label="面包屑">
          <template v-for="(crumb, index) in breadcrumbs" :key="crumb.to">
            <span v-if="index > 0" class="crumbs__sep" aria-hidden="true">/</span>
            <RouterLink v-if="index < breadcrumbs.length - 1" :to="crumb.to" class="crumbs__link">{{ crumb.label }}</RouterLink>
            <span v-else class="crumbs__current" aria-current="page">{{ crumb.label }}</span>
          </template>
        </nav>
        <div class="topbar__right">
          <span class="env-chip" title="后端目标库为 wxxm_test；生产部署需切换配置">
            <span class="dot" aria-hidden="true" />
            工作台
          </span>
          <span class="topbar__user">{{ auth.displayName }}</span>
        </div>
      </header>

      <main id="main-content" class="content" tabindex="-1">
        <RouterView />
      </main>
    </div>
  </div>
</template>

<style scoped>
.shell { min-height: 100vh; background: var(--color-bg); }
.sidebar {
  position: fixed;
  inset: 0 auto 0 0;
  z-index: var(--z-header);
  width: var(--layout-sidebar);
  display: flex;
  flex-direction: column;
  background: var(--sidebar-bg);
  color: var(--sidebar-text);
  border-right: 1px solid var(--sidebar-border);
  transition: width var(--duration-base) var(--ease-standard), transform var(--duration-base) var(--ease-standard);
}
.shell--collapsed .sidebar { width: var(--layout-sidebar-collapsed); }
.brand { display: flex; align-items: center; gap: var(--space-3); height: 64px; padding: 0 var(--space-5); border-bottom: 1px solid var(--sidebar-border); }
.brand__mark { display: inline-flex; color: var(--sidebar-accent); flex: 0 0 auto; }
.brand__text { display: flex; flex-direction: column; line-height: 1.2; min-width: 0; }
.brand__text strong { font-size: var(--text-md); color: var(--sidebar-text-strong); letter-spacing: 0.02em; }
.brand__text small { margin-top: 2px; font-size: 10px; color: var(--sidebar-text-muted); white-space: nowrap; }
.brand__collapse { margin-left: auto; display: inline-flex; padding: var(--space-1); border: none; border-radius: var(--radius-xs); background: transparent; color: var(--sidebar-text-muted); }
.brand__collapse:hover { background: var(--sidebar-bg-hover); color: var(--sidebar-text); }
.nav { flex: 1; overflow-y: auto; padding: var(--space-4) var(--space-3); }
.nav__group + .nav__group { margin-top: var(--space-5); }
.nav__group-title { padding: 0 var(--space-3) var(--space-2); color: var(--sidebar-text-muted); font-size: 10px; font-weight: var(--weight-semibold); letter-spacing: 0.14em; }
.nav__link { display: flex; align-items: center; gap: var(--space-3); padding: var(--space-3); border-radius: var(--radius-sm); color: var(--sidebar-text); font-size: var(--text-sm); text-decoration: none; min-height: 38px; }
.nav__link:hover { background: var(--sidebar-bg-hover); color: var(--color-white); text-decoration: none; }
.nav__link--active { background: var(--sidebar-bg-active); color: var(--color-white); box-shadow: inset 2px 0 0 var(--sidebar-accent); }
.nav__label { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.nav__badge { margin-left: auto; padding: 0 6px; border: 1px solid var(--sidebar-border); border-radius: var(--radius-pill); color: var(--sidebar-text-muted); font-size: 10px; }
.sidebar__footer { padding: var(--space-4); border-top: 1px solid var(--sidebar-border); }
.user-card { display: flex; align-items: center; gap: var(--space-3); }
.user-card__avatar { display: inline-flex; align-items: center; justify-content: center; width: 32px; height: 32px; border-radius: 50%; background: var(--sidebar-bg-active); color: var(--color-white); font-weight: var(--weight-semibold); flex: 0 0 auto; }
.user-card__text { display: flex; flex-direction: column; min-width: 0; line-height: 1.3; }
.user-card__text strong { font-size: var(--text-sm); color: var(--sidebar-user-text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.user-card__text small { color: var(--sidebar-text-muted); font-size: 10px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.user-card__logout { margin-left: auto; border: none; background: transparent; color: var(--sidebar-text-muted); padding: var(--space-1); border-radius: var(--radius-xs); }
.user-card__logout:hover { background: var(--sidebar-bg-hover); color: var(--color-white); }
.shell--collapsed .brand__text,
.shell--collapsed .nav__group-title,
.shell--collapsed .nav__label,
.shell--collapsed .nav__badge,
.shell--collapsed .user-card__text,
.shell--collapsed .user-card__logout { display: none; }
/* 收起态必须仍能展开：折叠按钮留在品牌区，与图标竖排（否则收起后只有一个图标，无法恢复） */
.shell--collapsed .brand { flex-direction: column; justify-content: center; gap: 2px; padding: 0; }
.shell--collapsed .brand__collapse { margin-left: 0; }
.shell--collapsed .nav__link { justify-content: center; padding: var(--space-3) 0; }
.shell--collapsed .sidebar__footer { padding: var(--space-3) 0; }
.shell--collapsed .user-card { justify-content: center; }
.main { margin-left: var(--layout-sidebar); min-height: 100vh; display: flex; flex-direction: column; transition: margin-left var(--duration-base) var(--ease-standard); }
.shell--collapsed .main { margin-left: var(--layout-sidebar-collapsed); }
.topbar { position: sticky; top: 0; z-index: var(--z-header); display: flex; align-items: center; gap: var(--space-4); height: var(--layout-topbar); padding: 0 var(--space-7); background: var(--color-surface); border-bottom: var(--border-default); }
.topbar__menu { display: none; border: none; background: transparent; color: var(--color-text-secondary); padding: var(--space-2); border-radius: var(--radius-xs); }
.crumbs { display: flex; align-items: center; gap: var(--space-2); font-size: var(--text-xs); min-width: 0; overflow: hidden; }
.crumbs__link { color: var(--color-text-tertiary); }
.crumbs__link:hover { color: var(--color-primary); }
.crumbs__sep { color: var(--color-border-strong); }
.crumbs__current { color: var(--color-text); font-weight: var(--weight-medium); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.topbar__right { margin-left: auto; display: flex; align-items: center; gap: var(--space-4); }
.env-chip { display: inline-flex; align-items: center; gap: var(--space-2); padding: 2px var(--space-3); border: 1px solid var(--color-success-border); border-radius: var(--radius-pill); background: var(--color-success-soft); color: var(--color-success); font-size: 10px; }
.topbar__user { color: var(--color-text-secondary); font-size: var(--text-xs); }
.content { flex: 1; outline: none; }
.nav-backdrop { position: fixed; inset: 0; z-index: calc(var(--z-header) - 1); background: var(--overlay-backdrop); }

@media (max-width: 1024px) {
  .sidebar { transform: translateX(-100%); width: var(--layout-sidebar); }
  .sidebar--open { transform: translateX(0); }
  .shell--collapsed .sidebar { width: var(--layout-sidebar); }
  .main, .shell--collapsed .main { margin-left: 0; }
  .topbar__menu { display: inline-flex; }
  .topbar { padding: 0 var(--space-5); }
  .shell--collapsed .brand__text { display: flex; }
  .shell--collapsed .brand__collapse { display: inline-flex; }
  .shell--collapsed .nav__group-title { display: block; }
  .shell--collapsed .nav__label { display: inline; }
  .shell--collapsed .nav__badge { display: inline-flex; }
  .shell--collapsed .user-card__text { display: flex; }
  .shell--collapsed .user-card__logout { display: inline-flex; }
  .shell--collapsed .brand { justify-content: flex-start; padding: 0 var(--space-5); }
  .shell--collapsed .nav__link { justify-content: flex-start; padding: var(--space-3); }
}
</style>
