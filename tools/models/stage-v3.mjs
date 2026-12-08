import { createHash } from "node:crypto";
import { existsSync } from "node:fs";
import { mkdir, readFile, writeFile, copyFile, rename } from "node:fs/promises";
import { resolve } from "node:path";

// Existing viewer uses fixed v2 URLs and root names. Keep that contract while
// recording the production revision in glTF metadata and retaining the baseline.
const [kind, candidate, workDirectory, mode = "check"] = process.argv.slice(2);
if (!["phone", "tablet", "laptop"].includes(kind) || !candidate || !workDirectory || !["check", "activate"].includes(mode)) {
  throw new Error("Usage: node tools/models/stage-v3.mjs <phone|tablet|laptop> <candidate.glb> <work-directory> [check|activate]");
}
const originalName = `${kind}-generic-v2`;
const revision = `${kind}-generic-v3`;
const releaseDirectory = resolve("frontend/public/assets/repair-models");
const release = resolve(releaseDirectory, `${originalName}.glb`);
const baselineDirectory = resolve(workDirectory, "baseline-assets");
const baseline = resolve(baselineDirectory, `${originalName}.glb`);
const stagedDirectory = resolve(workDirectory, "staged");
const staged = resolve(stagedDirectory, `${originalName}.glb`);
const digest = (data) => createHash("sha256").update(data).digest("hex");

function parseGlb(data) {
  if (data.length < 20 || data.toString("ascii", 0, 4) !== "glTF" || data.readUInt32LE(4) !== 2 ||
      data.readUInt32LE(8) !== data.length || data.readUInt32LE(16) !== 0x4e4f534a) throw new Error("Invalid GLB header");
  const jsonSize = data.readUInt32LE(12);
  if (jsonSize % 4 || jsonSize > data.length - 20) throw new Error("Invalid GLB JSON chunk length");
  return { document: JSON.parse(data.toString("utf8", 20, 20 + jsonSize)), tail: data.subarray(20 + jsonSize) };
}
function findRoot(document, name) {
  const matches = document.nodes.filter((node) => node.name === name);
  if (matches.length !== 1 || !matches[0].children?.length) throw new Error(`Missing or duplicate root ${name}`);
  return matches[0];
}
function ids(document, root) {
  const values = root.children.map((index) => document.nodes[index]?.name);
  if (values.some((value) => !value) || new Set(values).size !== values.length) throw new Error("Invalid stable component IDs");
  return values.sort();
}
function hasMesh(document, index, ancestry = new Set()) {
  if (ancestry.has(index)) throw new Error("Cyclic node hierarchy");
  const node = document.nodes[index];
  if (!node) throw new Error("Invalid child node index");
  const next = new Set(ancestry).add(index);
  return (Number.isInteger(node.mesh) && document.meshes?.[node.mesh]?.primitives?.length > 0) ||
    (node.children ?? []).some((child) => hasMesh(document, child, next));
}
function encode(document, tail) {
  const json = Buffer.from(JSON.stringify(document), "utf8");
  const pad = (4 - json.length % 4) % 4;
  const header = Buffer.alloc(20);
  header.write("glTF", 0, "ascii");
  header.writeUInt32LE(2, 4);
  header.writeUInt32LE(header.length + json.length + pad + tail.length, 8);
  header.writeUInt32LE(json.length + pad, 12);
  header.writeUInt32LE(0x4e4f534a, 16);
  return Buffer.concat([header, json, Buffer.alloc(pad, 0x20), tail]);
}

await mkdir(baselineDirectory, { recursive: true });
await mkdir(stagedDirectory, { recursive: true });
const priorBytes = await readFile(existsSync(baseline) ? baseline : release);
const original = parseGlb(priorBytes).document;
if (original.asset?.extras?.productionRevision === revision) throw new Error("Refusing to use an activated candidate as baseline");
const beforeIds = ids(original, findRoot(original, originalName));
const input = await readFile(resolve(candidate));
const { document, tail } = parseGlb(input);
const root = findRoot(document, revision);
const afterIds = ids(document, root);
if (JSON.stringify(beforeIds) !== JSON.stringify(afterIds)) throw new Error("Candidate changed stable component IDs");
if (root.children.some((index) => !hasMesh(document, index))) throw new Error("Candidate contains a component without renderable geometry");
if (document.buffers?.some((buffer) => buffer.uri) || document.images?.some((image) => image.uri)) {
  throw new Error("GLB must be self-contained, without remote or external assets");
}
if (kind === "phone" && document.extensionsRequired?.includes("EXT_meshopt_compression")) {
  throw new Error("Phone viewer does not support meshopt in its current version");
}
root.name = originalName;
const baseSource = {
  phone: "Tevy Smartphone v1, CC0 1.0 (external shell); wxxm original internal structure.",
  tablet: "Penk Chen / CutiePi enclosure, CC BY-SA 4.0; Zhang Hogan and Raspberry Pi (Trading) Ltd, CutiePi board design, modified BSD.",
  laptop: "Framework Computer Inc. Laptop 13 and Expansion Bay CAD, CC BY 4.0; wxxm original service component reconstruction.",
}[kind];
document.asset.copyright = [document.asset.copyright, baseSource, "KiCad library contributors, CC BY-SA 4.0 with electronic design exception."].filter(Boolean).join(" ");
document.asset.extras = {
  ...document.asset.extras, productionRevision: revision, sourceSha256: digest(input), compatibilityName: originalName,
  attribution: baseSource, componentLibrary: "https://gitlab.com/kicad/libraries/kicad-packages3D/-/tree/9.0.0",
  componentLicense: "https://www.kicad.org/libraries/license/", distributionNotice: "NOTICE-v3.txt",
  modelPurpose: "Generic repair structure visualization; not model-specific repair instructions or SKU compatibility evidence.",
};
const output = encode(document, tail);
if (output.length > 8_000_000) throw new Error(`Candidate exceeds 8MB budget: ${output.length}`);
parseGlb(output);
if (!existsSync(baseline)) await writeFile(baseline, priorBytes, { flag: "wx" });
await writeFile(staged, output);
if (mode === "activate") {
  const temp = `${release}.v3-staging`;
  await copyFile(staged, temp);
  await rename(temp, release);
  if (digest(await readFile(release)) !== digest(output)) throw new Error("Activation digest mismatch");
}
console.log(JSON.stringify({ kind, mode, revision, baseline, staged, release, bytes: output.length, sha256: digest(output), sourceSha256: digest(input), baselineSha256: digest(priorBytes), partIds: afterIds }));
