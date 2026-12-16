<script setup lang="ts">
import { computed, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import AppButton from "@/components/ui/AppButton.vue";
import AppIcon from "@/components/ui/AppIcon.vue";
import FormField from "@/components/ui/FormField.vue";
import MoltenMetal from "@/components/ui/MoltenMetal.vue";

const auth = useAuthStore();
const ui = useUiStore();
const router = useRouter();
const route = useRoute();

const username = ref("");
const password = ref("");
const showPassword = ref(false);
const error = ref<string | null>(null);
const submitting = ref(false);
const METAL_COLORS = ["#083a34", "#0d8f78", "#3fe0c0"];
const METAL_CORE = "#f4fffc";

const canSubmit = computed(() => username.value.trim().length > 0 && password.value.length > 0 && !submitting.value);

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
    const redirect = typeof route.query.redirect === "string" ? route.query.redirect : "/";
    await router.replace(redirect.startsWith("/") ? redirect : "/");
  } catch (ex) {
    const message = errorMessage(ex, { operation: "登录" });
    const local = ["127.0.0.1", "localhost"].includes(location.hostname);
    error.value = local && location.port === "15416"
      ? message + "这里是独立交付环境，请使用交付账号。"
      : message;
    password.value = "";
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <div class="login scene--ink">
    <MoltenMetal
      class="login__metal"
      :colors="METAL_COLORS"
      :core-color="METAL_CORE"
      :speed="0.24"
      :scale="4"
      :detail="4"
      :glow="1.65"
      :thickness="1.37"
      :swirl="1.5"
      :turbulence="0.24"
      :haze="1"
      :brightness="1.3"
      :grain="0.03"
      :opacity="1"
      :dpr="1.6"
      :paused="ui.reducedMotion"
    />
    <div class="login__veil" aria-hidden="true" />
    <div class="login__grain" aria-hidden="true" />
    <div class="login__scan" aria-hidden="true" />

    <header class="login__top">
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
      <button
        type="button"
        class="login__motion"
        aria-label="暂停动态效果"
        :aria-pressed="ui.reducedMotion"
        :title="ui.reducedMotion ? '恢复动态效果' : '暂停动态效果'"
        @click="ui.setReducedMotion(!ui.reducedMotion)"
      >
        <AppIcon :name="ui.reducedMotion ? 'play' : 'pause'" :size="16" />
      </button>
    </header>

    <div class="login__layout">
      <section class="login__story" aria-label="产品介绍">
        <p class="login__headline">
          数码设备售后维修<br />
          <span class="login__headline-accent">与质保追溯平台</span>
        </p>
      </section>

      <main id="main-content" class="login__panel" aria-labelledby="login-title">
        <div class="login__card">
          <header class="login__header">
            <h1 id="login-title" class="login__title">登录工作台</h1>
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
                placeholder="员工账号"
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
        </div>
      </main>
    </div>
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

/* 熔融金属背景：铺满整页，右侧最亮、向左与四角衰减，避免压住标题与卡片 */
.login .login__metal {
  position: absolute;
  inset: -14% -8% -12% -8%;
  width: auto;
  height: auto;
  z-index: -3;
  opacity: 0.95;
  -webkit-mask-image: linear-gradient(
    100deg,
    transparent 0%,
    rgba(0, 0, 0, 0.4) 10%,
    #000 30%,
    #000 74%,
    rgba(0, 0, 0, 0.5) 90%,
    transparent 99%
  );
  mask-image: linear-gradient(
    100deg,
    transparent 0%,
    rgba(0, 0, 0, 0.4) 10%,
    #000 30%,
    #000 74%,
    rgba(0, 0, 0, 0.5) 90%,
    transparent 99%
  );
}

/* 左侧压暗保证标题对比，右侧把空间让给金属流。
   注意：radial 必须显式淡到 transparent——CSS 径向渐变超出最后一站会把该颜色铺满全屏。 */
.login__veil {
  position: absolute;
  inset: 0;
  z-index: -2;
  background:
    linear-gradient(180deg, rgba(4, 10, 11, 0.62) 0%, rgba(4, 10, 11, 0) 18%),
    radial-gradient(110% 95% at 4% 10%, rgba(4, 10, 11, 0.9) 0%, rgba(4, 10, 11, 0.62) 34%, rgba(4, 10, 11, 0) 66%),
    linear-gradient(
      100deg,
      rgba(4, 10, 11, 0.88) 0%,
      rgba(4, 10, 11, 0.5) 36%,
      rgba(4, 10, 11, 0.04) 70%,
      rgba(4, 10, 11, 0) 100%
    );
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
.login__motion {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: var(--space-9);
  height: var(--space-9);
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: var(--radius-pill);
  background: rgba(255, 255, 255, 0.04);
  color: var(--scene-text-muted);
}
.login__motion:hover { color: #fff; border-color: rgba(255, 255, 255, 0.32); }
.login__motion[aria-pressed="true"] {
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
.login__story { max-width: 620px; animation: login-enter var(--duration-slow) var(--ease-entrance); }
.login__headline {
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
.login__title { font-size: var(--text-2xl); letter-spacing: -0.03em; color: #f6fdfc; }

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

@keyframes login-enter {
  from { opacity: 0; transform: translateY(var(--motion-distance)); }
}

@media (max-width: 1080px) {
  .login__layout { grid-template-columns: 1fr; gap: 28px; }
  .login__story { display: none; }
  .login__panel { min-height: auto; }
  .login .login__metal { inset: -18% -24%; opacity: 0.68; }
  .login__veil { background: radial-gradient(120% 100% at 50% 0%, rgba(12, 30, 30, 0.5), rgba(4, 10, 11, 0.9) 64%); }
  .login__card { margin: 0 auto; }
}
@media (max-width: 640px) {
  .login__top { padding: var(--space-5) var(--space-4); }
  .login__layout { padding: var(--space-5) var(--space-4) var(--space-7); align-items: center; justify-content: center; }
  .login .login__metal { inset: -10% -34%; opacity: 0.52; }
  .login__card { padding: 22px 18px 18px; border-radius: var(--radius-xl); }
  .login__title { font-size: var(--text-xl); }
}

@media (prefers-reduced-motion: reduce) {
  .login__motion { display: none; }
  .login__story, .login__scan { animation: none; }
}

html[data-reduced-motion="true"] .login__story,
html[data-reduced-motion="true"] .login__scan { animation: none; }
</style>
