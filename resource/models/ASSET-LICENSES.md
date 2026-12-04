# 第三方素材授权登记（resource/models）

> 规则（`resource/README.md`）：**先登记、再入库**；授权不明的素材只能放 `references/` 且标注"仅研究参考"。

## 1. 阶段二设备资产

三类装配使用通用结构标签。厂商维修文档仅作结构研究，原文、照片、商标和原始资产均存放在本地研究目录。加工和发布方式见 [模型生产](README.md)。

| 形态 | 来源和授权 | 发布内容和修改 |
|---|---|---|
| 手机 | [Tevy Smartphone v1 LOD0](https://tevy.dev/models/smartphone)，[CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)。源 SHA-256 `9f9c02d87206947a692e5a66c7b8f66fe3bdbd44f345d5ac5af540b9500b75a1` | Blender 保留外壳与盖玻璃，清除源贴图，重建 11 个可选部件及全部材质。内部结构参考 [iPhone 15 维修手册](https://support.apple.com/en-us/104900)。 |
| 平板 | [Tevy Tablet Computer v1 LOD0](https://tevy.dev/models/tablet-computer)，[CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)。源 SHA-256 `b734c094c50af997a99d43f4c4a928e0912a77c4014a04f46d02cd94fb363ee6` | Blender 去除桌面支架，归位大尺寸外壳并制作 8 个可选部件。内部结构参考 [iPad Air 维修手册](https://support.apple.com/en-ie/122091)。 |
| 笔记本 | [Framework Computer Laptop 13 Classic CAD](https://github.com/FrameworkComputer/Framework-Laptop-13/tree/9680262347b80efe2314673bf1f26eb955165fca)，[原始许可](https://github.com/FrameworkComputer/Framework-Laptop-13/blob/9680262347b80efe2314673bf1f26eb955165fca/LICENSE) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。主 STEP SHA-256 `19778e9a7c8f229451922b42717647c7cf9f4a7ef05a09a36c368d4480127f31` | 配套 [官方电池 STEP](https://github.com/FrameworkComputer/Framework-Laptop-13/blob/9680262347b80efe2314673bf1f26eb955165fca/Battery/FWKNAQ9_G01_20210911.stp) 的 SHA-256 为 `1c8ae3b3026c64a1473c2c2662f0746a3734c47cd318c80a08695ccbb065f1c9`。Open CASCADE 曲面三角化，Blender 整理装配与材质并补足内部部件。Framework 13 维修图为单风扇，本项目的双风扇布局属于通用示意。界面随装配体展示作者、许可证与改编说明。维修结构参考 [Framework Laptop 13 主板更换](https://guides.frame.work/Guide/Mainboard%2BReplacement%2Bfor%2BFramework%2BLaptop%2B13/79)。 |
| 环境与材质 | Three.js `RoomEnvironment`（项目原依赖，MIT），自制 Blender PBR 材质 | 实时 IBL，使用原有方向光和阴影，源 GLB 的纹理不随阶段二衍生文件分发。 |

## 2. 工程件升级（T-P729）

| 交付 GLB | 工程来源与授权 | 加工与取舍 |
|---|---|---|
| `laptop-generic-v2.glb` | Framework Computer Inc. [Expansion Bay](https://github.com/FrameworkComputer/ExpansionBay#license) 和原 Laptop 13 CAD，[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。扩展舱 STEP SHA-256 `7af1923fe53b15d5f62104b489216209be18359aa6ec53d9bb2d3e5193c316c4`。 | 提取 `UMA_FAN_1202_ASM` 第一处复合体的罩壳、出风口、叶轮基体、插座和减振件。右侧基体镜像左侧。剖去叶轮基体的闭合上缘，补按该尺寸制作的扫掠叶片；热管、鳍片和主板接口为通用示意，参考 [Framework 散热器更换资料](https://guides.frame.work/Guide/Heatsink%2Band%2BFan%2BReplacement%2BGuide/84)。 |
| `tablet-generic-v2.glb` | Penk Chen，[CutiePi enclosure](https://github.com/cutiepi-io/cutiepi-enclosure/tree/33b5b9ca5defda585becf66d2e1f2cc026b413a5)，[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)。STEP SHA-256 `117a1c5b6d9616bb8cce23813b073089427721045c28499db7ff20f85060d787`。 | 提取中框、后盖、电芯、屏组件、主板和 CM4、扬声器、USB-C 与摄像头。裁剪 STEP 中展开的屏幕排线，补折返排线、盖玻璃、扬声器振膜与接口载板。完整衍生 GLB 按 CC BY-SA 4.0 分发，文件内置署名、来源和许可。 |
| `phone-generic-v2.glb` | 继续使用 [Tevy Smartphone](https://tevy.dev/models/smartphone) 的 [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) 外部网格。Purism [拆解指南](https://docs.puri.sm/Hardware/Librem_5/Maintenance/Disassembly.html)和[实物照片](https://puri.sm/posts/librem-5-update-fresh-dogwood-pictures/)用于结构研究。 | 主板屏蔽罩、镜筒、尾插板和排线由项目建模。保留通用外壳与部件 ID。Purism [发布公告](https://puri.sm/posts/purism-releases-step-file-for-librem-5/)已定位，公告下的网站内容授权未明确覆盖外链的 STEP 文件。取得文件对应的再分发许可后再加工。 |

## 3. 候选与限制

Librem 5 的 STEP 已由用户提供并实际导入。该文件的许可依据、专业替代品和网页发布决定见 [手机资产发布核验](phone-release-review.md)。

阶段一候选继续保存在 [阶段一报告](../../docs/maintenance/product-stage-1.md)。Innerscene 候选曾确认两个单条目为 CC0。本轮采用可核验体积与固定版本的 Tevy 外壳。Sketchfab 的不同条目下载与分发权限需分别确认。本轮使用的笔记本装配含重建部件，需以实际机型维修资料核对位置、数量及拆装顺序。

## 4. 如果后续引入外部模型，登记模板

```
| <文件名> | <类型> | <作者/站点 URL> | <许可证全名 + 版本> | <是否允许商用/改编/再分发> | <登记人> <日期> |
```

要求：
1. 许可证必须能指向**原始授权页**（不是二手转载页）；
2. GPL/AGPL 模型只能借鉴比例与拆解顺序，**不得**把几何/贴图直接并入本项目；
3. CC-BY 必须在本文件与产品"关于"页同时署名；
4. 单个交付 GLB ≤ 8 MB，超限需在该模型 README 说明原因。
