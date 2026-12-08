# 共享电子封装与 PCB 可视化管线

## 资产来源与约束

【已核实】原始几何全部来自 KiCad 官方 `kicad-packages3D` 9.0.0；13 个封装的 STEP 和同源 WRL 各 13 份，下载地址、文件长度、SHA-256 见 `source-lock.json`。未用营销页面图片代替实际模型。

- 官方[许可页](https://www.kicad.org/libraries/license/)和 9.0.0 仓库的 `LICENSE.md`：CC BY-SA 4.0，电子设计和从该电子设计生成的文件存在专门豁免；重新分发封装库本身（包括改编库）仍须依照 CC BY-SA 4.0。官方授权文档原件 `KiCad-LICENSE.md` 与源码标签一致（SHA-256 `45d2bce75e5a4208f5afb01b8fb2c406e700371c4fe2b5f5cd5c443d46db4d8f`）。
- 封装数据作者为 KiCad 库贡献者。设备 GLB 使用对应的实体电子设计视觉表达，并应在产品资产登记中保留来源；单独复用的第三方几何库不随应用源码发布。若分发几何集合，须随附授权与署名。
- 这里保存的是加工工具、明确来源锁和测试放置文件；下载的 STEP、WRL、缓存和生成的可编辑 Blender、GLB 均在 `_logs/model-v3/components` 忽略目录。
- 封装库不是机型级 BOM，不自动声称某颗通用封装适用于某一真机。手机/平板/笔记本使用经独立布局核对的复用封装，仍标注通用结构示意。

## 从零复现

以下命令从仓库根运行，使用 Python 3.12 和既有许可审查通过的 OCP 8.0.1.1.0 工具，加工及渲染使用 Blender 4.5 LTS：

```powershell
$dir = '_logs/model-v3/components'
python tools/models/v3-components/fetch_kicad.py $dir
python tools/models/v3-components/convert_wrl.py $dir
# 将 PYTHONPATH 设为项目现有 cadquery-ocp-novtk==8.0.1.1.0 安装目录
# 例如本机 _logs/product-stage2/models/tools/ocp
python tools/models/v3-components/verify_step.py $dir
blender -b --factory-startup --python-exit-code 1 --python tools/models/v3-components/build_component_review.py -- tools/models/v3-components/placement-fixture.kicad_pcb $dir
```

转换器对源哈希、VRML 网格完整性、索引和几何做检查；输出按源颜色/material 分批的毫米三角网格，去除焊接后重复/零面积三角面。Open CASCADE 独立从 STEP 导入曲面三角化，并与对应 WRL 比对 xyz 边界，无需为每块板手工创建简单立方体。

## Blender 装配复用接口

```python
import sys
sys.path.insert(0, 'tools/models/v3-components')
from pcb_components import add_to_assembly, mesh_geometry, package_bounds, packages

# assembly 是既有 mobile.Assembly 或 LaptopPart，先实例化，最后 finish()
add_to_assembly(assembly, 'QFN32', x=18, depth=-4, height=2.5, rotation=90)
add_to_assembly(assembly, 'R0603', x=22.5, depth=-3, height=2.5)
```

所有坐标单位为 mm；角度为度；默认二维中心为原点并将模型最低处贴到指定表面。真实 PCB footprint 放置文件需指定 `origin="footprint"` 保留 KiCad 原始封装坐标；其中 USB-C 的引脚/定位件可进入板厚，不应将最低点强行贴顶。`mesh_geometry` 返回未经装配变换的原生 mm xyz 网格/material 组，适合自定义轴向转换（例如反面主板）。`package_bounds` 可用于冲突和封装尺寸检查。封装拒绝未登记键，不自动换成近似立方体。

| 短名 | 实际 KiCad 封装 |
|---|---|
| R0402 / R0603 | 0402 (1005 metric) / 0603 (1608 metric) 电阻 |
| C0402 / C0603 | 0402 / 0603 电容 |
| QFN32 / QFN48 | 5×5mm 32pin / 7×7mm 48pin |
| BGA100 | 6×6mm 100 ball, 0.5mm pitch |
| USBC | GCT USB4105-xx-A 16-pin top mount |
| FPC20 / FPC30 | Hirose FH12 20 / 30 pin 0.5mm pitch |
| SOT23 | SOT-23 三引脚器件 |
| INDUCTOR | TDK SLF6025 绕线电感 |
| SMD_LED | 0603 LED |

## PCB 放置转换与证据

`board_layout.py` 解析 KiCad PCB 文件的 S-expression：矩形 Edge.Cuts、板厚、顶层 footprint 的位置/旋转/模型引用以及 F.Cu 轨迹。`build_component_review.py` 根据这些数据实际构建 FR4、阻焊、导体、KiCad 精细封装、参考位号，输出可编辑 Blender、实时渲染 GLB 和 Cycles PNG。`placement-fixture.kicad_pcb` 为原制、仅供检查三维放置流程的测试板文件，不是实际电路、不能用于生产或宣称真机真实性。真实 CutiePi 数据为 Cadence Allegro BRD + SMT 坐标/制造 Gerber，由平板资产管线独立解析并注册至 CAD PCB。

【已核实】2026-12-04：13/13 STEP 与 13/13 WRL 下载成功，13/13 OCP STEP/WRL 边界比较通过，最大误差 0.00124mm（门禁 0.10mm）。25 个 fixture 实际放置实例、45,667 个封装三角面通过 Blender Mesh.validate；USB-C 从 STEP 实际导入 6,176 个三角面作为独立隐藏参考件。Blender 4.5.17 LTS 实际导出和渲染证据：

- `_logs/model-v3/components/step-verification.json`：十三类边界/曲面三角化结果。
- `_logs/model-v3/components/component-review.json`：实际布局、放置及几何统计。
- `_logs/model-v3/components/component-review.blend`：可编辑验证场景（包含实际 STEP 导入）。
- `_logs/model-v3/components/component-review.glb`：2,870,436 bytes 的测试板实时资产，不纳入平台发布目录。Khronos glTF validator 0 error、0 warning；44 条 unused UV 信息级提示，49,704 三角面（含测试板基材及位号）、111 draw calls。
- `_logs/model-v3/components/component-review-gltf.json`：Khronos glTF validator 原始结果。
- `_logs/model-v3/components/component-review.png`：实际 1100×820 Cycles 渲染，验证 PBR 颜色、连接器引脚与封装几何。

限制：PCB 转换器目前仅支持矩形 Edge.Cuts，顶层、单一、有中性模型变换的已登记封装；其它复杂边界、背面或未映射模型显式失败，而不是伪造放置。需扩展时可以进一步使用 KiCad CLI STEP/GLB 导出或更完整的 footprint/pad/zone 解析。这里的铜轨迹是可见测试数据，未做 EDA/电气 DRC，也未解析敷铜区。
