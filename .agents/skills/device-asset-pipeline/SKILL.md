---
name: device-asset-pipeline
description: Use for wxxm phone, tablet, and laptop 3D asset intake, Blender preparation, GLB export and validation, Three.js interaction, or work-order fault-part linkage.
---

# 设备资产生产与验收

1. 先读取 [资产登记](../../../resource/models/ASSET-LICENSES.md) 与 [设备路线](../../../docs/design/23-3d-roadmap.md)。确认资产版本、来源、作者、可改编与再分发范围、依赖贴图授权、校验和及适用型号，再下载或加工。仅用于结构核对的手册保持外链。没有可信型号资料时使用通用示意标签。
2. Blender 以物理尺度整理可辨识的外壳和内部模块，规范相对轴和拆解枢轴、厚度、间隙、材质。GLB 采用 +Y 向上。保持稳定的节点到 `componentId` 映射，写明版本、来源、拆解阶段与位移。优化后重新检查节点、材质和贴图，验证器应为零错误，警告逐项记录。
3. 优先复用 `frontend/src/three/DeviceScene.ts` 的相机、拾取、GSAP 拆解和工单部件事件。以模型取得入口兼容现有设备和 2D，异步加载失败或 WebGL 丢失时保留用户操作。切换、退出与静止时处理 RAF、材质、纹理、几何和上下文资源，测试连续卸载。
4. `order_fault_part` 的结构部件键与库存 `part.id` 各有含义。服务端按真实工单型号、阶段和权限校验标记，已有历史键保留解释。风险点用明确的兼容目录闭合，未知型号/SKU 继续显示可读证据，选取和草稿不产生库存动作。
5. 手机样板先验收组装正侧背、拆解 0/25/50/75/100% 与反向复位、部件选取和聚焦、触屏与键盘、真实工单回读、2D 与减动。记录大小、首帧、帧时、绘制次数与资产释放。达到阶段预算后再推广同一管线至平板与笔记本。
