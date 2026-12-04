import { readFileSync, statSync } from "node:fs";
import { resolve } from "node:path";

const directory = process.argv[2];
if (!directory) throw new Error("请指定 repair-models 目录。");

const maxBytes = 8_000_000;
for (const kind of ["phone", "tablet", "laptop"]) {
  const path = resolve(directory, `${kind}-generic-v2.glb`);
  try {
    const { size } = statSync(path);
    if (size < 20 || size > maxBytes) throw new Error("超出 GLB 体积预算");

    const file = readFileSync(path);
    if (file.toString("ascii", 0, 4) !== "glTF" || file.readUInt32LE(4) !== 2 ||
        file.readUInt32LE(8) !== size || file.readUInt32LE(16) !== 0x4e4f534a ||
        file.readUInt32LE(12) > size - 20) {
      throw new Error("GLB 头或 JSON 区块无效");
    }
    console.log(`${kind}: ${size} bytes`);
  } catch (error) {
    console.error(`${path} · ${error.code === "ENOENT" ? "缺少发布模型，请按制备说明生成资产" : error.message}`);
    process.exitCode = 1;
  }
}
