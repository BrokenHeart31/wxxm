import { createHash } from "node:crypto";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
const [directory, ...paths] = process.argv.slice(2);
if (!directory || paths.length !== 3) throw new Error("Usage: stage-v4.mjs <candidate-dir> <phone> <tablet> <laptop>");
const prior = JSON.parse(readFileSync(new URL("../release/asset-v3.lock.json", import.meta.url), "utf8"));
const sha = b => createHash("sha256").update(b).digest("hex");
mkdirSync(directory, { recursive: true });
for (const [i, kind] of ["phone", "tablet", "laptop"].entries()) {
  const before = prior.assets.find(a => a.kind === kind);
  const input = readFileSync(paths[i]);
  if (input.length < 20 || input.toString("ascii",0,4) !== "glTF" || input.readUInt32LE(4) !== 2 ||
      input.readUInt32LE(8) !== input.length || input.readUInt32LE(16) !== 0x4e4f534a ||
      input.readUInt32LE(12) % 4 !== 0 || input.readUInt32LE(12) > input.length - 20) throw new Error("Invalid candidate");
  const end = 20 + input.readUInt32LE(12);
  const doc = JSON.parse(input.toString("utf8",20,end));
  const revision = kind + "-generic-v4";
  const roots = doc.nodes.filter(n => n.name === revision);
  if (roots.length !== 1 || JSON.stringify(roots[0].children.map(n => doc.nodes[n].name).sort()) !== JSON.stringify(before.parts)) throw new Error("Stable IDs changed: " + kind);
  if ([...(doc.images ?? []), ...(doc.buffers ?? [])].some(x => x.uri)) throw new Error("External buffer or image: " + kind);
  doc.asset.copyright = before.copyright;
  doc.asset.extras = {
    ...doc.asset.extras,
    productionRevision: revision, sourceSha256: sha(input), compatibilityName: revision,
    attribution: before.attribution, componentLibrary: "https://gitlab.com/kicad/libraries/kicad-packages3D/-/tree/9.0.0",
    componentLicense: "https://www.kicad.org/libraries/license/", distributionNotice: "NOTICE-v4.txt",
    modelPurpose: "Generic repair structure visualization; not model-specific repair instructions or SKU compatibility evidence."
  };
  const json = Buffer.from(JSON.stringify(doc), "utf8");
  const padding = Buffer.alloc((4-json.length%4)%4, 32);
  const header = Buffer.from(input.subarray(0,20));
  const length = header.length+json.length+padding.length+input.length-end;
  if (length > 8_000_000) throw new Error("Asset exceeds web file size budget: " + kind);
  header.writeUInt32LE(length,8); header.writeUInt32LE(json.length+padding.length,12);
  const output = Buffer.concat([header,json,padding,input.subarray(end)]);
  writeFileSync(resolve(directory,revision+".glb"),output,{flag:"wx"});
  console.log(JSON.stringify({kind,bytes:length,sourceSha256:sha(input),sha256:sha(output),parts:before.parts}));
}
