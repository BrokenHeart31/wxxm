# docs/test/perf/ · 性能与无障碍原始数据

| 文件 | 测的是什么 | 结果 |
|---|---|---|
| `perf-samples.json` | **业务页**（总览 / 工单列表 / 工单详情），生产构建 + `vite preview`，1440×900，每页 4 次 | CLS 全 0；LCP 92–188ms；请求 22–33 |
| `lh-run-1` / `lh-run-2` / `lh-run-3` | **登录页**（唯一匿名面）Lighthouse 13.6.0，桌面预设，生产构建，3 次独立启动 | Performance / Accessibility / Best-Practices **100 / 100 / 100**；CLS 0；传输 65 KiB |
| `lighthouse-login-before-fix.*` | **修复前**的登录页（dev server；`skip-link` 目标不存在、缺 `main` 地标） | 95 / 96 — 仅作对照，**不代表现状** |

## 为什么业务页没有 Lighthouse 报告

令牌存在 `sessionStorage`（`ADR-0048` 明确禁止入 `localStorage` 或 URL），Lighthouse 无法注入登录态；
业务页改用 `PerformanceObserver` + Navigation/Resource Timing 采集（`frontend/e2e/perf.spec.ts`），
并记录每次 `layout-shift` 的**元素摘要**，便于定位回归。

**替代指标不等于 Lighthouse 通过**——本目录两种证据并存，引用时必须写清测的是哪一类页面。
