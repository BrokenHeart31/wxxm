# resource/models · 三类设备结构模型（Round-4 / R119）

## 0. 一句话

三种形态（笔记本 / 平板 / 手机）都是**代码装配的结构示意模型**：每个部件是独立 Group、带稳定 ID、
可被射线选中、可分层拆解；**不是**几个 BoxGeometry 换个名字。

> 为什么不是 CAD/GLB：本机**无法访问** Framework Laptop CAD、innerscene、GitHub Release
> （`frame.work` / `github.com` / `raw.githubusercontent.com` / `innerscene.com` 全部连接超时 000，
> 仅 `sketchfab.com` 可达但需要账号令牌且逐模型授权）。按 `AGENTS §1` 的纪律，
> 不引入来源不明的商业模型，因此本轮采用"程序化装配 + 可替换 GLB"的路径（见 §3）。
> 授权登记见 `ASSET-LICENSES.md`。

## 1. 规模（实验台页内实测）

| 形态 | 部件 | 网格 | 三角面 | 主要结构 |
|---|---:|---:|---:|---|
| 笔记本 14" | 15 | **238** | **25,656** | 底壳（腔体/脚垫/进风栅/8 螺柱）、78 键独立键帽、触控板（玻璃/支架/排线）、主板（CPU+均热盖/GPU/6 电感/3 屏蔽罩/4 连接座）、散热（双热管+双鳍片 28 片+冷板）、双风扇（各 11 叶）、4 芯电池+BMS、扬声器、接口 6 个、电源键、摄像头、M.2 SSD、双 SO-DIMM |
| 平板 11" | 8 | 105 | 8,464 | 中框/四层屏幕/双电芯/右置主板/四扬声器/尾插（Round-3 已建，本轮未改） |
| 手机 6.1" | 11 | **86** | **5,960** | 中框（四边框+内腔+天线断点+6 螺柱）、四层屏幕、三摄（镜环/镜筒/镜片）+闪光+LiDAR、L 形主板（SoC 屏蔽罩/4 屏蔽/5 连接座/SIM/石墨片）、双电芯+BMS+拉胶、USB-C（壳/舌片/12 针/尾插排线）、扬声器+6 出音孔、听筒、线性马达、3 个侧键 |

## 2. 统一约定（三种形态共用）

- **坐标**：X 宽 / Y 深 / Z 厚；平板与手机竖立面向 +Z；笔记本整体绕 X 轴 −90° 平放（场景是 Y-up）。
- **部件 ID**：与 `src/three/catalog3d.ts` 的 `device-graph` 组件 ID 一一对应（`display` / `laptop-mainboard` / `fan-left` …）。
  改几何不改 ID；ID 变了历史工单的"故障部件"就对不上。
- **拆解**：每个部件带 `explode: [x,y,z]` 与 `stage: 1..4`（外壳 → 模组 → 板级 → 细节），
  滑块驱动 position 插值，可停在任意比例；"还原"就是把比例归零。
- **可选中**：`markPart()` 写入 `userData.partId/partName`，`DeviceScene` 用 raycast 命中后高亮 + 相机聚焦。
- **诚实标注**：实验台与工单页都显示"通用结构示意模型"，不冒充厂商拆机图。

## 3. 换成真实 GLB 的接入点

1. 把 `*.glb` 放到 `resource/models/<形态>/processed/<modelId>-<version>.glb`（≤8 MB，Draco 压缩）；
2. 在 `resource/models/ASSET-LICENSES.md` 登记来源与许可证（先登记再入库）；
3. `src/three/builders.ts` 的 `DEVICE_BUILDERS` 是唯一接入点：加一个 `buildFromGlb(modelId)`，
   部件仍用 `markPart` 的同一套 ID 约定（GLB 里用 `node.name = partId`）；
4. 加载失败必须**降级到程序化模型**并在界面标注"示意模型"，不允许白屏。

## 4. 复现

```bash
cd frontend
VITE_ENABLE_MODEL_LAB=1 npx vite build && npx vite preview --port 5174
# 打开 http://127.0.0.1:5174/lab/models  → 切换 平板/手机/笔记本，拖拽旋转、滚轮缩放、滑杆拆解
```
截图：`docs/qa/round-4/screenshots/G0~G2-final-*.png`；录像：`docs/qa/round-4/videos/10-model-lab-3d.mp4`。
