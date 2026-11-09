<script setup lang="ts">
/**
 * 命令面板（Ctrl/⌘ + K）。
 *
 * <p>为什么需要它：侧边栏能放下的入口有限，而系统有 14 个页面；
 * 命令面板让熟练用户不必回到侧边栏。它只做"跳转 + 少量快捷动作"，
 * 不复制业务操作（避免与页面内权限校验形成两个入口）。
 *
 * <p>可访问性：role="dialog" + aria-modal；列表用 listbox/option；
 * ↑↓ 选择、Enter 打开、Esc 关闭；关闭后焦点回到触发前元素。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { navItems } from "@/router/routes";
import { useAuthStore } from "@/stores/auth";
import AppIcon from "@/components/ui/AppIcon.vue";

const router = useRouter();
const auth = useAuthStore();

const open = ref(false);
const query = ref("");
const active = ref(0);
const inputRef = ref<HTMLInputElement | null>(null);
let previousFocus: HTMLElement | null = null;

interface PaletteItem {
  id: string;
  label: string;
  hint: string;
  icon: string;
  path: string;
  group: string;
}

const items = computed<PaletteItem[]>(() => {
  const pages = navItems
    .filter((item) => auth.hasAnyPerm(item.perms))
    .map((item) => ({
      id: `nav-${item.name}`,
      label: item.title,
      hint: item.group,
      icon: item.icon,
      path: item.path,
      group: "页面"
    }));
  const shortcuts: PaletteItem[] = [
    { id: "go-dashboard", label: "运营总览", hint: "回到首页", icon: "dashboard", path: "/", group: "快捷" },
    { id: "go-orders", label: "维修工单", hint: "查看全部工单", icon: "orders", path: "/orders", group: "快捷" }
  ].filter((item) => auth.hasAnyPerm(item.id === "go-dashboard" ? ["order:read"] : ["order:read"]));

  const all = [...shortcuts, ...pages];
  const seen = new Set<string>();
  return all.filter((item) => {
    if (seen.has(item.path)) {
      return false;
    }
    seen.add(item.path);
    return true;
  });
});

const filtered = computed(() => {
  const keyword = query.value.trim().toLowerCase();
  if (!keyword) {
    return items.value.slice(0, 9);
  }
  return items.value
    .filter((item) => `${item.label} ${item.hint} ${item.group}`.toLowerCase().includes(keyword))
    .slice(0, 9);
});

watch(filtered, () => {
  active.value = 0;
});

function openPalette(): void {
  if (open.value) {
    return;
  }
  previousFocus = document.activeElement as HTMLElement | null;
  open.value = true;
  query.value = "";
  active.value = 0;
  void nextTick(() => inputRef.value?.focus());
}

function closePalette(): void {
  open.value = false;
  previousFocus?.focus?.();
}

async function choose(item: PaletteItem | undefined): Promise<void> {
  if (!item) {
    return;
  }
  closePalette();
  await router.push(item.path);
}

function onKeydown(event: KeyboardEvent): void {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
    event.preventDefault();
    openPalette();
    return;
  }
  if (!open.value) {
    return;
  }
  if (event.key === "Escape") {
    event.preventDefault();
    closePalette();
    return;
  }
  if (event.key === "ArrowDown") {
    event.preventDefault();
    active.value = Math.min(active.value + 1, filtered.value.length - 1);
    return;
  }
  if (event.key === "ArrowUp") {
    event.preventDefault();
    active.value = Math.max(active.value - 1, 0);
    return;
  }
  if (event.key === "Enter") {
    event.preventDefault();
    void choose(filtered.value[active.value]);
  }
}

onMounted(() => {
  window.addEventListener("keydown", onKeydown);
});
onBeforeUnmount(() => {
  window.removeEventListener("keydown", onKeydown);
});

defineExpose({ open: openPalette, close: closePalette });
</script>

<template>
  <Teleport to="body">
    <Transition name="palette">
      <div v-if="open" class="palette" role="presentation" @mousedown.self="closePalette">
        <section
          class="palette__panel"
          role="dialog"
          aria-modal="true"
          aria-label="命令面板"
          @keydown.stop="onKeydown"
        >
          <header class="palette__search">
            <AppIcon name="search" :size="17" />
            <input
              ref="inputRef"
              v-model="query"
              type="text"
              class="palette__input"
              placeholder="搜索页面、模块或操作…"
              aria-label="搜索页面"
              autocomplete="off"
              spellcheck="false"
            />
            <span class="kbd">Esc</span>
          </header>

          <div class="palette__body">
            <p class="palette__group-title">{{ query ? "匹配结果" : "可前往" }}</p>
            <ul class="palette__list" role="listbox" aria-label="命令列表">
              <li
                v-for="(item, index) in filtered"
                :key="item.id"
                role="option"
                :aria-selected="index === active"
                class="palette__item"
                :class="{ 'is-active': index === active }"
                @mouseenter="active = index"
                @click="choose(item)"
              >
                <span class="palette__icon"><AppIcon :name="item.icon" :size="16" /></span>
                <span class="palette__label">{{ item.label }}</span>
                <span class="palette__hint">{{ item.hint }}</span>
                <AppIcon v-if="index === active" name="arrowRight" :size="14" class="palette__go" />
              </li>
            </ul>
            <p v-if="filtered.length === 0" class="palette__empty">没有匹配的页面。试试“工单”“设备”“知识库”。</p>
          </div>

          <footer class="palette__foot">
            <span><span class="kbd">↑</span><span class="kbd">↓</span> 选择</span>
            <span><span class="kbd">↵</span> 打开</span>
            <span class="palette__brand">WXXM · 维修台</span>
          </footer>
        </section>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.palette {
  position: fixed;
  inset: 0;
  z-index: var(--z-palette);
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding: min(14vh, 140px) var(--space-5) var(--space-5);
  background: rgba(5, 12, 13, 0.42);
  backdrop-filter: blur(6px) saturate(1.1);
}
.palette__panel {
  width: min(620px, 100%);
  background: var(--color-surface);
  border: var(--border-default);
  border-radius: var(--radius-xl);
  box-shadow: var(--shadow-xl), 0 0 0 1px rgba(255, 255, 255, 0.6) inset;
  overflow: hidden;
}
.palette__search {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-4) var(--space-5);
  border-bottom: var(--border-default);
  color: var(--color-text-tertiary);
  background: var(--color-surface-inset);
}
.palette__input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--color-text);
  font-size: var(--text-md);
}
.palette__input::placeholder { color: var(--color-text-disabled); }
.palette__body { padding: var(--space-3); max-height: min(52vh, 420px); overflow-y: auto; }
.palette__group-title {
  padding: var(--space-2) var(--space-3);
  color: var(--color-text-tertiary);
  font-size: var(--text-micro);
  font-weight: var(--weight-semibold);
  letter-spacing: var(--tracking-caps);
  text-transform: uppercase;
}
.palette__list { display: flex; flex-direction: column; gap: 2px; }
.palette__item {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: 9px var(--space-3);
  border-radius: var(--radius-sm);
  cursor: pointer;
  color: var(--color-text-secondary);
  transition: background-color var(--duration-fast) var(--ease-standard),
    color var(--duration-fast) var(--ease-standard);
}
.palette__item.is-active { background: var(--color-primary-soft); color: var(--color-text); }
.palette__icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-sm);
  background: var(--color-surface-sunken);
  color: var(--color-text-secondary);
  flex: 0 0 auto;
}
.palette__item.is-active .palette__icon { background: var(--color-surface); color: var(--color-primary); }
.palette__label { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.palette__hint { margin-left: auto; color: var(--color-text-tertiary); font-size: var(--text-xs); }
.palette__go { color: var(--color-primary); }
.palette__empty { padding: var(--space-5); color: var(--color-text-tertiary); font-size: var(--text-sm); text-align: center; }
.palette__foot {
  display: flex;
  align-items: center;
  gap: var(--space-4);
  padding: 10px var(--space-5);
  border-top: var(--border-default);
  background: var(--color-surface-inset);
  color: var(--color-text-tertiary);
  font-size: var(--text-xs);
}
.palette__foot .kbd { margin-right: 3px; }
.palette__brand { margin-left: auto; letter-spacing: 0.08em; font-size: 10px; }

.palette-enter-active { transition: opacity var(--duration-base) var(--ease-standard); }
.palette-leave-active { transition: opacity var(--duration-fast) var(--ease-exit); }
.palette-enter-from, .palette-leave-to { opacity: 0; }
.palette-enter-active .palette__panel { animation: palette-in var(--duration-slow) var(--ease-entrance); }
@keyframes palette-in {
  from { opacity: 0; transform: translateY(-10px) scale(0.985); }
  to { opacity: 1; transform: none; }
}
@media (max-width: 640px) {
  .palette { padding-top: 10vh; }
  .palette__foot span:not(.palette__brand) { display: none; }
}
</style>
