import { describe, expect, it } from "vitest";
import { getAssetRelease, validateAssetPayload } from "../../src/three/assetRelease";
import { PART_INDEX } from "../../src/three/catalog3d";
import type { DeviceKind } from "../../src/three/types";

function glb(revision: string) {
  const json = new TextEncoder().encode(JSON.stringify({ asset: { extras: { productionRevision: revision } } }));
  const length = Math.ceil(json.length / 4) * 4;
  const bytes = new ArrayBuffer(20 + length);
  const view = new DataView(bytes);
  [0x46546c67, 2, bytes.byteLength, length, 0x4e4f534a].forEach((word, i) => view.setUint32(i * 4, word, true));
  new Uint8Array(bytes, 20).fill(32);
  new Uint8Array(bytes, 20).set(json);
  return bytes;
}

describe("locked device assets", () => {
  it.each(["PHONE", "TABLET", "LAPTOP"] as DeviceKind[])("preserves %s stable IDs", (kind) => {
    const entry = getAssetRelease(kind);
    expect([...entry.parts].sort()).toEqual(PART_INDEX[kind].map(part => part.id).sort());
    expect(entry.bytes).toBeLessThanOrEqual(8_000_000);
    expect(entry.sha256).toMatch(/^[a-f0-9]{64}$/);
  });
  it("accepts matching metadata and rejects stale or corrupt cache", () => {
    const entry = getAssetRelease("PHONE");
    const bytes = glb(entry.revision);
    const expected = { ...entry, bytes: bytes.byteLength };
    expect(validateAssetPayload(bytes, expected)).toBe(true);
    const old = glb("phone-generic-v2");
    expect(validateAssetPayload(old, { ...expected, bytes: old.byteLength })).toBe(false);
    expect(validateAssetPayload(bytes.slice(0, -1), expected)).toBe(false);
    new DataView(bytes).setUint32(0, 0, true);
    expect(validateAssetPayload(bytes, expected)).toBe(false);
  });
});
