import { createServer, request } from "node:http";
import { createReadStream, statSync } from "node:fs";
import { extname, resolve, sep } from "node:path";
import { pipeline } from "node:stream";

const base = resolve(process.argv[2] || "frontend/dist");
const port = Number(process.env.WXXM_WEB_PORT || 15416);
const apiPort = Number(process.env.WXXM_API_PORT || 18216);
const types = new Map(Object.entries({
  ".html":"text/html; charset=utf-8", ".js":"text/javascript; charset=utf-8", ".css":"text/css; charset=utf-8",
  ".json":"application/json", ".svg":"image/svg+xml", ".png":"image/png", ".ico":"image/x-icon",
  ".webp":"image/webp", ".woff2":"font/woff2", ".woff":"font/woff", ".glb":"model/gltf-binary",
  ".wasm":"application/wasm", ".txt":"text/plain; charset=utf-8"
}));
if (!statSync(resolve(base, "index.html")).isFile()) throw new Error("缺少前端构建");
const web = createServer((req, res) => {
  const end = (code) => { res.writeHead(code); res.end(); };
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("X-Frame-Options", "DENY");
  res.setHeader("Referrer-Policy", "no-referrer");
  if (req.headers.host !== "127.0.0.1:" + port) return end(400);
  if (req.headers.origin && req.headers.origin !== "http://" + req.headers.host) return end(403);
  if (req.url.startsWith("/api/")) {
    const headers = { ...req.headers };
    for (const key of Object.keys(headers)) {
      if (/^(forwarded|x-forwarded-|x-real-ip|proxy-|upgrade|connection)/i.test(key)) delete headers[key];
    }
    const proxy = request({hostname:"127.0.0.1", port:apiPort, path:req.url, method:req.method, headers}, upstream => {
      res.writeHead(upstream.statusCode, { ...upstream.headers, "cache-control":"no-store" });
      pipeline(upstream, res, () => {});
    });
    proxy.on("error", () => res.headersSent ? res.destroy() : end(502));
    proxy.setTimeout(240000, () => proxy.destroy());
    res.on("close", () => proxy.destroy());
    req.pipe(proxy);
    return;
  }
  if (!["GET", "HEAD"].includes(req.method)) return end(405);
  let path;
  try { path = decodeURIComponent(req.url.split("?")[0]); } catch { return end(400); }
  if (!path.startsWith("/") || /[:\\\0]/.test(path) || path.split("/").some(p => p.startsWith("."))) return end(404);
  const asset = path.startsWith("/assets/") || extname(path);
  const file = resolve(base, asset ? "." + path : "index.html");
  if (!file.startsWith(base + sep)) return end(404);
  let stat;
  try { stat = statSync(file); } catch { return end(404); }
  if (!stat.isFile()) return end(404);
  res.writeHead(200, {"content-type":types.get(extname(file)) || "application/octet-stream",
    "content-length":stat.size, "cache-control":"no-cache"});
  if (req.method === "HEAD") return res.end();
  pipeline(createReadStream(file), res, () => {});
});
web.listen(port, "127.0.0.1", () => console.log("维修台 http://127.0.0.1:" + port));
