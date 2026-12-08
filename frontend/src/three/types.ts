/**
 * 3D 设备体系：类型契约（与 `device-graph` 的 2D 图谱共用部件 ID）。
 *
 * <p>设计要点：设备差异只体现在"装配脚本"，查看器（相机/拆解/选中/聚焦）完全共用。
 * 因此新增手表、耳机只需再加一个 builder，不需要新的 Viewer。
 */
import type { Object3D } from "three";
import type { DeviceKind } from "@/utils/deviceKind";

export type { DeviceKind } from "@/utils/deviceKind";

/** 拆解阶段：1 外壳 → 2 模组 → 3 板级 → 4 细节。同一阶段一起展开，避免"同时飞 20 个件"。 */
export type ExplodeStage = 1 | 2 | 3 | 4;

export interface PartSpec {
  /** 与 device-graph 的 componentId 对齐（如 display / laptop-mainboard）。 */
  id: string;
  name: string;
  /** 拆解方向与距离（模型坐标，单位≈厘米）。 */
  explode: [number, number, number];
  stage: ExplodeStage;
  /** 拆解后是否默认可见（排线、螺丝等细节默认隐藏）。 */
  visibleAtRest?: boolean;
}

/** 构建结果：根节点 + 部件索引。部件是 Group，其 userData 保存 PartSpec。 */
export interface DeviceBuild {
  root: Object3D;
  parts: Map<string, Object3D>;
  /** 模型包围盒尺寸，用于相机取景。 */
  size: { x: number; y: number; z: number };
}

export interface DeviceBuilder {
  kind: DeviceKind;
  label: string;
  /** 如实标注：本模型是示意结构，不是厂商拆机图。 */
  note: string;
  build: () => DeviceBuild;
}
