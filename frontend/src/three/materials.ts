/**
 * 3D 材质库：所有设备共用一套 PBR 材质，避免每个模型各调一遍。
 *
 * <p>视觉目标：像"工程样机"而不是玩具——铝壳偏冷、PCB 偏暗、铜管有金属反射、
 * 屏幕自发光但不刺眼。所有材质在 `disposeMaterials()` 中统一释放。
 */
import * as THREE from "three";

export interface MaterialKit {
  aluminum: THREE.MeshStandardMaterial;
  aluminumDark: THREE.MeshStandardMaterial;
  glass: THREE.MeshPhysicalMaterial;
  screen: THREE.MeshStandardMaterial;
  pcb: THREE.MeshStandardMaterial;
  chip: THREE.MeshStandardMaterial;
  copper: THREE.MeshStandardMaterial;
  plastic: THREE.MeshStandardMaterial;
  rubber: THREE.MeshStandardMaterial;
  battery: THREE.MeshStandardMaterial;
  fan: THREE.MeshStandardMaterial;
  gold: THREE.MeshStandardMaterial;
  label: THREE.MeshBasicMaterial;
  all: THREE.Material[];
}

export function createMaterials(): MaterialKit {
  const aluminum = new THREE.MeshStandardMaterial({
    color: 0xb3bfc1,
    metalness: 0.9,
    roughness: 0.28
  });
  const aluminumDark = new THREE.MeshStandardMaterial({
    color: 0x3c4749,
    metalness: 0.85,
    roughness: 0.42
  });
  const glass = new THREE.MeshPhysicalMaterial({
    color: 0x0a1214,
    metalness: 0.1,
    roughness: 0.08,
    transmission: 0.55,
    thickness: 0.6,
    ior: 1.45,
    transparent: true,
    opacity: 0.92
  });
  const screen = new THREE.MeshStandardMaterial({
    color: 0x071a1a,
    emissive: 0x115049,
    emissiveIntensity: 1.6,
    roughness: 0.22,
    metalness: 0.2
  });
  const pcb = new THREE.MeshStandardMaterial({ color: 0x14332c, metalness: 0.35, roughness: 0.62 });
  const chip = new THREE.MeshStandardMaterial({ color: 0x1c2325, metalness: 0.55, roughness: 0.34 });
  const copper = new THREE.MeshStandardMaterial({ color: 0xb87333, metalness: 0.95, roughness: 0.24 });
  const plastic = new THREE.MeshStandardMaterial({ color: 0x242c2e, metalness: 0.15, roughness: 0.72 });
  const rubber = new THREE.MeshStandardMaterial({ color: 0x111719, metalness: 0.05, roughness: 0.95 });
  const battery = new THREE.MeshStandardMaterial({ color: 0x2b3134, metalness: 0.3, roughness: 0.55 });
  const fan = new THREE.MeshStandardMaterial({ color: 0x1a2224, metalness: 0.4, roughness: 0.5 });
  const gold = new THREE.MeshStandardMaterial({ color: 0xd8b25a, metalness: 1, roughness: 0.28 });
  const label = new THREE.MeshBasicMaterial({ color: 0x6fe3cb, transparent: true, opacity: 0 });

  const all: THREE.Material[] = [
    aluminum,
    aluminumDark,
    glass,
    screen,
    pcb,
    chip,
    copper,
    plastic,
    rubber,
    battery,
    fan,
    gold,
    label
  ];
  return { aluminum, aluminumDark, glass, screen, pcb, chip, copper, plastic, rubber, battery, fan, gold, label, all };
}

/** 记录材质原始自发光，选中高亮后可精确还原（不让"取消选中"漂移）。 */
const emissiveMemory = new WeakMap<THREE.MeshStandardMaterial, { hex: number; intensity: number }>();
const highlightTint = new THREE.Color(0xe1ecff);

export function setHighlight(object: THREE.Object3D, on: boolean): void {
  object.traverse((child) => {
    if (!(child instanceof THREE.Mesh)) {
      return;
    }
    const materials = Array.isArray(child.material) ? child.material : [child.material];
    for (const material of materials) {
      if (!(material instanceof THREE.MeshStandardMaterial)) {
        continue;
      }
      if (!emissiveMemory.has(material)) {
        emissiveMemory.set(material, { hex: material.emissive.getHex(), intensity: material.emissiveIntensity });
      }
      const original = emissiveMemory.get(material);
      if (!original) {
        continue;
      }
      if (on) {
        // Do not fill over a textured PCB with a large flat emissive colour.
        // Keep the source emission and add a restrained tint, preserving solder mask and silkscreen.
        const factor = material.map ? 0.035 : 0.12;
        material.emissive.setHex(original.hex).lerp(highlightTint, factor);
        material.emissiveIntensity = Math.max(original.intensity, 0.3);
      } else {
        material.emissive.setHex(original.hex);
        material.emissiveIntensity = original.intensity;
      }
      material.needsUpdate = true;
    }
  });
}

const transparencyMemory = new WeakMap<THREE.MeshStandardMaterial, {
  transparent: boolean;
  opacity: number;
  depthWrite: boolean;
}>();

/** 隔离时把非目标部件压暗（保留轮廓，不直接隐藏，避免用户失去空间参照）。 */
export function setDimmed(object: THREE.Object3D, dimmed: boolean): void {
  object.traverse((child) => {
    if (!(child instanceof THREE.Mesh)) {
      return;
    }
    const materials = Array.isArray(child.material) ? child.material : [child.material];
    for (const material of materials) {
      if (!(material instanceof THREE.MeshStandardMaterial)) {
        continue;
      }
      const original = transparencyMemory.get(material) ?? {
        transparent: material.transparent,
        opacity: material.opacity,
        depthWrite: material.depthWrite
      };
      transparencyMemory.set(material, original);
      material.transparent = dimmed || original.transparent;
      material.opacity = dimmed ? original.opacity * 0.065 : original.opacity;
      material.depthWrite = !dimmed && original.depthWrite;
      material.needsUpdate = true;
    }
  });
}

export function disposeMaterials(kit: MaterialKit): void {
  for (const material of kit.all) {
    material.dispose();
  }
}
