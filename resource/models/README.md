# 三维设备资产生产

当前网页加载三套 `generic-v2` 通用装配体。来源、版本、许可和修改见 [资产登记](ASSET-LICENSES.md)。生产或验收前将处理后的 GLB 放入 `frontend/public/assets/repair-models/`，由 Vite 复制给发布包。GLB、原始 CAD 和 Blender 工程保存在本地忽略目录。资源缺失时可继续使用二维部件清单、记录和诊断草稿。

发布三维资产时，从仓库根运行 `npm --prefix frontend run build:release`。命令检查三套 GLB 的版本、文件头和体积，再验证它们已进入构建目录。

## 复现 v1 基础资产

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

## 复现 v2 工程件

沿用上一节的工具和 `$models`、`$tools`、`$out`。将登记过的两份新增 STEP 放在 `$models`，命名为 `laptop-Framework.step` 和 `tablet-CutiePi.step`。先按许可证登记核验源文件，再运行以下命令。

```powershell
python tools/models/extract-engineering.py "$models/laptop-Framework.step" 7af1923fe53b15d5f62104b489216209be18359aa6ec53d9bb2d3e5193c316c4 --recipe tools/models/framework-fan-pieces.json --output "$models/framework-fan.json"
python tools/models/extract-engineering.py "$models/tablet-CutiePi.step" 117a1c5b6d9616bb8cce23813b073089427721045c28499db7ff20f85060d787 --recipe tools/models/cutiepi-pieces.json --output "$models/cutiepi.json"
$cad = @{ laptop = 'framework-fan'; tablet = 'cutiepi' }
$cli = "$tools/node_modules/@gltf-transform/cli/bin/cli.js"
foreach ($kind in @('laptop', 'phone', 'tablet')) {
  $options = @('--blend', "$models/$kind-generic-v2.blend")
  if ($cad.ContainsKey($kind)) { $options += @('--cad', "$models/$($cad[$kind]).json") }
  blender -b --python-exit-code 1 --python tools/models/upgrade-assemblies.py -- $kind "$out/$kind-generic-v1.glb" "$models/$kind-upgraded.glb" @options
  $mesh = "$models/$kind-upgraded.glb"
  if ($kind -eq 'tablet') {
    $mesh = "$models/tablet-reduced.glb"
    node $cli simplify "$models/tablet-upgraded.glb" $mesh --ratio 0.56 --error 0.0015
  }
  node $cli quantize $mesh "$models/$kind-quantized.glb" --quantize-position 16 --quantize-normal 12
  if ($cad.ContainsKey($kind)) {
    node $cli meshopt "$models/$kind-quantized.glb" "$out/$kind-generic-v2.glb" --level medium
  } else {
    Copy-Item "$models/$kind-quantized.glb" "$out/$kind-generic-v2.glb"
  }
}
node tools/models/verify-models.mjs $tools "$out/phone-generic-v2.glb" "$out/tablet-generic-v2.glb" "$out/laptop-generic-v2.glb"
```

平板和笔记本使用 Three.js 已提供的 Meshopt 解码器。Khronos 检查器无法检查该扩展的压缩内容，真实浏览器走查须确认解码后能加载、拆解和点选。

## 浏览器门禁

在 `frontend` 下设 `VITE_ENABLE_MODEL_LAB=1` 执行构建，在隔离的 loopback 地址启动 Vite 预览。生产构建保持实验台关闭。

```powershell
node tools/models/browser-review.mjs http://127.0.0.1:15179 _logs/model-review
```

检查三种装配的正背侧、分层与展开、核心部件聚焦、部件数、WebGL 绘制及缺失时的二维部件清单。每个 GLB 的体积门槛为 8 MB，Khronos 检查要求 0 错误和 0 警告。实际工单和设备档案另用下列命令走查，两个预览都需指向同一隔离数据库，复用同一个样本文件。测试登录密码通过环境变量 `WXXM_DEV_PASSWORD` 提供。

```powershell
node tools/models/repair-entry-review.mjs http://127.0.0.1:15231 _logs/asset-upgrade/before _logs/asset-upgrade/samples.json
node tools/models/repair-entry-review.mjs http://127.0.0.1:15234 _logs/asset-upgrade/final _logs/asset-upgrade/samples.json v2
```
