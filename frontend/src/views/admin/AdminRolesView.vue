<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { adminApi, type AdminPermissionGroup, type AdminRoleView } from "@/api/admin";
import { errorMessage } from "@/api/errors";
import ErrorState from "@/components/ui/ErrorState.vue";
import LoadingState from "@/components/ui/LoadingState.vue";
import PageHeader from "@/components/ui/PageHeader.vue";
import StatusBadge from "@/components/ui/StatusBadge.vue";

/**
 * 角色与权限（`P6` / 4.2、4.3）。
 *
 * <p>本轮是**只读矩阵**：授权改动需要先解决"令牌内权限最长 30 分钟不变"的生效问题，
 * 那是一次认证架构改动。页面如实标注这一点，不提供"点了没用的编辑按钮"。
 */
const roles = ref<AdminRoleView[]>([]);
const groups = ref<AdminPermissionGroup[]>([]);
const loading = ref(false);
const error = ref<string | null>(null);

const matrix = computed(() =>
  groups.value.map((group) => ({
    module: group.module,
    items: group.items.map((item) => ({
      code: item.code,
      name: item.name,
      granted: Object.fromEntries(roles.value.map((role) => [role.code, role.permissions.includes(item.code)]))
    }))
  }))
);

const totalPerms = computed(() => groups.value.reduce((sum, group) => sum + group.items.length, 0));

async function load() {
  loading.value = true;
  error.value = null;
  try {
    const [roleList, catalog] = await Promise.all([adminApi.roles(), adminApi.permissions()]);
    roles.value = roleList;
    groups.value = catalog;
  } catch (ex) {
    error.value = errorMessage(ex);
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="admin-roles">
    <PageHeader
      title="角色与权限"
      eyebrow="系统管理"
      description="七个岗位的权限矩阵（只读）。权限码决定后端接口是否放行；菜单只是入口，隐藏菜单不等于安全。"
    />

    <ErrorState v-if="error" :message="error" @retry="load" />
    <LoadingState v-else-if="loading" variant="table" :rows="6" />

    <template v-else>
      <div class="summary">
        <article v-for="role in roles" :key="role.code" class="summary__card">
          <header>
            <h2>{{ role.name }}</h2>
            <StatusBadge :label="role.code" tone="neutral" :dot="false" />
          </header>
          <p class="summary__meta">{{ role.staffCount }} 名在用员工 · {{ role.permCount }} 项权限</p>
          <p class="summary__menus">
            <span v-for="menu in role.menus" :key="menu" class="chip">{{ menu }}</span>
            <span v-if="role.menus.length === 0" class="muted">无页面入口</span>
          </p>
        </article>
      </div>

      <section class="matrix">
        <header class="matrix__head">
          <h2>权限矩阵</h2>
          <p>共 {{ totalPerms }} 个权限码 / {{ roles.length }} 个角色。勾选 = 该角色持有该权限码，后端按此放行。</p>
        </header>
        <div class="matrix__scroll" role="region" aria-label="权限矩阵（可横向滚动）" tabindex="0">
          <table>
            <caption class="visually-hidden">角色 × 权限码矩阵</caption>
            <thead>
              <tr>
                <th scope="col" class="matrix__perm">权限码</th>
                <th v-for="role in roles" :key="role.code" scope="col">{{ role.code }}</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="group in matrix" :key="group.module">
                <tr class="matrix__group">
                  <th scope="rowgroup" :colspan="roles.length + 1">{{ group.module }}</th>
                </tr>
                <tr v-for="item in group.items" :key="item.code">
                  <th scope="row" class="matrix__perm">
                    <span class="mono">{{ item.code }}</span>
                    <em>{{ item.name }}</em>
                  </th>
                  <td v-for="role in roles" :key="role.code" :class="{ yes: item.granted[role.code] }">
                    <span v-if="item.granted[role.code]" aria-label="已授权">✓</span>
                    <span v-else class="no" aria-label="未授权">—</span>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>
        <p class="matrix__note">
          授权改动（在线编辑角色权限）本轮未开放：JWT 内的权限码最长 30 分钟才刷新，改了授权却看不出效果会造成"以为收权了"的错觉。
          角色**分配**请到「员工账户」页操作（有独立守卫与审计）。
        </p>
      </section>
    </template>
  </section>
</template>

<style scoped>
.admin-roles {
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}
.summary {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: var(--space-4);
}
.summary__card {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  padding: var(--space-4) var(--space-5);
  box-shadow: var(--shadow-xs);
}
.summary__card header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}
.summary__card h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.summary__meta {
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.summary__menus {
  margin-top: var(--space-3);
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1);
}
.chip {
  padding: 1px var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-muted, #f3f4f6);
  color: var(--color-text-tertiary);
  font-size: 11px;
}
.matrix {
  border: var(--border-default);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  box-shadow: var(--shadow-xs);
  overflow: hidden;
}
.matrix__head {
  padding: var(--space-4) var(--space-6);
  border-bottom: var(--border-default);
}
.matrix__head h2 {
  font-size: var(--text-base);
  font-weight: var(--weight-semibold);
}
.matrix__head p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--text-xs);
}
.matrix__scroll {
  overflow: auto;
  max-height: 620px;
}
table {
  width: 100%;
  border-collapse: collapse;
  min-width: 760px;
  font-size: var(--text-sm);
}
th,
td {
  padding: var(--space-2) var(--space-3);
  border-bottom: 1px solid var(--color-border-subtle, #eef0f3);
  text-align: left;
}
thead th {
  position: sticky;
  top: 0;
  background: var(--color-surface);
  z-index: 1;
  font-size: var(--text-xs);
  color: var(--color-text-secondary);
}
.matrix__perm {
  width: 320px;
}
.matrix__perm em {
  display: block;
  color: var(--color-text-tertiary);
  font-style: normal;
  font-size: 11px;
}
.matrix__group th {
  background: var(--color-surface-muted, #f7f8fa);
  font-size: var(--text-xs);
  letter-spacing: 0.04em;
  color: var(--color-text-secondary);
}
td {
  text-align: center;
  color: var(--color-text-tertiary);
}
td.yes {
  color: var(--color-success, #1a7f37);
  font-weight: var(--weight-semibold);
}
.no {
  opacity: 0.4;
}
.matrix__note {
  padding: var(--space-3) var(--space-6) var(--space-4);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
  border-top: var(--border-default);
}
</style>
