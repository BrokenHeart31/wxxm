import releaseLock from "../../../tools/release/asset-active.lock.json";
import type { DeviceKind } from "./types";

export type AssetReleaseEntry = (typeof releaseLock.assets)[number];

export function getAssetRelease(kind: DeviceKind): AssetReleaseEntry {
  const entry = releaseLock.assets.find((asset) => asset.kind === kind.toLowerCase());
  if (!entry) throw new Error(`No locked device asset: ${kind}`);
  return entry;
}

/** Validate metadata before giving any bytes to GLTFLoader. */
export function validateAssetPayload(bytes: ArrayBuffer, entry: AssetReleaseEntry): boolean {
  if (bytes.byteLength !== entry.bytes || bytes.byteLength < 20) return false;
  const view = new DataView(bytes);
  const length = view.getUint32(12, true);
  if (view.getUint32(0, true) !== 0x46546c67 || view.getUint32(4, true) !== 2 ||
      view.getUint32(8, true) !== bytes.byteLength || view.getUint32(16, true) !== 0x4e4f534a ||
      length % 4 !== 0 || length > bytes.byteLength - 20) return false;
  try {
    const json: unknown = JSON.parse(new TextDecoder().decode(new Uint8Array(bytes, 20, length)));
    if (!json || typeof json !== "object" || !("asset" in json)) return false;
    const asset = json.asset;
    if (!asset || typeof asset !== "object" || !("extras" in asset)) return false;
    const extras = asset.extras;
    return !!extras && typeof extras === "object" && "productionRevision" in extras &&
      extras.productionRevision === entry.revision;
  } catch {
    return false;
  }
}

/** The release gate verifies SHA-256 offline; secure browser origins recheck it on load. */
export async function validateAssetHash(bytes: ArrayBuffer, entry: AssetReleaseEntry): Promise<boolean> {
  if (!globalThis.crypto?.subtle) return true;
  const digest = new Uint8Array(await globalThis.crypto.subtle.digest("SHA-256", bytes));
  return [...digest].map((value) => value.toString(16).padStart(2, "0")).join("") === entry.sha256;
}

export function getAssetNoticeName(): string {
  return releaseLock.notice.name;
}
