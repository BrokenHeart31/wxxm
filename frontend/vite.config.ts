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
  server: {
    host: "127.0.0.1",
    port: 5174,
    strictPort: true,
    proxy: {
      "/api": { target: "http://127.0.0.1:8081", changeOrigin: true }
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
