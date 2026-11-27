# 三维设备资产生产

使用三套独立的通用装配体。来源、版本、许可和修改见 [资产登记](ASSET-LICENSES.md)。手机和平板保留 Tevy 外壳，内部依维修公开资料重建。笔记本采用 Framework Laptop 13 CAD 的外壳、键盘、屏幕、转轴和电芯，并补画通用内部组件。生产或验收时需将处理后的 GLB 放入 `frontend/public/assets/repair-models/`，由 Vite 复制给发布包。本地 GLB、源文件和 .blend 留在忽略目录。资源缺失时，工单仍可使用二维部件清单、选中、记录和诊断草稿。

## 复现

以下命令从仓库根目录执行。准备 Blender 4.5.15 LTS（GPL）、Node 和 Python 3.12。曲面转换工具 [OCP 定版包](https://pypi.org/project/cadquery-ocp-novtk/8.0.1.1.0/) 的 Python 包为 Apache-2.0，仅用于离线建模。按资产登记下载四份固定源文件并分别命名为 `phone-tevy-v1.glb`、`tablet-tevy-v1.glb`、`framework-13-classic.stp`、`framework-13-battery.stp`，置于工作目录 `_logs/model-build/`。两个 Tevy 下载地址以其页面的 Pinned v1 LOD0 为准，两个 STEP 取官方固定提交。加工脚本在使用之前校验原件 SHA-256。

```powershell
$models = '_logs/model-build'
$tools = '_logs/model-tools'
$out = 'frontend/public/assets/repair-models'
npm install --prefix $tools @gltf-transform/cli@4.5.1 gltf-validator@2.0.0-dev.3.10
python -m pip install --only-binary=:all: --target "$tools/ocp" cadquery-ocp-novtk==8.0.1.1.0
$env:PYTHONPATH = (Resolve-Path "$tools/ocp").Path
foreach ($kind in @('phone','tablet')) {
  node tools/models/prepare-source.mjs $tools $kind "$models/$kind-tevy-v1.glb" "$models/$kind-decoded.glb"
  blender -b --python-exit-code 1 --python tools/models/build-mobile.py -- --kind $kind --input "$models/$kind-decoded.glb" --output "$models/$kind-full.glb" --blend "$models/$kind.blend"
}
python tools/models/extract-laptop.py "$models/framework-13-classic.stp" "$models/framework-13-battery.stp" "$models/laptop-cad.json"
blender -b --python-exit-code 1 --python tools/models/build-laptop.py -- --cad "$models/laptop-cad.json" --output "$models/laptop-full.glb" --blend "$models/laptop.blend"
foreach ($kind in @('phone','tablet')) {
  node "$tools/node_modules/@gltf-transform/cli/bin/cli.js" quantize "$models/$kind-full.glb" "$out/$kind-generic-v1.glb" --quantize-position 16 --quantize-normal 12
}
node "$tools/node_modules/@gltf-transform/cli/bin/cli.js" quantize "$models/laptop-full.glb" "$out/laptop-generic-v1.glb" --quantize-position 14 --quantize-normal 10 --quantization-volume scene
node tools/models/verify-models.mjs $tools "$out/phone-generic-v1.glb" "$out/tablet-generic-v1.glb" "$out/laptop-generic-v1.glb"
```

Three.js 按当前设备形态加载 GLB，不同形态保留独立的部件层级和拆解位移。GLB 米制 Y-up，加载器统一转换成视口的厘米。一级稳定部件 ID 对应目录及工单故障记录。配件入口按部件名称导航到可访问的库存搜索，配件与具体机型的兼容关系需人工确认。

## 浏览器门禁

在 `frontend` 下设 `VITE_ENABLE_MODEL_LAB=1` 执行构建，在隔离的 loopback 地址启动 Vite 预览。生产构建保持实验台关闭。

```powershell
node tools/models/browser-review.mjs http://127.0.0.1:15179 _logs/model-review
```

检查三种装配的正背侧、分层与展开、核心部件聚焦、部件数、WebGL 绘制及缺失时的二维部件清单。每个 GLB 的体积门槛为 8 MB，Khronos 检查要求 0 错误和 0 警告。浏览器截图还需人工评审装配、材质、遮挡和可读性。诊断、配件和范围验证使用隔离工单流程。
