# ADR-0093 · 设备资产离线生产与发布

- **Status** Accepted
- **Date** 2026-11-26
- **Task** `T-P722`

【已核实】手机和平板以已授权的高精度外壳作为输入。笔记本的官方 STEP 需要可靠的曲面三角化。采用 Blender 4.5.15 LTS 和 Open CASCADE 的定版 Python 包处理装配，使用 glTF Transform 及 Khronos Validator 建立输出门禁。这些工具在独立的开发目录使用，发布包只携带处理后的 GLB。运行期复用 Three.js 和 GSAP。

【已核实】Windows FreeCAD 可移植压缩包曾尝试解包，未作为最终流水线。独立 OCP Python wheel 可以按固定源校验、装配路径选择和确定的离散参数调用，降低现场 GUI 和中间格式的依赖。经 Blender 加工后用标准 `KHR_mesh_quantization`，保留稳定 ID 并减少 GLB 体积。来源、许可、工具版本和操作入口见[资产生产](../../resource/models/README.md)。

【推断】将程序几何作为缺失 GLB 的替代品会掩盖视觉质量变化。改用已有部件清单、说明和诊断能力作为二维降级。若未来移除资产发布管线，先核对离线环境的部件数据读写及界面可用性。
