# 手机三维资产发布核验

2026-12-04 · T-P729

## Librem 5 原件与导入

【已核实】Purism 于 2024-09-23 公布 Librem 5 STEP。本轮实际导入用户提供的 `librem-5-source.tar.xz` 中的 `librem-5.step`，155 MB，SHA-256 为 `84e629e341cffc8f964d8c1c4dd610c72ec84766e7b93e7727279184290f81eb`。STEP 头记录 2024-09-18、Ondsel 与 Open CASCADE STEP 7.7。样本归档的 `SOURCE.txt` 记录官方发布页、仓库 README 和 STEP 地址。当前访问官方仓库返回 403，无法独立核对提交号或该版本的 README、LICENSE。STEP 文件头未附许可证声明。[Purism 公告](https://puri.sm/posts/purism-releases-step-file-for-librem-5/) · [官方 STEP 路径](https://source.puri.sm/Librem5/3D_designs/-/blob/master/Librem5-Chassis/librem-5.step)

【已核实】Open CASCADE XCAF 读取到 1,446 个有边界的装配节点，含电子元件和重复件。独立几何有显示总成 `LIBREM5_LCM001`、主板 `LIBREM5_MAIN_V102_20200903`、前后摄像头、扬声器件和 USB 子板 `LIBREM5_USBBOARD_V106`。电芯节点 `DIANXIN_10` 可与外框和后盖分离，`LIBREM5_SK_FPC` 是独立排线。对其中 18 件做了本地三角化和 Blender 分件渲染。网页材质、节点精简、各部件拆解位移仍需加工。原件、导入记录及研究渲染保存在本机忽略目录 `_logs/librem-review/`。

## 许可

归档的 `SOURCE.txt` 指认 GPLv3+，附带 `LICENSE.txt` 为 GPL 第 3 版正文。公告证明已发布 STEP，附件对应提交及许可声明还需权利方确认。以下 GPL 条件以确认这份 STEP 适用该许可为前提。

| 用法 | 判断 |
|---|---|
| 本地修改、三角化和格式转换 | GPL 一般允许私下修改。此次导入、分件和本地技术评估不涉及项目分发。 |
| 将原始 STEP 放入公开仓库 | GPL 通常允许在保留版权、许可和免责声明并附许可证的条件下分发原件。wxxm 当前规则限制直接并入 GPL 几何，155 MB 原件也超出项目资产入库要求。原件留在忽略目录。 |
| 让转换后的 GLB 随网站公开下载 | 浏览器取得 GLB 即获得模型文件。若按 GPL 分发转换成果，需标明改动、保留适用版权与许可，并提供对应的可编辑源及生成所需材料。当前项目规则下不能合入该几何。可由权利方另行授予适用于公开可取得 GLB 的许可。 |

## 候选与发布决定

| 候选 | 结构与分发判断 |
|---|---|
| Librem 5 | 已导入的工程基准，内部完整度达到筛选要求。发布受当前项目规则及许可证据限制。 |
| Galaxy S26 disassembled · TurboSquid 2657032 | 作者列出独立主副板、电池、前后摄像头、排线、扬声器和分件控制，潜在结构候选。未取得可导入样本。标准条款限制公开提供可取得的开放格式模型，额外 WebGL 用途需事前批准。[资产页](https://www.turbosquid.com/FullPreview/2657032) · [许可](https://www.turbosquid.com/licensing) |
| Flagship Smartphone Internals · TurboSquid 2544600 | 作者展示分件和 Blender 工程，涵盖屏幕、摄像头、接口、扬声器、排线等。未取得样本或额外授权，无法和 Librem 5 做实际网页对比。[资产页](https://www.turbosquid.com/FullPreview/2544600) |
| Premium Smartphone Internal Hardware Teardown · CGTrader | 提供内部组件渲染，未实测分件或实时材质。Royalty Free 的一般条款要求第三方无法单独取回模型，现有 Three.js 直接加载 GLB 的方式需另行授权。[资产页](https://www.cgtrader.com/3d-models/electronics/phone/premium-smartphone-internal-hardware-teardown-exploded) · [官方条款说明](https://help.cgtrader.com/hc/en-us/articles/360015122437-Can-I-commercially-use-a-free-model) |

本轮保留 `phone-generic-v2.glb`。其 Tevy CC0 外壳及项目自制内部件继续按[资产登记](ASSET-LICENSES.md)发布。拆解与结构观感低于 Librem 5 工程基准，差距集中在主板真实元件、固定件和排线走线。未找到同时满足授权要求、实际可导入、且网页效果至少一项明显优于 Librem 5 的替代品。

## 网页验收

【已核实】用同一组隔离工单与设备档案、Edge 157、1440×900、浅色和减动，在原预览与发布构建各验收三类 × 两入口。每组 6 处成功装配、爆炸、键盘选中、隔离部件与复位，6 处模拟请求失败显示提示且二维部件可选，axe 0 违规，页面脚本 0 报错。手机发布包为 2,251,076 字节，11 个部件，58 个网格，77,845 个三角面。发布构建手机装配就绪单次采样为工单 657 ms、档案 241 ms，档案访问命中浏览器缓存。截图保留相同视角与内部特写，前后使用同一已授权模型，变化是构建检查与可复现验证。证据见本机忽略目录 `_logs/t-p731-assets/`。发布构建检查三套 GLB 的版本、头部和体积，并核对产物目录。空资产目录触发明确失败。

## Purism 授权询问草稿

建议收件人从 [Purism 联系页](https://wiki.puri.sm/about/contact.html) 选择产品支持，转机械设计授权负责人。

**Subject: Permission to publish an adapted Librem 5 CAD model in a browser repair viewer**

Hello Purism team,

I am building a web-based repair and warranty tracking platform with a generic interactive phone assembly. I would like to use parts from the Librem 5 STEP published in September 2024. The copy we evaluated is named `librem-5.step`, with SHA-256 `84e629e341cffc8f964d8c1c4dd610c72ec84766e7b93e7727279184290f81eb`.

Could you point me to the exact source revision and its licensing notice, including any third-party parts or exclusions? Our copy is accompanied by a note identifying GPLv3 or later. Could Purism grant a separate license such as CC BY 4.0, or written permission, to simplify and re-materialize selected parts, convert them to glTF/GLB, and serve that GLB publicly from a website where users can retrieve the file? We do not need to host the original STEP if linking to your source is sufficient.

Please let me know what attribution, change notices, license text, source files, and trademark restrictions you would require. We can credit Purism and describe exactly which geometry was adapted.

Thank you.
