<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { RouterLink, RouterView, useRoute, useRouter } from "vue-router";
import { navItems, type NavGroup } from "@/router/routes";
import { dashboardViewFor } from "@/utils/dashboardRole";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppIcon from "@/components/ui/AppIcon.vue";
import CommandPalette from "@/components/ui/CommandPalette.vue";

const auth = useAuthStore();
const ui = useUiStore();
const route = useRoute();
const router = useRouter();
const palette = ref<InstanceType<typeof CommandPalette> | null>(null);
const sidebar = ref<HTMLElement | null>(null);
const navToggle = ref<HTMLButtonElement | null>(null);

function focusMobileNav(): void {
  if (!ui.mobileNavOpen || document.activeElement !== navToggle.value) return;
  sidebar.value?.querySelector<HTMLElement>(".nav__link")?.focus({ preventScroll: true });
}

async function openMobileNav(): Promise<void> {
  if (ui.mobileNavOpen) {
    await closeMobileNav();
    return;
  }
  ui.setMobileNav(true);
  await nextTick();
  requestAnimationFrame(() => requestAnimationFrame(focusMobileNav));
}

async function closeMobileNav(event?: Event): Promise<void> {
  if (!ui.mobileNavOpen || event?.defaultPrevented) return;
  event?.preventDefault();
  ui.setMobileNav(false);
  await nextTick();
  navToggle.value?.focus();
}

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
const dashboardLabel = computed(() => dashboardViewFor(auth.roles).title);

/** 详情页归属：让侧边栏在详情页仍高亮父级，而不是整列失去焦点。 */
const DETAIL_PARENT: Record<string, string> = {
  "order-detail": "orders",
  "knowledge-detail": "knowledge"
};

function isActive(name: string, path: string): boolean {
  if (route.path === path) {
    return true;
  }
  const parent = DETAIL_PARENT[String(route.name)];
  return !!parent && parent === name;
}

const breadcrumbs = computed(() => {
  const title = route.meta.title;
  if (!title || route.name === "dashboard") {
    return [{ label: dashboardLabel.value, to: "/" }];
  }
  const crumbs = [{ label: dashboardLabel.value, to: "/" }];
  if (route.meta.breadcrumb) {
    crumbs.push({ label: route.meta.breadcrumb, to: route.name === "order-detail" ? "/orders" : route.path });
  }
  crumbs.push({ label: title, to: route.path });
  return crumbs;
});

const shortcutLabel = computed(() => {
  if (typeof navigator === "undefined") {
    return "Ctrl K";
  }
  return /Mac|iPhone|iPad/i.test(navigator.platform) ? "⌘ K" : "Ctrl K";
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
  <div class="shell" :class="{ 'shell--collapsed': ui.sidebarCollapsed }" @keydown.esc="closeMobileNav">
    <aside id="workspace-sidebar" ref="sidebar" class="sidebar" :class="{ 'sidebar--open': ui.mobileNavOpen }" aria-label="侧边栏" @transitionend.self="focusMobileNav">
      <div class="brand">
        <span class="brand__mark" aria-hidden="true">
          <svg width="26" height="26" viewBox="0 0 26 26" fill="none">
            <defs>
              <linearGradient id="wxxm-mark" x1="2" y1="2" x2="24" y2="24" gradientUnits="userSpaceOnUse">
                <stop stop-color="#6FE3CB" />
                <stop offset="1" stop-color="#08806D" />
              </linearGradient>
            </defs>
            <rect x="3.2" y="5" width="12.4" height="9.2" rx="2" stroke="url(#wxxm-mark)" stroke-width="1.6" />
            <rect x="10.4" y="11.8" width="12.4" height="9.2" rx="2" stroke="url(#wxxm-mark)" stroke-width="1.6" fill="#080F10" />
            <path d="M14.6 16.4l1.7 1.7 3-3.2" stroke="#6FE3CB" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
        <span class="brand__text">
          <strong>维修台</strong>
          <small>SERVICE OS · 质保追溯</small>
        </span>
        <button
          class="brand__collapse"
          type="button"
          :aria-label="ui.sidebarCollapsed ? '展开导航' : '收起导航'"
          :aria-expanded="!ui.sidebarCollapsed"
          @click="ui.toggleSidebar()"
        >
          <AppIcon :name="ui.sidebarCollapsed ? 'chevronRight' : 'chevronLeft'" :size="15" />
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
            :class="{ 'nav__link--active': isActive(item.name, item.path) }"
            :aria-label="ui.sidebarCollapsed ? (item.name === 'dashboard' ? dashboardLabel : item.title) : undefined"
            :aria-current="isActive(item.name, item.path) ? 'page' : undefined"
            :title="ui.sidebarCollapsed ? (item.name === 'dashboard' ? dashboardLabel : item.title) : undefined"
          >
            <span class="nav__icon"><AppIcon :name="item.icon" :size="17" /></span>
            <span class="nav__label">{{ item.name === "dashboard" ? dashboardLabel : item.title }}</span>
            <span v-if="item.planned" class="nav__badge">规划</span>
            <span class="nav__active-dot" aria-hidden="true" />
          </RouterLink>
        </div>
      </nav>

      <div class="sidebar__footer">
        <div class="user-card">
          <span class="user-card__avatar" aria-hidden="true">
            {{ initials }}
            <span class="user-card__status" />
          </span>
          <div class="user-card__text">
            <strong>{{ auth.displayName }}</strong>
            <small>{{ roleText }}</small>
          </div>
          <button type="button" class="user-card__logout" aria-label="退出登录" title="退出登录" @click="logout">
            <AppIcon name="logout" :size="15" />
          </button>
        </div>
        <p class="sidebar__build"><span class="dot" aria-hidden="true" />本地环境 · 审计开启</p>
      </div>
    </aside>

    <div v-if="ui.mobileNavOpen" class="nav-backdrop" aria-hidden="true" @click="closeMobileNav" />

    <div class="main">
      <header class="topbar">
        <button
          ref="navToggle"
          class="topbar__menu"
          type="button"
          aria-label="打开导航"
          aria-controls="workspace-sidebar"
          :aria-expanded="ui.mobileNavOpen"
          @click="openMobileNav"
        >
          <AppIcon name="menu" :size="19" />
        </button>

        <nav class="crumbs" aria-label="面包屑">
          <template v-for="(crumb, index) in breadcrumbs" :key="crumb.to">
            <span v-if="index > 0" class="crumbs__sep" aria-hidden="true">
              <AppIcon name="chevronRight" :size="12" />
            </span>
            <RouterLink v-if="index < breadcrumbs.length - 1" :to="crumb.to" class="crumbs__link">{{ crumb.label }}</RouterLink>
            <span v-else class="crumbs__current" aria-current="page">{{ crumb.label }}</span>
          </template>
        </nav>

        <div class="topbar__right">
          <button
            type="button"
            class="motion-toggle"
            :class="{ 'is-on': ui.reducedMotion }"
            :aria-pressed="ui.reducedMotion"
            :title="ui.reducedMotion ? '已减少动态效果（系统偏好仍会生效）' : '减少动态效果'"
            @click="ui.setReducedMotion(!ui.reducedMotion)"
          >
            <AppIcon name="activity" :size="15" />
            <span class="motion-toggle__text">{{ ui.reducedMotion ? "减少动效" : "动效开启" }}</span>
          </button>
          <button type="button" class="cmd-trigger" @click="palette?.open()">
            <AppIcon name="search" :size="15" />
            <span class="cmd-trigger__text">搜索</span>
            <span class="kbd cmd-trigger__kbd">{{ shortcutLabel }}</span>
            <span class="visually-hidden">页面并跳转</span>
          </button>
          <span class="env-chip" title="后端目标库为 wxxm_test；生产部署需切换配置">
            <span class="dot" aria-hidden="true" />
            工作台
          </span>
          <span class="topbar__user">{{ auth.displayName }}</span>
        </div>
      </header>

      <main id="main-content" class="content" tabindex="-1">
        <RouterView v-slot="{ Component }">
          <Transition name="page" mode="out-in">
            <component :is="Component" :key="route.path" />
          </Transition>
        </RouterView>
      </main>
    </div>

    <CommandPalette ref="palette" />
  </div>
</template>

<style scoped>
.shell { min-height: 100vh; background: var(--color-bg); }

/* ------------------------------- 侧边栏 ---------------------------------- */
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
/* 顶部一层极淡的玉色光，让纯黑不至于“死” */
.sidebar::before {
  content: "";
  position: absolute;
  inset: 0 0 auto 0;
  height: 220px;
  background: radial-gradient(120% 100% at 20% 0%, rgba(47, 208, 178, 0.14), transparent 70%);
  pointer-events: none;
}
.shell--collapsed .sidebar { width: var(--layout-sidebar-collapsed); }

.brand {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  height: 68px;
  padding: 0 var(--space-4) 0 18px;
  border-bottom: 1px solid var(--sidebar-border);
  flex: 0 0 auto;
}
.brand__mark { display: inline-flex; flex: 0 0 auto; filter: drop-shadow(0 0 12px rgba(47, 208, 178, 0.25)); }
.brand__text { display: flex; flex-direction: column; line-height: 1.2; min-width: 0; }
.brand__text strong {
  font-size: var(--text-md);
  font-weight: var(--weight-semibold);
  color: var(--sidebar-text-strong);
  letter-spacing: 0.02em;
}
.brand__text small {
  margin-top: 3px;
  font-size: 9px;
  color: var(--sidebar-text-muted);
  letter-spacing: 0.09em;
  white-space: nowrap;
}
.brand__collapse {
  margin-left: auto;
  display: inline-flex;
  padding: 5px;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--sidebar-text-muted);
  transition: background-color var(--duration-fast) var(--ease-standard), color var(--duration-fast) var(--ease-standard);
}
.brand__collapse:hover { background: var(--sidebar-bg-hover); color: var(--sidebar-text-strong); }

.nav { position: relative; flex: 1; overflow-y: auto; padding: var(--space-4) 12px var(--space-5); }
.nav__group + .nav__group { margin-top: var(--space-5); }
.nav__group-title {
  padding: 0 10px 6px;
  color: var(--sidebar-text-muted);
  font-size: 10px;
  font-weight: var(--weight-semibold);
  letter-spacing: 0.16em;
}
.nav__link {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 36px;
  margin-bottom: 2px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  color: var(--sidebar-text);
  font-size: var(--text-sm);
  text-decoration: none;
  transition: background-color var(--duration-fast) var(--ease-standard),
    color var(--duration-fast) var(--ease-standard);
}
.nav__link:hover { background: var(--sidebar-bg-hover); color: var(--color-white); text-decoration: none; }
.nav__icon { display: inline-flex; color: var(--sidebar-text-muted); transition: color var(--duration-fast) var(--ease-standard); }
.nav__link:hover .nav__icon { color: var(--sidebar-accent); }
.nav__label { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.nav__badge {
  margin-left: auto;
  padding: 1px 5px;
  border: 1px solid var(--sidebar-border);
  border-radius: var(--radius-pill);
  color: var(--sidebar-text-muted);
  font-size: 9px;
}
.nav__active-dot {
  position: absolute;
  right: 9px;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--sidebar-accent);
  opacity: 0;
  box-shadow: 0 0 8px var(--sidebar-accent);
  transition: opacity var(--duration-fast) var(--ease-standard);
}
.nav__link--active {
  background: linear-gradient(90deg, rgba(47, 208, 178, 0.16), rgba(47, 208, 178, 0.04));
  color: var(--color-white);
  box-shadow: inset 0 0 0 1px rgba(47, 208, 178, 0.16);
}
.nav__link--active .nav__icon { color: var(--sidebar-accent); }
.nav__link--active .nav__active-dot { opacity: 1; }
.nav__link--active::before {
  content: "";
  position: absolute;
  left: -12px;
  top: 9px;
  bottom: 9px;
  width: 2px;
  border-radius: 0 2px 2px 0;
  background: var(--sidebar-accent);
}

.sidebar__footer { flex: 0 0 auto; padding: 12px; border-top: 1px solid var(--sidebar-border); }
.user-card { display: flex; align-items: center; gap: 10px; padding: 6px; border-radius: var(--radius-sm); }
.user-card:hover { background: var(--sidebar-bg-hover); }
.user-card__avatar {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px; height: 30px;
  border-radius: 50%;
  background: rgba(47, 208, 178, 0.14);
  border: 1px solid rgba(47, 208, 178, 0.3);
  color: var(--jade-300);
  font-size: var(--text-xs);
  font-weight: var(--weight-semibold);
  flex: 0 0 auto;
}
.user-card__status {
  position: absolute;
  right: -1px;
  bottom: -1px;
  width: 8px; height: 8px;
  border-radius: 50%;
  background: var(--jade-400);
  border: 2px solid var(--sidebar-bg);
}
.user-card__text { display: flex; flex-direction: column; min-width: 0; line-height: 1.3; }
.user-card__text strong {
  font-size: var(--text-sm);
  font-weight: var(--weight-medium);
  color: var(--sidebar-user-text);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.user-card__text small {
  color: var(--sidebar-text-muted);
  font-size: 10px;
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.user-card__logout {
  margin-left: auto;
  border: none;
  background: transparent;
  color: var(--sidebar-text-muted);
  padding: 5px;
  border-radius: var(--radius-xs);
}
.user-card__logout:hover { background: rgba(255, 255, 255, 0.08); color: var(--color-white); }
.sidebar__build {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  padding-left: 6px;
  color: var(--sidebar-text-muted);
  font-size: 9.5px;
  letter-spacing: 0.04em;
}
.sidebar__build .dot { width: 4px; height: 4px; color: var(--jade-400); }

.shell--collapsed .brand { flex-direction: column; justify-content: center; gap: 4px; padding: 0; height: 76px; }
.shell--collapsed .brand__text,
.shell--collapsed .nav__group-title,
.shell--collapsed .nav__label,
.shell--collapsed .nav__badge,
.shell--collapsed .nav__active-dot,
.shell--collapsed .user-card__text,
.shell--collapsed .user-card__logout,
.shell--collapsed .sidebar__build { display: none; }
.shell--collapsed .brand__collapse { margin-left: 0; }
.shell--collapsed .nav { padding: 12px 10px; }
.shell--collapsed .nav__link { justify-content: center; padding: 0; }
.shell--collapsed .nav__link--active::before { left: -10px; }
.shell--collapsed .sidebar__footer { padding: 12px 8px; }
.shell--collapsed .user-card { justify-content: center; padding: 4px; }

/* ------------------------------- 主区域 ---------------------------------- */
.main {
  margin-left: var(--layout-sidebar);
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  transition: margin-left var(--duration-base) var(--ease-standard);
}
.shell--collapsed .main { margin-left: var(--layout-sidebar-collapsed); }

.topbar {
  position: sticky;
  top: 0;
  z-index: var(--z-header);
  display: flex;
  align-items: center;
  gap: var(--space-4);
  height: var(--layout-topbar);
  padding: 0 var(--layout-gutter);
  background: rgba(255, 255, 255, 0.82);
  backdrop-filter: blur(14px) saturate(1.4);
  border-bottom: 1px solid var(--color-border-subtle);
}
.topbar__menu {
  display: none;
  border: none;
  background: transparent;
  color: var(--color-text-secondary);
  padding: 6px;
  border-radius: var(--radius-xs);
}
.topbar__menu:hover { background: var(--color-surface-sunken); }

.crumbs { display: flex; align-items: center; gap: 6px; font-size: var(--text-xs); min-width: 0; overflow: hidden; }
.crumbs__link { color: var(--color-text-tertiary); }
.crumbs__link:hover { color: var(--color-primary); text-decoration: none; }
.crumbs__sep { display: inline-flex; color: var(--color-border-strong); }
.crumbs__current {
  color: var(--color-text);
  font-weight: var(--weight-medium);
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}

.topbar__right { margin-left: auto; display: flex; align-items: center; gap: 10px; }
.motion-toggle {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 10px;
  border: var(--border-default);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  transition: border-color var(--duration-fast) var(--ease-standard), color var(--duration-fast) var(--ease-standard), background-color var(--duration-fast) var(--ease-standard);
}
.motion-toggle:hover { border-color: var(--color-border-strong); color: var(--color-text-secondary); }
.motion-toggle.is-on {
  border-color: var(--color-primary-soft-border);
  background: var(--color-primary-soft);
  color: var(--color-primary);
}
.cmd-trigger {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 8px 0 10px;
  border: var(--border-default);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  transition: border-color var(--duration-fast) var(--ease-standard), box-shadow var(--duration-fast) var(--ease-standard);
}
.cmd-trigger:hover { border-color: var(--color-border-strong); box-shadow: var(--shadow-xs); color: var(--color-text-secondary); }
.cmd-trigger__kbd { margin-left: 2px; }
.env-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 24px;
  padding: 0 9px;
  border: 1px solid var(--color-success-border);
  border-radius: var(--radius-pill);
  background: var(--color-success-soft);
  color: var(--color-success);
  font-size: 10px;
  letter-spacing: 0.02em;
}
.topbar__user { color: var(--color-text-tertiary); font-size: var(--text-xs); }

.content { flex: 1; outline: none; }
.nav-backdrop {
  position: fixed;
  inset: 0;
  z-index: calc(var(--z-header) - 1);
  background: var(--overlay-backdrop);
  backdrop-filter: blur(2px);
}

@media (max-width: 1024px) {
  .sidebar { visibility: hidden; transform: translateX(-100%); width: var(--layout-sidebar); }
  .sidebar--open { visibility: visible; transform: translateX(0); box-shadow: var(--shadow-xl); }
  .sidebar--open .nav__link { visibility: visible; }
  .shell--collapsed .sidebar { width: var(--layout-sidebar); }
  .main, .shell--collapsed .main { margin-left: 0; }
  .topbar__menu { display: inline-flex; }
  .topbar { padding: 0 var(--space-4); }
  .shell--collapsed .brand { flex-direction: row; justify-content: flex-start; padding: 0 18px; height: 68px; }
  .shell--collapsed .brand__text { display: flex; }
  .shell--collapsed .brand__collapse { display: inline-flex; margin-left: auto; }
  .shell--collapsed .nav__group-title { display: block; }
  .shell--collapsed .nav__label { display: inline; }
  .shell--collapsed .nav__badge { display: inline-flex; }
  .shell--collapsed .nav__active-dot { display: block; }
  .shell--collapsed .user-card__text { display: flex; }
  .shell--collapsed .user-card__logout { display: inline-flex; }
  .shell--collapsed .sidebar__build { display: flex; }
  .shell--collapsed .nav__link { justify-content: flex-start; padding: 0 10px; }
}

@media (max-width: 720px) {
  .topbar__user, .cmd-trigger__text, .cmd-trigger__kbd, .motion-toggle__text { display: none; }
  .cmd-trigger { width: 32px; padding: 0; justify-content: center; }
  .motion-toggle { width: 32px; padding: 0; justify-content: center; }
}
</style>
