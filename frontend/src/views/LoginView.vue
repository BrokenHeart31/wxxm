<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import { prefersReducedMotion } from "@/motion/gsap";
import type { HeroScene } from "@/three/HeroScene";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import FormField from "@/components/ui/FormField.vue";

const auth = useAuthStore();
const ui = useUiStore();
const router = useRouter();
const route = useRoute();

const username = ref("admin");
const password = ref("");
const showPassword = ref(false);
const error = ref<string | null>(null);
const submitting = ref(false);
const sceneHost = ref<HTMLElement | null>(null);
const introDone = ref(true);
const canReplay = ref(false);
let hero: HeroScene | null = null;
let heroBooting = false;
let introTimer: number | null = null;

const canSubmit = computed(() => username.value.trim().length > 0 && password.value.length > 0 && !submitting.value);

watch(
  () => ui.reducedMotion,
  (reduced) => {
    if (reduced) {
      clearIntroTimer();
      introDone.value = true;
      canReplay.value = true;
    }
    void nextTick(() => void syncHero());
  }
);

/**
 * 被管理员"请出"的原因（`T-P615`）。
 *
 * <p>展示在表单顶部而不是 toast：用户是被动回到登录页的，需要一句稳定的解释，
 * 而不是 3 秒后消失的提示。文本不透露具体改了什么权限（那属于管理侧信息）。
 */
function readAuthNotice(): string | null {
  if (route.query.reason === "auth-version") {
    return "你的账号权限已被管理员调整，请重新登录以获取最新权限。";
  }
  try {
    if (sessionStorage.getItem("wxxm.authNotice") === "auth-version") {
      return "你的账号权限已被管理员调整，请重新登录以获取最新权限。";
    }
  } catch {
    // 存储不可用：不显示提示，不影响登录
  }
  return null;
}

const sessionNotice = ref<string | null>(readAuthNotice());

/**
 * 入场动画：只做"一次"。
 * - 同一会话内再次访问不重播（用户只想登录，不想每次看 5 秒镜头）；
 * - reduced-motion 直接终态；
 * - 任意时刻可点"跳过"立即到位。
 */
function playIntro(): void {
  if (prefersReducedMotion()) {
    introDone.value = true;
    return;
  }
  let seen = false;
  try {
    seen = sessionStorage.getItem("wxxm.loginIntroSeen") === "1";
  } catch {
    seen = false;
  }
  if (seen) {
    introDone.value = true;
    canReplay.value = true;
    return;
  }
  introDone.value = false;
  introTimer = window.setTimeout(() => {
    introDone.value = true;
    canReplay.value = true;
    try {
      sessionStorage.setItem("wxxm.loginIntroSeen", "1");
    } catch {
      // 隐私模式：不记录
    }
  }, 760);
}

function clearIntroTimer(): void {
  if (introTimer !== null) {
    window.clearTimeout(introTimer);
    introTimer = null;
  }
}

function skipIntro(): void {
  clearIntroTimer();
  introDone.value = true;
  canReplay.value = true;
}

function replay(): void {
  clearIntroTimer();
  introDone.value = false;
  introTimer = window.setTimeout(() => {
    introDone.value = true;
  }, 80);
}

/** 3D 主视觉的启动/停止统一走这里：用户开关或 OS 偏好都会生效。 */
async function syncHero(): Promise<void> {
  if (prefersReducedMotion()) {
    hero?.dispose();
    hero = null;
    return;
  }
  if (hero || heroBooting || !sceneHost.value) {
    return;
  }
  heroBooting = true;
  try {
    const { HeroScene: Scene } = await import("@/three/HeroScene");
    if (!sceneHost.value || prefersReducedMotion()) {
      return;
    }
    hero = new Scene(sceneHost.value);
  } catch {
    // WebGL 不可用：深色渐变背景本身仍是完整视觉，不阻断登录
    hero = null;
  } finally {
    heroBooting = false;
  }
}

onMounted(() => {
  playIntro();
  if (prefersReducedMotion()) {
    introDone.value = true;
    return;
  }
  void nextTick(() => void syncHero());
});

onBeforeUnmount(() => {
  clearIntroTimer();
  hero?.dispose();
  hero = null;
});

async function submit(): Promise<void> {
  if (!canSubmit.value) {
    return;
  }
  error.value = null;
  submitting.value = true;
  try {
    await auth.login(username.value.trim(), password.value);
    try {
      sessionStorage.removeItem("wxxm.authNotice");
    } catch {
      // 忽略
    }
    ui.pushToast("success", "登录成功", `欢迎回来，${auth.displayName}`);
    void hero?.playExit();
    const redirect = typeof route.query.redirect === "string" ? route.query.redirect : "/";
    await router.replace(redirect.startsWith("/") ? redirect : "/");
  } catch (ex) {
    error.value = errorMessage(ex);
    password.value = "";
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <div class="login scene--ink" :class="{ 'is-ready': introDone }">
    <div ref="sceneHost" class="login__scene" aria-hidden="true" />
    <div class="login__veil" aria-hidden="true" />
    <div class="login__grain" aria-hidden="true" />
    <div class="login__scan" aria-hidden="true" />

    <header class="login__top intro intro--1">
      <span class="brand">
        <span class="brand__mark" aria-hidden="true">
          <svg width="28" height="28" viewBox="0 0 26 26" fill="none">
            <defs>
              <linearGradient id="login-mark" x1="2" y1="2" x2="24" y2="24" gradientUnits="userSpaceOnUse">
                <stop stop-color="#6FE3CB" />
                <stop offset="1" stop-color="#08806D" />
              </linearGradient>
            </defs>
            <rect x="3.2" y="5" width="12.4" height="9.2" rx="2" stroke="url(#login-mark)" stroke-width="1.6" />
            <rect x="10.4" y="11.8" width="12.4" height="9.2" rx="2" stroke="url(#login-mark)" stroke-width="1.6" fill="#080F10" />
            <path d="M14.6 16.4l1.7 1.7 3-3.2" stroke="#6FE3CB" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
        <span class="brand__text">
          <strong>维修台</strong>
          <small>WXXM · SERVICE OS</small>
        </span>
      </span>
      <div class="login__top-actions">
        <span class="login__edition">售后维修 · 质保追溯 · 审计留痕</span>
        <button
          type="button"
          class="login__motion"
          :class="{ 'is-on': ui.reducedMotion }"
          :aria-pressed="ui.reducedMotion"
          :title="ui.reducedMotion ? '已减少动态效果（系统偏好仍会生效）' : '减少动态效果'"
          @click="ui.setReducedMotion(!ui.reducedMotion)"
        >
          <AppIcon name="activity" :size="13" />
          {{ ui.reducedMotion ? "动效已减少" : "减少动效" }}
        </button>
      </div>
    </header>

    <div class="login__layout">
      <section class="login__story" aria-label="产品介绍">
        <p class="eyebrow login__eyebrow intro intro--2">
          <span class="login__tick" aria-hidden="true" />
          AFTER-SALES INTELLIGENCE PLATFORM
        </p>
        <h1 class="login__headline intro intro--3">
          让每一台设备的<br />
          <span class="login__headline-accent">维修与质保都可追溯</span>
        </h1>
        <p class="login__lead intro intro--4">
          从报修受理、故障诊断、报价确认，到维修、质检、交付与质保追溯——
          工单状态、配件流水和报告快照在同一条审计链上。
        </p>

        <ul class="login__points intro intro--5">
          <li>
            <span class="login__point-icon"><AppIcon name="shield" :size="16" /></span>
            <span><strong>八态状态机</strong><em>正向 / 退回 / 回退 / 召回四类白名单</em></span>
          </li>
          <li>
            <span class="login__point-icon"><AppIcon name="package" :size="16" /></span>
            <span><strong>配件台账</strong><em>预留 · 消耗 · 退回 · 释放，全程可核</em></span>
          </li>
          <li>
            <span class="login__point-icon"><AppIcon name="file" :size="16" /></span>
            <span><strong>报告快照</strong><em>签发即不可变，交付后可回溯</em></span>
          </li>
        </ul>

        <div class="login__flow intro intro--6" aria-label="业务链路">
          <template v-for="(step, index) in ['受理', '诊断', '报价', '维修', '质检', '交付']" :key="step">
            <span class="login__flow-step">
              <em class="mono">0{{ index + 1 }}</em>{{ step }}
            </span>
            <span v-if="index < 5" class="login__flow-line" aria-hidden="true" />
          </template>
        </div>

        <div class="login__device-hint intro intro--6">
          <span class="login__device-dot" aria-hidden="true" />
          <span>3D 设备结构 · 笔记本 / 平板 / 手机</span>
        </div>
      </section>

      <main id="main-content" class="login__panel" aria-labelledby="login-title">
        <div class="login__card intro intro--4">
          <header class="login__header">
            <p class="eyebrow login__eyebrow">WXXM · 维修台</p>
            <h2 id="login-title" class="login__title">登录工作台</h2>
            <p class="login__subtitle">使用内部员工账号。客户侧入口规划在微信小程序。</p>
          </header>

          <div v-if="sessionNotice" class="login__notice" role="status">
            <AppIcon name="shield" :size="16" />
            <span>{{ sessionNotice }}</span>
          </div>

          <div v-if="error" class="login__error" role="alert">
            <AppIcon name="alert" :size="16" />
            <span>{{ error }}</span>
          </div>

          <form class="login__form" novalidate @submit.prevent="submit">
            <FormField label="账号" for-id="login-username" required>
              <input
                id="login-username"
                v-model="username"
                class="input login__input"
                name="username"
                autocomplete="username"
                autofocus
                placeholder="例如 admin"
              />
            </FormField>

            <FormField label="口令" for-id="login-password" required>
              <div class="login__password">
                <input
                  id="login-password"
                  v-model="password"
                  class="input login__input"
                  :type="showPassword ? 'text' : 'password'"
                  name="password"
                  autocomplete="current-password"
                  placeholder="输入本地置备的口令"
                />
                <button
                  type="button"
                  class="login__toggle"
                  :aria-label="showPassword ? '隐藏口令' : '显示口令'"
                  :aria-pressed="showPassword"
                  @click="showPassword = !showPassword"
                >
                  <AppIcon :name="showPassword ? 'minus' : 'eye'" :size="15" />
                </button>
              </div>
            </FormField>

            <AppButton type="submit" variant="primary" size="lg" block :loading="submitting" :disabled="!canSubmit">
              {{ submitting ? "正在验证…" : "登录" }}
            </AppButton>
          </form>

          <p class="login__hint">
            内部员工账号 · 口令只由部署环境置备，仓库与页面均不保存。
          </p>
        </div>

        <p class="login__footnote intro intro--6">
          <AppIcon name="shield" :size="12" />
          令牌仅存于会话存储，离开标签页即失效
        </p>
      </main>
    </div>

    <button v-if="!introDone" type="button" class="login__skip" @click="skipIntro">跳过动画</button>
    <button v-else-if="canReplay" type="button" class="login__skip login__skip--ghost" @click="replay">重播动效</button>

    <footer class="login__footer">
      <span>© 2026 WXXM · 数码设备售后维修与质保追溯平台</span>
      <span class="login__footer-sep" aria-hidden="true" />
      <span>本页不展示任何口令；演示账号由本地环境变量置备</span>
    </footer>
  </div>
</template>

<style scoped>
.login {
  position: relative;
  min-height: 100vh;
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: #050b0c;
  color: var(--scene-text);
  isolation: isolate;
}

/* 3D 主视觉：只占右侧产品舞台，避免整块深色模型压住标题 */
.login__scene {
  position: absolute;
  inset: 2% -4% 2% 42%;
  z-index: -3;
  opacity: 1;
  -webkit-mask-image: linear-gradient(90deg, transparent 0%, #000 18%, #000 100%);
  mask-image: linear-gradient(90deg, transparent 0%, #000 18%, #000 100%);
}
.login__scene :deep(canvas) { display: block; width: 100% !important; height: 100% !important; }

/* 左侧压暗保证标题对比，右侧把空间让给设备 */
.login__veil {
  position: absolute;
  inset: 0;
  z-index: -2;
  background:
    radial-gradient(90% 90% at 82% 44%, rgba(47, 208, 178, 0.13), transparent 58%),
    radial-gradient(70% 80% at 12% 18%, rgba(6, 20, 21, 0.28), rgba(4, 10, 11, 0.92) 70%),
    linear-gradient(100deg, rgba(4, 10, 11, 0.94) 0%, rgba(4, 10, 11, 0.68) 42%, rgba(4, 10, 11, 0.12) 100%);
}
.login__grain {
  position: absolute;
  inset: 0;
  z-index: -1;
  opacity: 0.32;
  background-image: radial-gradient(rgba(255, 255, 255, 0.045) 1px, transparent 1px);
  background-size: 3px 3px;
  pointer-events: none;
}
.login__scan {
  position: absolute;
  left: 0; right: 0;
  top: 0;
  height: 30%;
  z-index: -1;
  background: linear-gradient(180deg, transparent, rgba(111, 227, 203, 0.07), transparent);
  animation: wxxm-scan 9s var(--ease-inout) infinite;
  pointer-events: none;
}

/* 顶部 */
.login__top {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-6) clamp(20px, 4vw, 56px);
}
.brand { display: inline-flex; align-items: center; gap: 11px; }
.brand__mark { display: inline-flex; filter: drop-shadow(0 0 16px rgba(47, 208, 178, 0.3)); }
.brand__text { display: flex; flex-direction: column; line-height: 1.18; }
.brand__text strong { font-size: var(--text-md); letter-spacing: 0.06em; color: #f2fbf9; }
.brand__text small { margin-top: 3px; font-size: 9px; letter-spacing: 0.18em; color: var(--scene-text-faint); }
.login__edition {
  color: var(--scene-text-faint);
  font-size: 10px;
  letter-spacing: 0.12em;
  text-transform: uppercase;
}
.login__top-actions { display: inline-flex; align-items: center; gap: 10px; }
.login__motion {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  padding: 0 10px;
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: var(--radius-pill);
  background: rgba(255, 255, 255, 0.04);
  color: var(--scene-text-muted);
  font-size: 10px;
  white-space: nowrap;
}
.login__motion:hover { color: #fff; border-color: rgba(255, 255, 255, 0.32); }
.login__motion.is-on {
  border-color: rgba(47, 208, 178, 0.42);
  background: rgba(47, 208, 178, 0.12);
  color: var(--jade-300);
}

/* 主体 */
.login__layout {
  position: relative;
  z-index: 2;
  flex: 1;
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(380px, 0.85fr);
  align-items: center;
  gap: clamp(32px, 5vw, 88px);
  padding: clamp(20px, 3vw, 40px) clamp(20px, 5vw, 72px) clamp(32px, 4vw, 56px);
}
.login__story { max-width: 620px; padding-bottom: 6vh; }
.login__eyebrow { color: var(--jade-300); display: inline-flex; align-items: center; gap: 8px; }
.login__tick { width: 18px; height: 1px; background: currentColor; display: inline-block; }
.login__headline {
  margin-top: var(--space-4);
  font-size: var(--text-hero);
  line-height: 1.1;
  letter-spacing: -0.035em;
  font-weight: var(--weight-semibold);
  color: #f4fbfa;
  text-shadow: 0 2px 40px rgba(0, 0, 0, 0.45);
}
.login__headline-accent {
  background: linear-gradient(100deg, #d9fff8 0%, #6fe3cb 42%, #12b79b 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.login__lead {
  margin-top: var(--space-5);
  max-width: 54ch;
  color: var(--scene-text-muted);
  font-size: var(--text-sm);
  line-height: 1.8;
}
.login__points {
  margin-top: var(--space-8);
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.login__points li { display: flex; align-items: flex-start; gap: 12px; }
.login__point-icon {
  display: grid;
  place-items: center;
  width: 30px; height: 30px;
  border-radius: var(--radius-sm);
  border: 1px solid rgba(47, 208, 178, 0.22);
  background: rgba(47, 208, 178, 0.08);
  color: var(--jade-300);
  flex: 0 0 auto;
}
.login__points span:last-child { display: flex; flex-direction: column; gap: 2px; }
.login__points strong { font-size: var(--text-sm); font-weight: var(--weight-medium); color: #e4f2f0; }
.login__points em { font-style: normal; color: var(--scene-text-faint); font-size: var(--text-xs); }
.login__flow {
  margin-top: var(--space-8);
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.login__flow-step {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: #cfe0de;
  font-size: 10px;
  letter-spacing: 0.04em;
}
.login__flow-step em {
  font-style: normal;
  color: rgba(255, 255, 255, 0.28);
  font-size: 8px;
}
.login__flow-line { width: 14px; height: 1px; background: rgba(255, 255, 255, 0.16); }
.login__device-hint {
  margin-top: var(--space-5);
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 11px 5px 9px;
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: var(--radius-pill);
  background: rgba(255, 255, 255, 0.03);
  color: var(--scene-text-muted);
  font-size: 10px;
  letter-spacing: 0.04em;
}
.login__device-dot {
  width: 5px; height: 5px;
  border-radius: 50%;
  background: var(--jade-400);
  box-shadow: 0 0 8px var(--jade-400);
  animation: wxxm-blink 2.6s var(--ease-inout) infinite;
}

/* 登录卡 */
.login__panel { display: flex; flex-direction: column; align-items: center; gap: 14px; }
.login__card {
  width: min(404px, 100%);
  padding: 30px 30px 24px;
  border: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: var(--radius-2xl);
  background: linear-gradient(180deg, rgba(16, 26, 27, 0.76), rgba(8, 15, 16, 0.82));
  box-shadow:
    0 40px 90px -36px rgba(0, 0, 0, 0.9),
    inset 0 1px 0 rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(22px) saturate(1.15);
}
.login__header { display: flex; flex-direction: column; gap: 5px; margin-bottom: var(--space-5); }
.login__header .login__eyebrow { color: var(--jade-300); }
.login__title { font-size: var(--text-2xl); letter-spacing: -0.03em; color: #f6fdfc; }
.login__subtitle { color: var(--scene-text-faint); font-size: var(--text-xs); line-height: 1.5; }

.login__form { display: flex; flex-direction: column; gap: var(--space-4); }

/* 深色输入：只覆盖颜色，不改结构，保证与全局输入一致的交互 */
.login__input {
  height: 44px;
  background: rgba(255, 255, 255, 0.05);
  border-color: rgba(255, 255, 255, 0.14);
  color: #f1fbf9;
  border-radius: var(--radius-md);
}
.login__input::placeholder { color: rgba(255, 255, 255, 0.26); }
.login__input:hover:not(:disabled) { border-color: rgba(255, 255, 255, 0.26); }
.login__input:focus {
  border-color: var(--jade-400);
  box-shadow: 0 0 0 3px rgba(47, 208, 178, 0.18);
  background: rgba(255, 255, 255, 0.07);
}
.login__password { position: relative; }
.login__password .login__input { padding-right: 44px; }
.login__toggle {
  position: absolute;
  right: 8px;
  top: 50%;
  transform: translateY(-50%);
  display: grid;
  place-items: center;
  width: 28px; height: 28px;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: rgba(255, 255, 255, 0.42);
}
.login__toggle:hover { background: rgba(255, 255, 255, 0.08); color: #fff; }

.login__error,
.login__notice {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: var(--space-3);
  padding: 9px 11px;
  border-radius: var(--radius-sm);
  font-size: var(--text-xs);
  line-height: 1.5;
}
.login__error { border: 1px solid rgba(207, 81, 72, 0.4); background: rgba(176, 42, 32, 0.14); color: #ffb4ac; }
.login__notice { border: 1px solid rgba(240, 213, 163, 0.28); background: rgba(154, 91, 5, 0.14); color: #f3d7a4; }

.login__hint { margin-top: var(--space-4); color: rgba(255, 255, 255, 0.3); font-size: 10px; line-height: 1.7; }
.login__hint code { background: rgba(255, 255, 255, 0.07); color: rgba(255, 255, 255, 0.52); }

.login__footnote {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: rgba(255, 255, 255, 0.3);
  font-size: 10px;
}

/* 跳过 / 重播 */
.login__skip {
  position: absolute;
  right: clamp(16px, 3vw, 40px);
  bottom: 58px;
  z-index: 3;
  padding: 6px 12px;
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: var(--radius-pill);
  background: rgba(8, 15, 16, 0.6);
  color: var(--scene-text-muted);
  font-size: 10px;
  backdrop-filter: blur(8px);
}
.login__skip:hover { color: #fff; border-color: rgba(255, 255, 255, 0.3); }
.login__skip--ghost { opacity: 0.6; }
.login__skip--ghost:hover { opacity: 1; }

.login__footer {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px clamp(20px, 4vw, 56px) 18px;
  color: rgba(255, 255, 255, 0.24);
  font-size: 10px;
  flex-wrap: wrap;
}
.login__footer-sep { width: 1px; height: 10px; background: rgba(255, 255, 255, 0.16); }

/* 入场：未就绪时元素下沉+透明；就绪后依次到位 */
.intro {
  opacity: 0;
  transform: translate3d(0, 18px, 0);
  filter: blur(6px);
  transition:
    opacity 720ms var(--ease-entrance),
    transform 720ms var(--ease-entrance),
    filter 720ms var(--ease-entrance);
}
.is-ready .intro { opacity: 1; transform: none; filter: none; }
.is-ready .intro--1 { transition-delay: 40ms; }
.is-ready .intro--2 { transition-delay: 120ms; }
.is-ready .intro--3 { transition-delay: 200ms; }
.is-ready .intro--4 { transition-delay: 300ms; }
.is-ready .intro--5 { transition-delay: 400ms; }
.is-ready .intro--6 { transition-delay: 500ms; }

@media (max-width: 1080px) {
  .login__layout { grid-template-columns: 1fr; gap: 28px; }
  .login__story { display: none; }
  .login__panel { min-height: auto; }
  .login__scene { inset: -10% -20% auto -20%; height: 82%; opacity: 0.5; }
  .login__veil { background: radial-gradient(120% 100% at 50% 0%, rgba(12, 30, 30, 0.6), rgba(4, 10, 11, 0.94) 60%); }
  .login__card { margin: 0 auto; }
}
@media (max-width: 640px) {
  .login__top { padding: var(--space-5) var(--space-4); }
  .login__edition { display: none; }
  .login__layout { padding: var(--space-5) var(--space-4) var(--space-7); align-items: center; justify-content: center; }
  .login__scene {
    display: block;
    inset: 10% -32% auto -32%;
    height: 46%;
    opacity: 0.34;
    -webkit-mask-image: linear-gradient(180deg, #000 0%, transparent 92%);
    mask-image: linear-gradient(180deg, #000 0%, transparent 92%);
  }
  .login__card { padding: 22px 18px 18px; border-radius: var(--radius-xl); }
  .login__title { font-size: var(--text-xl); }
  .login__skip { bottom: 54px; right: 12px; }
  .login__footer { padding: 10px 16px 14px; gap: 6px; }
  .login__footer-sep { display: none; }
}

@media (prefers-reduced-motion: reduce) {
  .intro { transition: none; }
  .login__scan, .login__device-dot { animation: none; }
}

html[data-reduced-motion="true"] .intro { transition: none; }
html[data-reduced-motion="true"] .login__scan,
html[data-reduced-motion="true"] .login__device-dot { animation: none; }
</style>
