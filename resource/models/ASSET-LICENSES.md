# 第三方素材授权登记（resource/models）

> 规则（`resource/README.md`）：**先登记、再入库**；授权不明的素材只能放 `references/` 且标注"仅研究参考"。

## 1. 本目录当前使用的素材

| 素材 | 类型 | 来源 | 许可证 | 是否随项目发布 |
|---|---|---|---|---|
| 笔记本/平板/手机结构模型 | 程序化生成（Three.js 几何体） | 本项目 `frontend/src/three/builders.ts` | 项目自有 | 是 |
| PBR 材质参数 | 代码常量（金属度/粗糙度/自发光） | 本项目 `frontend/src/three/materials.ts` | 项目自有 | 是 |
| 界面字体 | 系统字体栈（`-apple-system` / `Segoe UI` / `PingFang SC` …） | 操作系统 | 随系统 | 否（不打包字体文件） |
| 图标 | 项目内联 SVG | 本项目 `frontend/src/components/ui/icons` | 项目自有 | 是 |

**结论：本目录没有引入任何第三方模型/贴图/HDRI**，因此不存在需要随包分发的外部许可证。

## 2. 尝试过但**未**采用的资源（含原因）

| 资源 | 预期用途 | 结果 | 原因 |
|---|---|---|---|
| Framework Laptop 13 CAD | 笔记本结构 | **未获取** | 主机二进制下载与 STEP 转换待验证，候选见下节 |
| Innerscene 平板与手机 | 平板/手机 GLB | **未获取** | 两个候选的专属发布条款见下节 |
| Phone Mockup Studio | 手机外观 | **未获取** | 未找到可访问的官方发布地址 |
| Sketchfab 公开模型 | 备选 | **未采用** | 站点可达（200），但下载需要账号令牌，且每个模型许可证不同（CC-BY / CC-BY-NC / 商用限制混在一起）。按"授权必须登记"的纪律，没有明确书面许可不下载 |
| Khronos glTF Sample Models | 管线验证 | **未采用** | GitHub 不可达；且样例里没有笔记本/手机 |

## 3. 阶段一候选及授权

【已核实】下列许可与规格来自各自发布页。当前还在资产评估阶段，具体下载字节、校验和、模型加工与结构适用性待实检。

| 设备 | 首选资产与授权 | 谱系与边界 | 官方维修参考 |
|---|---|---|---|
| 手机 | [Tevy Smartphone v1](https://tevy.dev/models/smartphone)，CC0 1.0，发布页列 895 KB / 24,228 三角面。备选 [Innerscene Compact Phone](https://www.innerscene.com/tools/library/3d-parts/compact-phone-5347b30a)，该条目 CC0，原始 GLB 10.3 MB。 | 可筛外壳比例与外观。内部按一家厂商资料确定拓扑，由项目独立制作，仍标为通用示意。 | [Fairphone 5 维修与回收说明](https://www.fairphone.com/resources/pdf/Fairphone-5_-Information-on-how-to-repair-and-recycle.pdf) · [iPhone 15 维修手册](https://support.apple.com/en-us/104900) |
| 平板 | [Tevy Tablet Computer v1](https://tevy.dev/models/tablet-computer)，CC0 1.0，发布页列 1.6 MB / 34,501 三角面。备选 [Innerscene 8 in Tablet](https://www.innerscene.com/tools/library/3d-parts/8-in-tablet-39a80e1d)，该条目 CC0，原始 GLB 9.1 MB。 | 外壳候选，需要核实支架能否单独移除。内部空间和电池/扬声器布局依维修资料重建。 | [iPad Air 维修手册](https://support.apple.com/en-ie/122091) |
| 笔记本 | [Framework Laptop 13 Classic CAD](https://github.com/FrameworkComputer/Framework-Laptop-13)，官方 STEP 20.3 MB，[CC BY 4.0](https://github.com/FrameworkComputer/Framework-Laptop-13/blob/main/LICENSE)。 | 核查 CAD 实际包含的模块和代际。STEP 经 FreeCAD 等做曲面网格转换，再由 Blender 整理部件层级。改编或再分发保留作者、许可证链接、来源和修改说明。 | [Framework 主板维修](https://guides.frame.work/Guide/Mainboard/283) |

维修文档仅作为外链研究资料。入库前对实际来源包逐项核对网格、贴图与商标，记录版本与 SHA-256。CC0 候选仍保留来源，便于变更后复核。

## 4. 如果后续引入外部模型，登记模板

```
| <文件名> | <类型> | <作者/站点 URL> | <许可证全名 + 版本> | <是否允许商用/改编/再分发> | <登记人> <日期> |
```

要求：
1. 许可证必须能指向**原始授权页**（不是二手转载页）；
2. GPL/AGPL 模型只能借鉴比例与拆解顺序，**不得**把几何/贴图直接并入本项目；
3. CC-BY 必须在本文件与产品"关于"页同时署名；
4. 单个 GLB ≤ 8 MB（Draco 后），超限需在该模型 README 说明原因。
