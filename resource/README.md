# resource/ · 设备模型与视觉素材

本目录存放**对外可见的视觉资产**：3D 模型、贴图、二维结构图、参考素材与演示媒体。
代码不放在这里；这里的东西也不应该被代码"就地生成"——生成物请写到 `frontend/public/` 或构建缓存。

## 目录约定

| 目录 | 放什么 | 不放什么 |
|---|---|---|
| `models/<形态>/` | 设备模型：`raw/`（原始 CAD/GLB）、`processed/`（可加载的压缩 GLB）、`README.md`（建模说明） | 贴图（放 `textures/`）、截图（放 `media/`） |
| `textures/` | 共享 HDR 环境、法线、AO、噪声等通用贴图 | 某台设备专属的贴图（随模型放 `models/<形态>/`） |
| `illustrations/` | 二维结构示意图（SVG），当前前端 `src/assets/device-graph/` 的母版可放这里 | 截图、位图照片 |
| `references/` | 拆机参照、公开资料、第三方素材（**必须登记授权**） | 授权不明的素材 |
| `media/` | 演示视频、动图、汇报用渲染图 | 测试截图（放 `docs/test/screenshots/`） |

## 三条硬规则

1. **原始件不许丢**：交付的 `.glb` 必须能追溯到 `raw/` 里的源文件或生成脚本，否则模型无法维护。
2. **授权必须登记**：任何第三方模型/贴图，先写 `models/ASSET-LICENSES.md` 再入库；
   授权不明的素材只能放 `references/` 并标注"仅研究参考，不得随项目发布"。
3. **体积要克制**：单个 GLB 目标 ≤ 8 MB（Draco 压缩后）；超过就要拆件或降面，
   并在该模型的 `README.md` 写明原因。**不引入 Git LFS**，除非单文件稳定超过 20 MB 且无法拆分。

## 命名

```
resource/models/<形态>/processed/<modelId>-<version>.glb
例：resource/models/tablet/processed/tablet-generic-v1.glb
```

`modelId` 与前端 `DeviceModelRegistry` 中的 `modelId` 必须一致；`version` 变更表示几何或材质变了，
部件 ID 语义不变（与 `device-graph` 的 `resourceVersion` 同一套纪律）。
