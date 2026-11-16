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
| Framework Laptop 13 CAD（frame.work / GitHub `FrameComputer`） | 笔记本真实结构 | **未获取** | `frame.work`、`github.com`、`raw.githubusercontent.com` 连接超时（curl 000）；本机无 Blender/FreeCAD，拿到 STEP 也无法转 GLB |
| innerscene Tablet / Phone（innerscene.com） | 平板/手机 GLB | **未获取** | 域名不可达（000）；且其许可为商用授权，需购买 |
| Phone Mockup Studio | 手机外观 | **未获取** | 未找到可访问的官方发布地址 |
| Sketchfab 公开模型 | 备选 | **未采用** | 站点可达（200），但下载需要账号令牌，且每个模型许可证不同（CC-BY / CC-BY-NC / 商用限制混在一起）。按"授权必须登记"的纪律，没有明确书面许可不下载 |
| Khronos glTF Sample Models | 管线验证 | **未采用** | GitHub 不可达；且样例里没有笔记本/手机 |

## 3. 如果后续引入外部模型，登记模板

```
| <文件名> | <类型> | <作者/站点 URL> | <许可证全名 + 版本> | <是否允许商用/改编/再分发> | <登记人> <日期> |
```

要求：
1. 许可证必须能指向**原始授权页**（不是二手转载页）；
2. GPL/AGPL 模型只能借鉴比例与拆解顺序，**不得**把几何/贴图直接并入本项目；
3. CC-BY 必须在本文件与产品"关于"页同时署名；
4. 单个 GLB ≤ 8 MB（Draco 后），超限需在该模型 README 说明原因。
