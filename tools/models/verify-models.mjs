import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { basename, resolve } from "node:path";

const [toolDirectory, ...paths] = process.argv.slice(2);
if (!toolDirectory || !paths.length) {
  throw new Error("Usage: node verify-models.mjs <gltf-tool-prefix> <asset.glb> [...]");
}
const require = createRequire(resolve(toolDirectory, "package.json"));
const { validateBytes } = require("gltf-validator");
const expectedParts = {
  "phone-generic-v1": 11,
  "tablet-generic-v1": 8,
  "laptop-generic-v1": 15,
};

for (const path of paths) {
  const name = basename(path, ".glb");
  const bytes = await readFile(path);
  const validated = await validateBytes(bytes, { uri: basename(path), maxIssues: 100 });
  if (validated.issues.numErrors || validated.issues.numWarnings || bytes.length > 8_000_000) {
    console.error(JSON.stringify(validated.issues, null, 2));
    throw new Error(`GLB failed validation or size budget: ${path}`);
  }
  const jsonLength = bytes.readUInt32LE(12);
  const document = JSON.parse(bytes.toString("utf8", 20, 20 + jsonLength));
  const root = document.nodes.find((node) => node.name === name);
  const children = (root?.children ?? []).map((idx) => document.nodes[idx].name);
  if (!children.length || children.length !== expectedParts[name] || new Set(children).size !== children.length) {
    throw new Error(`Missing or duplicate assembly parts: ${path}`);
  }
  console.log(JSON.stringify({
    name, bytes: bytes.length, sha256: createHash("sha256").update(bytes).digest("hex"),
    parts: children, meshes: document.meshes.length, triangles: validated.info.totalTriangleCount,
    issues: validated.issues,
  }));
}
