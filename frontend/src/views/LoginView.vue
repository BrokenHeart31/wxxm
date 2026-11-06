<script setup lang="ts">
import { computed, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { errorMessage } from "@/api/errors";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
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

const canSubmit = computed(() => username.value.trim().length > 0 && password.value.length > 0 && !submitting.value);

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
  <div class="login">
    <section class="login__brand" aria-label="产品介绍">
      <div class="login__brand-inner">
        <span class="login__mark" aria-hidden="true">
          <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6">
            <path d="M4 7h7v10H4z" />
            <path d="M13 7h7v6h-7z" />
            <path d="M7.5 4v6M17.5 16v4" />
          </svg>
        </span>
        <p class="login__eyebrow">数码设备售后维修与质保追溯平台</p>
        <h1 class="login__headline">让每一台设备的<br />维修与质保都可追溯</h1>
        <p class="login__lead">
          从报修受理、故障诊断、报价确认，到维修、质检、交付与质保追溯——
          工单状态、配件流水和报告快照在同一条审计链上。
        </p>
        <ul class="login__points">
          <li><AppIcon name="shield" :size="16" />八态状态机 + 四类流转白名单</li>
          <li><AppIcon name="package" :size="16" />配件预留 / 消耗 / 退回 / 释放台账</li>
          <li><AppIcon name="file" :size="16" />报告快照签发后不可变</li>
        </ul>
        <div class="login__footnote">本页不展示任何口令；演示账号由本地环境变量置备。</div>
      </div>
    </section>

    <main id="main-content" class="login__panel" aria-labelledby="login-title">
      <form class="login__form" novalidate @submit.prevent="submit">
        <header class="login__header">
          <p class="login__eyebrow">WXXM · 维修台</p>
          <h2 id="login-title" class="login__title">登录工作台</h2>
          <p class="login__subtitle">使用内部员工账号。客户侧入口规划在微信小程序（P7）。</p>
        </header>

        <div v-if="sessionNotice" class="login__notice" role="status">
          <AppIcon name="shield" :size="16" />
          <span>{{ sessionNotice }}</span>
        </div>

        <div v-if="error" class="login__error" role="alert">
          <AppIcon name="alert" :size="16" />
          <span>{{ error }}</span>
        </div>

        <FormField label="账号" for-id="login-username" required>
          <input id="login-username" v-model="username" class="input" name="username" autocomplete="username" autofocus placeholder="例如 admin" />
        </FormField>

        <FormField label="口令" for-id="login-password" required>
          <div class="password">
            <input
              id="login-password"
              v-model="password"
              class="input"
              :type="showPassword ? 'text' : 'password'"
              name="password"
              autocomplete="current-password"
              placeholder="输入本地置备的口令"
            />
            <button type="button" class="password__toggle" :aria-label="showPassword ? '隐藏口令' : '显示口令'" @click="showPassword = !showPassword">
              {{ showPassword ? "隐藏" : "显示" }}
            </button>
          </div>
        </FormField>

        <AppButton type="submit" variant="primary" block :loading="submitting" :disabled="!canSubmit">登录</AppButton>

        <p class="login__hint">
          首次启动需由维护者用环境变量置备口令（见 <code>docs/design/19-local-runbook.md</code>），
          仓库与页面均不保存口令。
        </p>
      </form>
    </main>
  </div>
</template>

<style scoped>
.login { min-height: 100vh; display: grid; grid-template-columns: minmax(0, 1.05fr) minmax(420px, 0.95fr); background: var(--color-bg); }
.login__brand { position: relative; overflow: hidden; background: var(--sidebar-bg); color: var(--sidebar-user-text); display: flex; align-items: center; padding: var(--space-11); }
.login__brand::before {
  content: "";
  position: absolute; inset: 0;
  background-image: linear-gradient(var(--login-grid-line) 1px, transparent 1px), linear-gradient(90deg, var(--login-grid-line) 1px, transparent 1px);
  background-size: 32px 32px;
  mask-image: radial-gradient(circle at 30% 30%, var(--color-black) 0%, transparent 72%);
}
.login__brand-inner { position: relative; max-width: 560px; }
.login__mark { display: inline-flex; color: var(--sidebar-accent); margin-bottom: var(--space-7); }
.login__eyebrow { color: var(--sidebar-text-muted); font-size: var(--text-xs); letter-spacing: 0.12em; }
.login__headline { margin-top: var(--space-4); font-size: clamp(28px, 3.2vw, 42px); line-height: 1.18; letter-spacing: -0.015em; }
.login__lead { margin-top: var(--space-5); color: var(--sidebar-lead-text); font-size: var(--text-sm); line-height: 1.75; max-width: 52ch; }
.login__points { margin-top: var(--space-8); display: flex; flex-direction: column; gap: var(--space-3); color: var(--sidebar-point-text); font-size: var(--text-sm); }
.login__points li { display: flex; align-items: center; gap: var(--space-3); }
.login__points :deep(svg) { color: var(--sidebar-accent); }
.login__footnote { margin-top: var(--space-9); color: var(--sidebar-text-muted); font-size: var(--text-xs); }
.login__panel { display: flex; align-items: center; justify-content: center; padding: var(--space-8); }
.login__form { width: min(400px, 100%); display: flex; flex-direction: column; gap: var(--space-5); }
.login__header { display: flex; flex-direction: column; gap: var(--space-2); margin-bottom: var(--space-2); }
.login__header .login__eyebrow { color: var(--color-primary); }
.login__title { font-size: var(--text-xl); }
.login__subtitle { color: var(--color-text-tertiary); font-size: var(--text-sm); }
.login__error { display: flex; align-items: flex-start; gap: var(--space-2); padding: var(--space-3) var(--space-4); border: 1px solid var(--color-danger-border); border-radius: var(--radius-sm); background: var(--color-danger-soft); color: var(--color-danger); font-size: var(--text-sm); }
.login__notice { display: flex; align-items: flex-start; gap: var(--space-2); padding: var(--space-3) var(--space-4); border: 1px solid var(--color-warning-border, var(--color-border)); border-radius: var(--radius-sm); background: var(--color-warning-soft, var(--color-surface-muted)); color: var(--color-text); font-size: var(--text-sm); }
.input { width: 100%; height: 38px; padding: 0 var(--space-4); border: 1px solid var(--color-border-strong); border-radius: var(--radius-sm); background: var(--color-surface); color: var(--color-text); }
.input:focus { outline: none; border-color: var(--color-primary); box-shadow: 0 0 0 3px var(--color-primary-soft); }
.password { position: relative; }
.password .input { padding-right: 64px; }
.password__toggle { position: absolute; right: var(--space-2); top: 50%; transform: translateY(-50%); border: none; background: transparent; color: var(--color-text-tertiary); font-size: var(--text-xs); padding: var(--space-1) var(--space-2); border-radius: var(--radius-xs); }
.password__toggle:hover { background: var(--color-surface-sunken); color: var(--color-text); }
.login__hint { color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; }
.login__hint code { background: var(--color-surface-sunken); color: var(--color-text-secondary); padding: 1px 4px; border-radius: var(--radius-xs); }
@media (max-width: 900px) {
  .login { grid-template-columns: 1fr; }
  .login__brand { display: none; }
  .login__panel { min-height: 100vh; }
}
</style>
