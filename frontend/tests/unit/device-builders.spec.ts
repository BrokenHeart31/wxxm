import { describe, expect, it } from "vitest";
import * as THREE from "three";
import { DEVICE_BUILDERS } from "@/three/builders";
import { PART_INDEX } from "@/three/catalog3d";

/**
 * 程序化模型的“结构不变量”测试（不需要 WebGL）：
 * - 清单里的每个部件都必须有真实网格并挂在模型树上（可渲染、可拾取）；
 * - 每个部件有有限包围盒（focus/projectAll 不会产生 NaN/Infinity）。
 */
describe("device builders", () => {
  for (const builder of Object.values(DEVICE_BUILDERS)) {
    it(`${builder.label}：清单部件全部可渲染且有有限包围盒`, () => {
      const build = builder.build();
      const catalogIds = PART_INDEX[builder.kind].map((part) => part.id);
      expect(catalogIds.length, `${builder.kind} 至少要有可交互部件`).toBeGreaterThan(0);

      for (const id of catalogIds) {
        const object = build.parts.get(id);
        expect(object, `部件 ${id} 应存在于装配 Map`).toBeTruthy();
        expect(build.root.getObjectByName(id), `部件 ${id} 应挂在模型树内`).toBeTruthy();

        const meshes: THREE.Mesh[] = [];
        object?.traverse((child) => {
          if (child instanceof THREE.Mesh) {
            meshes.push(child);
          }
        });
        expect(meshes.length, `部件 ${id} 不能是空 Group（幽灵部件）`).toBeGreaterThan(0);

        const box = new THREE.Box3().setFromObject(object!);
        expect(box.isEmpty(), `部件 ${id} 包围盒不能为空`).toBe(false);
        const size = box.getSize(new THREE.Vector3());
        expect(
          [size.x, size.y, size.z].every((value) => Number.isFinite(value) && value >= 0),
          `部件 ${id} 包围盒必须有限：${[size.x, size.y, size.z].join(",")}`
        ).toBe(true);
      }
    });
  }
});
