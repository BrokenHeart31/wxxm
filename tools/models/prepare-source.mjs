import { createHash } from "node:crypto";
import { mkdir, readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, resolve } from "node:path";
import { pathToFileURL } from "node:url";

const [toolsDirectory, kind, input, output] = process.argv.slice(2);
const sourceHashes = {
  phone: "9f9c02d87206947a692e5a66c7b8f66fe3bdbd44f345d5ac5af540b9500b75a1",
  tablet: "b734c094c50af997a99d43f4c4a928e0912a77c4014a04f46d02cd94fb363ee6",
};
if (!toolsDirectory || !Object.hasOwn(sourceHashes, kind) || !input || !output) {
  throw new Error("Usage: node prepare-source.mjs <gltf-tool-prefix> <phone|tablet> <source.glb> <blender.glb>");
}

const source = await readFile(input);
const hash = createHash("sha256").update(source).digest("hex");
if (hash !== sourceHashes[kind]) throw new Error(`Unexpected ${kind} source SHA-256: ${hash}`);

const require = createRequire(pathToFileURL(resolve(toolsDirectory, "package.json")));
const { NodeIO } = await import(pathToFileURL(require.resolve("@gltf-transform/core")).href);
const { EXTMeshoptCompression, KHRMeshQuantization, KHRTextureBasisu } = await import(
  pathToFileURL(require.resolve("@gltf-transform/extensions")).href
);
const { dequantize, prune } = await import(pathToFileURL(require.resolve("@gltf-transform/functions")).href);
const { MeshoptDecoder } = await import(pathToFileURL(require.resolve("meshoptimizer")).href);
await MeshoptDecoder.ready;

const io = new NodeIO()
  .registerExtensions([EXTMeshoptCompression, KHRMeshQuantization, KHRTextureBasisu])
  .registerDependencies({ "meshopt.decoder": MeshoptDecoder });
const document = await io.readBinary(source);
for (const texture of document.getRoot().listTextures()) texture.dispose();
for (const extension of document.getRoot().listExtensionsUsed()) {
  if (extension.extensionName !== "KHR_mesh_quantization") extension.dispose();
}
await document.transform(dequantize(), prune());
await mkdir(dirname(resolve(output)), { recursive: true });
await io.write(output, document);
console.log(`${kind}: ${hash}, source geometry decoded for Blender`);
