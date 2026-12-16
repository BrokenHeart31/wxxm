<script setup lang="ts">
import { getAssetNoticeName } from "../three/assetRelease";
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from "vue";
import { deviceAssetCredits, PART_INDEX } from "@/three/catalog3d";
import type { DeviceScene } from "@/three/DeviceScene";
import type { DeviceKind } from "@/three/types";

/**
 * 设备模型实验台（Round-3 Phase 7）。
 *
 * <p>**为什么单独做一个页面**：模型质量要能脱离工单业务被单独审视——如果只在工单详情里看，
 * 会分不清"模型不像"和"数据不对"。这里只做一件事：把三种形态的装配体摆出来，
 * 能转、能缩放、能拆、能按部件高亮，并显示部件数与多边形数（质量是量出来的，不是看出来的）。
 *
 * <p>**只用开发期路由**：`routes.ts` 里用 `import.meta.env.DEV` 注册，生产构建不会打进包。
 * 它不读后端、不需要登录，因此不会成为新的越权面。
 */
const host = ref<HTMLElement | null>(null);
const scene = shallowRef<DeviceScene | null>(null);

const kind = ref<DeviceKind>("TABLET");
const explode = ref(0);
const selected = ref<string | null>(null);
const inspectionHidden = new Set<string>();
const assetNotice = `${import.meta.env.BASE_URL}assets/repair-models/${getAssetNoticeName()}`;
const error = ref<string | null>(null);
const source = ref<"asset" | null>(null);
const stats = ref<{ meshes: number; triangles: number; parts: number }>({ meshes: 0, triangles: 0, parts: 0 });

const KINDS: { value: DeviceKind; label: string }[] = [
  { value: "TABLET", label: "平板" },
  { value: "PHONE", label: "手机" },
  { value: "LAPTOP", label: "笔记本" }
];

const parts = computed(() => PART_INDEX[kind.value]);
const assetStatus = computed(() => source.value === "asset" ? "通用结构示意 · GLB 装配体" : error.value ? "部件清单" : "正在加载装配体");

function countGeometry(): void {
  const current = scene.value;
  if (!current) return;
  const measured = current.getMeshStats();
  stats.value = { meshes: measured.meshes, triangles: measured.triangles, parts: parts.value.length };
}

async function mountScene(): Promise<void> {
  if (!host.value) return;
  try {
    const { DeviceScene } = await import("@/three/DeviceScene");
    if (!host.value) return;
    scene.value = new DeviceScene(host.value, kind.value, false, {
      onSelect: (id: string | null) => {
        selected.value = id;
      },
      onReady: (modelSource) => {
        source.value = modelSource;
        queueMicrotask(countGeometry);
      },
      onError: (message) => {
        error.value = message || null;
      },
    });
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : "WebGL 初始化失败";
  }
}

function switchKind(next: DeviceKind): void {
  if (kind.value === next) return;
  inspectionHidden.clear();
  kind.value = next;
  selected.value = null;
  source.value = null;
  error.value = null;
  stats.value = { meshes: 0, triangles: 0, parts: 0 };
  explode.value = 0;
  scene.value?.setKind(next);
}

function onExplode(value: number): void {
  restoreInspection();
  explode.value = value;
  scene.value?.setExplode(value, false);
}

function restoreInspection(): void {
  for (const id of inspectionHidden) scene.value?.setPartVisible(id, true);
  inspectionHidden.clear();
}

function pick(partId: string): void {
  restoreInspection();
  selected.value = partId;
  if (source.value === "asset" && explode.value === 0 && parts.value.find((part) => part.id === partId)?.stage !== 1) {
    explode.value = 1;
    scene.value?.setExplode(1, false, false);
  }
  scene.value?.select(partId);
  // The CutiePi-derived board has its populated side toward the rear. Temporarily
  // show it alone and frame that side instead of focusing through the display.
  if (source.value === "asset" && kind.value === "TABLET" && partId === "mainboard") {
    for (const part of parts.value) {
      if (part.id === partId) continue;
      inspectionHidden.add(part.id);
      scene.value?.setPartVisible(part.id, false);
    }
    scene.value?.resetView("back");
    return;
  }
  scene.value?.focus(partId);
}

function reset(): void {
  restoreInspection();
  explode.value = 0;
  selected.value = null;
  scene.value?.select(null);
  scene.value?.setExplode(0, false, false);
  scene.value?.resetView();
}

onMounted(() => {
  void mountScene();
});

onBeforeUnmount(() => {
  scene.value?.dispose();
  scene.value = null;
});
</script>

<template>
  <div class="lab">
    <header class="lab__head">
      <div>
        <p class="lab__eyebrow">Round-3 · 设备模型实验台</p>
        <h1 class="lab__title">装配体自检</h1>
        <p class="lab__note" :data-asset-source="source === 'asset' ? 'glb' : 'parts'">{{ assetStatus }}</p>
        <p v-if="source === 'asset'" class="lab__note">
          改编自
          <template v-for="asset of deviceAssetCredits[kind].sources" :key="asset.url">
            <a :href="asset.url" target="_blank" rel="noopener">{{ asset.label }}</a> ·
          </template>
          <a :href="deviceAssetCredits[kind].license.url" target="_blank" rel="noopener">{{ deviceAssetCredits[kind].license.label }}</a>
          · <a :href="assetNotice" target="_blank" rel="noopener">KiCad 元器件与资产许可</a>
        </p>
      </div>
      <div class="lab__stats">
        <span>部件 <strong>{{ stats.parts }}</strong></span>
        <span>网格 <strong>{{ stats.meshes }}</strong></span>
        <span>三角面 <strong>{{ stats.triangles.toLocaleString() }}</strong></span>
      </div>
    </header>

    <div class="lab__body">
      <div class="lab__stage">
        <div ref="host" class="lab__canvas" />
        <p v-if="error" class="lab__error" role="alert">{{ error }}</p>
        <div class="lab__hud">
          <div class="segmented">
            <button
              v-for="item in KINDS"
              :key="item.value"
              type="button"
              class="segmented__item"
              :class="{ 'is-active': kind === item.value }"
              :aria-pressed="kind === item.value"
              @click="switchKind(item.value)"
            >
{{ item.label }}
</button>
          </div>
          <label class="lab__slider">
            拆解
            <input type="range" min="0" max="1" step="0.01" :value="explode" @input="onExplode(Number(($event.target as HTMLInputElement).value))" />
            <span class="mono">{{ Math.round(explode * 100) }}%</span>
          </label>
          <div class="segmented" aria-label="相机预设">
            <button class="segmented__item" type="button" @click="scene?.resetView('front')">正面</button>
            <button class="segmented__item" type="button" @click="scene?.resetView('side')">侧面</button>
            <button class="segmented__item" type="button" @click="scene?.resetView('back')">背面</button>
            <button class="segmented__item" type="button" @click="reset">复位</button>
          </div>
        </div>
      </div>

      <aside class="lab__parts">
        <h2>部件树</h2>
        <ul>
          <li v-for="part in parts" :key="part.id">
            <button type="button" :class="{ 'is-on': selected === part.id }" :aria-pressed="selected === part.id" @click="pick(part.id)">
              <span class="lab__part-name">{{ part.name }}</span>
              <span class="lab__part-stage">阶段 {{ part.stage }}</span>
            </button>
          </li>
        </ul>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.lab { display: flex; flex-direction: column; min-height: 100vh; background: var(--color-bg); }
.lab__head { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--space-6); flex-wrap: wrap; padding: var(--space-5) var(--space-6); border-bottom: 1px solid var(--color-border-subtle); }
.lab__eyebrow { margin: 0; color: var(--color-text-tertiary); font-size: var(--text-xs); letter-spacing: 0.08em; text-transform: uppercase; }
.lab__title { margin: 2px 0 0; font-size: var(--text-2xl); }
.lab__note { margin: var(--space-2) 0 0; color: var(--color-text-secondary); font-size: var(--text-sm); }
.lab__stats { display: flex; gap: var(--space-5); color: var(--color-text-tertiary); font-size: var(--text-xs); }
.lab__stats strong { color: var(--color-text); font-size: var(--text-md); }
.lab__body { flex: 1; display: grid; grid-template-columns: minmax(0, 1fr) 260px; gap: var(--space-4); padding: var(--space-4) var(--space-6) var(--space-6); min-height: 0; }
.lab__stage { position: relative; display: flex; flex-direction: column; min-height: 560px; border: var(--border-default); border-radius: var(--radius-lg); background: var(--device-stage-backdrop); overflow: hidden; }
.lab__canvas { position: relative; flex: 1; min-height: 380px; }
.lab__canvas :deep(canvas) { position: absolute; inset: 0; display: block; width: 100%; height: 100%; }
.lab__error { position: absolute; inset: auto 16px 16px 16px; margin: 0; padding: 10px 12px; border-radius: 8px; background: rgba(204, 66, 52, 0.9); color: #fff; font-size: var(--text-xs); }
.lab__hud { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); flex-wrap: wrap; padding: var(--space-3); }
.segmented { display: inline-flex; padding: 3px; border-radius: var(--radius-pill); background: rgba(255, 255, 255, 0.12); backdrop-filter: blur(6px); }
.segmented__item { border: none; background: transparent; color: rgba(255, 255, 255, 0.72); padding: 5px 14px; border-radius: var(--radius-pill); font-size: var(--text-xs); cursor: pointer; }
.segmented__item.is-active { background: #fff; color: #101617; }
.lab__slider { display: inline-flex; align-items: center; gap: var(--space-2); padding: 6px 12px; border-radius: var(--radius-pill); background: rgba(255, 255, 255, 0.12); color: rgba(255, 255, 255, 0.8); font-size: var(--text-xs); backdrop-filter: blur(6px); }
.lab__slider input { width: 140px; }
.lab__parts { border: var(--border-default); border-radius: var(--radius-lg); background: var(--color-surface); padding: var(--space-4); overflow: auto; }
.lab__parts h2 { margin: 0 0 var(--space-3); font-size: var(--text-sm); color: var(--color-text-secondary); }
.lab__parts ul { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 2px; }
.lab__parts button { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); width: 100%; padding: 7px 9px; border: none; border-radius: var(--radius-sm); background: transparent; cursor: pointer; text-align: left; }
.lab__parts button:hover { background: var(--color-surface-sunken); }
.lab__parts button.is-on { background: var(--color-primary-soft); color: var(--color-primary); }
.lab__part-name { font-size: var(--text-xs); }
.lab__part-stage { color: var(--color-text-tertiary); font-size: 10px; }
@media (max-width: 1100px) {
  .lab__body { grid-template-columns: 1fr; }
  .lab__stage { min-height: 440px; }
}
</style>
