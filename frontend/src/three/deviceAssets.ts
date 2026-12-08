import { Box3, Mesh, Texture, Vector3 } from "three";
import type { BufferGeometry, Material, Object3D } from "three";
import { PART_INDEX } from "./catalog3d";
import { getAssetRelease, validateAssetHash, validateAssetPayload } from "./assetRelease";
import type { DeviceBuild, DeviceKind } from "./types";

type Offset = [number, number, number];

// Displacements are in the viewer's centimetres. The source asset uses metres.
const PHONE_OFFSETS: Record<string, Offset> = {
  "chassis-middle": [2.5, -0.5, -7.4],
  display: [-3.0, 1.2, 8.2],
  "rear-camera": [-3.4, 5.2, -1.4],
  mainboard: [1.7, 7.2, 0.5],
  battery: [-0.3, -0.9, 2.2],
  "charging-port": [-0.8, -5.2, 0.6],
  "speaker-module": [5.3, -2.9, -0.2],
  haptic: [-4.6, -2.3, 1.2],
  buttons: [5.8, 0.8, -0.2],
  "front-camera": [4.0, 7.8, 2.2],
  speaker: [-1.6, 8.8, 2.8],
};

const ASSETS: Record<DeviceKind, { offsets: Record<string, Offset> }> = {
  PHONE: { offsets: PHONE_OFFSETS },
  TABLET: {
    offsets: {
      display: [-11, 7, 11],
      "chassis-middle": [0, 0, -2],
      "back-cover": [12, -4, -9],
      mainboard: [-4, 9, 5],
      battery: [4, -6, 7],
      "tablet-speakers": [7, -6, -2],
      "charging-port": [-4, -8, 2],
      "rear-camera": [4, 9, 3],
    },
  },
  LAPTOP: {
    offsets: {
      "laptop-display": [-2, 11, -6],
      "chassis-bottom": [0, -7, 3],
      keyboard: [-11, 11, 5],
      trackpad: [2, 5, 7],
      "laptop-mainboard": [9, 3, -4],
      heatsink: [7, 7, -5],
      "fan-left": [-12, 3, -6],
      "fan-right": [11, 4, -6],
      "laptop-battery": [0, -1, 4],
      ssd: [7, 4, -2],
      memory: [4, 6, 2],
      "laptop-speakers": [-7, 3, 5],
      "io-ports": [9, 1, 1],
      "power-button": [9, 5, 0],
      webcam: [2, 9, -4],
    },
  },
};

export async function loadDeviceAsset(kind: DeviceKind, signal: AbortSignal): Promise<DeviceBuild | null> {
  const { offsets } = ASSETS[kind];
  const entry = getAssetRelease(kind);
  const uri = `${import.meta.env.BASE_URL}assets/repair-models/${entry.fileName}?sha=${entry.sha256.slice(0, 16)}`;
  const response = await fetch(uri, { signal, cache: "no-cache" });
  if (!response.ok) return null;
  const bytes = await response.arrayBuffer();
  if (!validateAssetPayload(bytes, entry) || !(await validateAssetHash(bytes, entry))) return null;
  signal.throwIfAborted();
  const { GLTFLoader } = await import("three/addons/loaders/GLTFLoader.js");
  const loader = new GLTFLoader();
  const { MeshoptDecoder } = await import("three/addons/libs/meshopt_decoder.module.js");
  loader.setMeshoptDecoder(MeshoptDecoder);
  signal.throwIfAborted();
  const { scene } = await loader.parseAsync(bytes, "");
  try {
    signal.throwIfAborted();
    const asset = scene.getObjectByName(entry.rootName);
    const directory = PART_INDEX[kind];
    if (!asset || asset.children.length !== directory.length) throw new Error("Invalid device asset part count");
    const parts: DeviceBuild["parts"] = new Map();
    for (const spec of directory) {
      const matches = asset.children.filter((child) => child.name === spec.id);
      const explode = offsets[spec.id];
      if (matches.length !== 1 || !explode) throw new Error(`Missing device asset part: ${spec.id}`);
      const part = matches[0];
      part.userData = { ...part.userData, partId: spec.id, partName: spec.name, stage: spec.stage, explode: explode.map((value) => value / 100) };
      parts.set(spec.id, part);
    }
    scene.scale.setScalar(100);
    scene.traverse((object) => {
      if (object instanceof Mesh) {
        object.castShadow = true;
        object.receiveShadow = true;
      }
    });
    const size = new Box3().setFromObject(scene).getSize(new Vector3());
    if (size.lengthSq() === 0 || !Number.isFinite(size.lengthSq())) throw new Error("Empty device asset");
    return { root: scene, parts, size };
  } catch (error) {
    disposeDeviceModel(scene);
    throw error;
  }
}

export function disposeDeviceModel(root: Object3D, originals: Iterable<Material> = []): void {
  const geometries = new Set<BufferGeometry>();
  const materials = new Set(originals);
  const textures = new Set<Texture>();
  const images = new Set<ImageBitmap>();
  root.traverse((object) => {
    if (!(object instanceof Mesh)) return;
    geometries.add(object.geometry);
    const entries: Material[] = Array.isArray(object.material) ? object.material : [object.material];
    for (const material of entries) materials.add(material);
  });
  for (const geometry of geometries) geometry.dispose();
  for (const material of materials) {
    for (const value of Object.values(material)) {
      if (value instanceof Texture) textures.add(value);
    }
    material.dispose();
  }
  for (const texture of textures) {
    if (typeof ImageBitmap !== "undefined" && texture.image instanceof ImageBitmap) images.add(texture.image);
    texture.dispose();
  }
  for (const image of images) image.close();
}
