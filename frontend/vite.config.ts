import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vitest/config";
import vue from "@vitejs/plugin-vue";

/**
 * P3 前端构建配置。
 *
 * 约定：
 * - 开发端口 5174（ADR-0010），strictPort 保证"端口被占就失败"而不是悄悄换端口；
 * - /api 反代到 8081，前端不硬编码后端地址（生产同源部署）；
 * - 测试用 jsdom；核心纯函数与请求层单测不启动浏览器。
 */
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) }
  },
  // 预构建 3D / 动画依赖：避免开发期反复发现新依赖触发缓存重建（本项目环境对批量删除有守卫）
  optimizeDeps: {
    include: [
      "three",
      "three/addons/controls/OrbitControls.js",
      "three/addons/environments/RoomEnvironment.js",
      "three/addons/geometries/RoundedBoxGeometry.js",
      "gsap",
      "gsap/ScrollTrigger",
      "gsap/Flip"
    ]
  },
  server: {
    host: "127.0.0.1",
    port: 5174,
    strictPort: true,
    proxy: {
      // E2E 隔离环境用 WXXM_E2E_API_TARGET 指向独立的被测后端，避免与 8081 上的常规实例混用
      "/api": { target: process.env.WXXM_E2E_API_TARGET ?? "http://127.0.0.1:8081", changeOrigin: true }
    }
  },
  // 生产式预览（T-P311）：Lighthouse 必须跑构建产物而不是 dev server（后者按模块加载，
  // 体积与请求数都不可比）。预览同样需要 /api 反代，否则登录拿不到数据。
  preview: {
    host: "127.0.0.1",
    port: 5174,
    strictPort: true,
    proxy: {
      // E2E 隔离环境用 WXXM_E2E_API_TARGET 指向独立的被测后端，避免与 8081 上的常规实例混用
      "/api": { target: process.env.WXXM_E2E_API_TARGET ?? "http://127.0.0.1:8081", changeOrigin: true }
    }
  },
  build: {
    target: "es2022",
    sourcemap: false,
    chunkSizeWarningLimit: 600,
    rollupOptions: {
      output: {
        manualChunks: { vendor: ["vue", "vue-router", "pinia"] }
      }
    }
  },
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["./tests/setup.ts"],
    include: ["tests/**/*.spec.ts"],
    css: false,
    restoreMocks: true
  }
});
