import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
const directory = process.argv[2];
if (!directory) throw new Error("Specify repair-models directory");
const lock = JSON.parse(readFileSync(new URL("../release/asset-active.lock.json", import.meta.url), "utf8"));
const hash = (file) => createHash("sha256").update(file).digest("hex");
const assert = (ok, error) => { if (!ok) throw new Error(error); };
const locked = (name, bytes, sha) => {
  assert(/^[a-zA-Z0-9._-]+$/.test(name) && !name.startsWith("."), "Unsafe file name");
  const file = readFileSync(resolve(directory, name));
  assert(file.length === bytes && hash(file) === sha, "Asset length or SHA-256 differs from lock: " + name);
  return file;
};
assert(lock.schema === "wxxm.asset-bundle/v1" && lock.assets.map(a => a.kind).sort().join(",") === "laptop,phone,tablet", "Invalid asset lock");
for (const entry of lock.assets) {
  const file = locked(entry.fileName, entry.bytes, entry.sha256);
  const size = file.length;
  assert(size >= 20 && size <= 8_000_000, "GLB size budget");
  assert(file.toString("ascii", 0, 4) === "glTF" && file.readUInt32LE(4) === 2 &&
    file.readUInt32LE(8) === size && file.readUInt32LE(16) === 0x4e4f534a &&
    file.readUInt32LE(12) % 4 === 0 && file.readUInt32LE(12) <= size - 20, "Invalid GLB header");
  const model = JSON.parse(file.toString("utf8", 20, 20 + file.readUInt32LE(12)));
  assert(model.asset?.extras?.productionRevision === entry.revision, "GLB revision mismatch");
  assert([...(model.buffers ?? []), ...(model.images ?? [])].every(x => !x.uri || x.uri.startsWith("data:")), "External URI not allowed");
  const roots = model.nodes.filter(n => n.name === entry.rootName);
  assert(roots.length === 1, "Missing or repeated model root");
  const parts = (roots[0].children ?? []).map(i => model.nodes[i]?.name).sort();
  assert(JSON.stringify(parts) === JSON.stringify([...entry.parts].sort()) && parts.length === new Set(parts).size, "Stable component IDs differ from lock");
  const hasMesh = (i, seen = new Set()) => {
    if (seen.has(i)) return false;
    seen.add(i);
    const node = model.nodes[i];
    return node && (Number.isInteger(node.mesh) || (node.children ?? []).some(c => hasMesh(c, seen)));
  };
  assert(roots[0].children.every(i => hasMesh(i)), "Empty component");
  console.log(entry.kind + ": " + size + " bytes / " + parts.length + " parts / " + entry.revision + " / SHA-256 OK");
}
locked(lock.notice.name, lock.notice.bytes, lock.notice.sha256);
console.log("Asset notice SHA-256 OK");
