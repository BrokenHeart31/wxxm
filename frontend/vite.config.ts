import { existsSync } from "node:fs";
import { isAbsolute, join, relative, resolve } from "node:path";
import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vitest/config";
import type { Connect, Plugin } from "vite";
import vue from "@vitejs/plugin-vue";

/**
 * 预览服务器静态资源 404 守卫（`R127`）。
 *
 * <p>`vite preview` 以 SPA 模式（sirv `single: true`）运行：任何未命中的路径都回退
 * `index.html` 并返回 `200 + text/html`。于是"旧页面请求已被重建删除的 hash 分包"
 * 会拿到一份 HTML，浏览器报 `Failed to fetch dynamically imported module`——错误指向网络，
 * 实际原因是产物已重新构建，排查成本高且监控会把它当成 200 成功。
 *
 * <p>处理：`/assets/*` 先自查文件是否真实存在，缺失则如实 404；页面导航（`/orders` 等
 * 无扩展名路径）仍交给 SPA 回退，深链接刷新不受影响。
 *
 * <p>中间件必须排在 sirv 之前才能拦到缺失资源，而 `configurePreviewServer` 的钩子在
 * 内部中间件全部注册完之后才执行，因此插入后把该层移到栈首。
 */
function previewAssetGuard(): Plugin {
  return {
    name: "wxxm:preview-asset-guard",
    apply: "serve",
    configurePreviewServer(server) {
      const outDir = resolve(server.config.root, server.config.build.outDir);
      const guard: Connect.NextHandleFunction = (req, res, next) => {
        const pathname = req.url?.split("?")[0] ?? "";
        if (!pathname.startsWith("/assets/")) {
          return next();
        }
        let target: string;
        try {
          target = join(outDir, decodeURIComponent(pathname));
        } catch {
          // 非法百分号编码：交给后面的静态服务去拒绝
          return next();
        }
        const rel = relative(outDir, target);
        if (rel.startsWith("..") || isAbsolute(rel)) {
          res.statusCode = 400;
          res.end("Bad asset path\n");
          return;
        }
        if (existsSync(target)) {
          return next();
        }
        res.statusCode = 404;
        res.setHeader("Content-Type", "text/plain; charset=utf-8");
        res.setHeader("Cache-Control", "no-store");
        res.end(`Asset not found: ${pathname}\n前端产物已更新，请刷新页面。\n`);
      };
      server.middlewares.use(guard);
      const stack = (server.middlewares as unknown as { stack: unknown[] }).stack;
      const layer = stack.pop();
      if (layer) {
        stack.unshift(layer);
      }
    }
  };
}

/**
 * P3 前端构建配置。
 *
 * 约定：
 * - 开发端口 5174（ADR-0010），strictPort 保证"端口被占就失败"而不是悄悄换端口；
 * - /api 反代到 8081，前端不硬编码后端地址（生产同源部署）；
 * - 测试用 jsdom；核心纯函数与请求层单测不启动浏览器。
 */
export default defineConfig({
  plugins: [vue(), previewAssetGuard()],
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
