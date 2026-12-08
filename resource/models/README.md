# 三维设备资产生产

当前网页使用 [资产版本锁](../../tools/release/asset-active.lock.json) 指定的内容哈希 URL、GLB 根名与生产修订号；当前 RC1 候选三类为 v4。稳定部件 ID 不随文件版本变化。实际 GLB 和 Blender 工程留在忽略目录，来源与许可见[资产登记](ASSET-LICENSES.md)。资源不可用时可继续使用二维部件清单、故障记录和诊断草稿。

发布前按[恢复说明](../../tools/release/README.md)安装锁定资产，再运行 `npm --prefix frontend run build:release`，验证请求文件、元数据、哈希、完整部件和构建产物。v4 未达到商业参考图绝对标准，只是候选，历史 v3 仍保留。

## v4 候选加工与校验

- 手机：`tools/models/v4-phone.py` 基于 editable v3 .blend（`--output-dir`），新增原创建模、PCB 贴图和修正 UV 通道；不是厂商原始网表。
- 平板：`tools/models/v4-tablet.py -- --work <work>` 使用既有 CutiePi 真 CAM/SMT、CAD 和共享 KiCad 组件，修改贴图与电池切线导出。
- 笔记本：`tools/models/v4-laptop.py -- <v3.blend> <output>` 重用 Framework CAD 和同一 KiCad 9.0.0 package 库。
- 导出后量化、裁剪与可选 Meshopt（当前三类加载器均支持），用 `verify-models.mjs` 检验；实际 Blender 重导入和独立目视通过后，`node tools/models/stage-v4.mjs <输出目录> <phone.glb> <tablet.glb> <laptop.glb>` 生成真实 v4 元数据，不改业务 ID 或原文件。
- 当前三类候选重导入与 SHA-256 验证通过，绝对视觉门禁仍未通过；详见本轮 journal 与资产锁。

## 历史 v3 可复现生产与回退（兼容 v2 根名，不是当前加载方式）

本轮 Blender 4.5.17 LTS + 既有 glTF Transform 4.5.1/OCP 工具。先按 [共享封装管线](../../tools/models/v3-components/README.md) 下载固定 KiCad 9.0.0 源件并生成 `meshes.json`、验证 STEP/WRL。保留旧 v2 装配源；平板按 [真实 PCB/CAD 生产手册](../../tools/models/v3-tablet/README.md) 处理 Gerber、SMT 坐标及 CAD。手机、笔记本在仓库根的示例命令如下（需已准备 v2 基线及共享组件）。

```powershell
$out = '_logs/model-v3'
$cli = '_logs/product-stage1/gltf-tools/node_modules/@gltf-transform/cli/bin/cli.js'
blender -b --factory-startup --python-exit-code 1 --python tools/models/v3-phone.py -- --input "$out/baseline-assets/phone-generic-v2.glb" --output-dir "$out/phone" --require-components
node $cli quantize "$out/phone/phone-generic-v3-raw.glb" "$out/phone/phone-generic-v3.glb" --quantize-position 16 --quantize-normal 12
blender -b --factory-startup --python-exit-code 1 --python tools/models/v3-laptop.py -- _logs/asset-upgrade/final-assets/laptop-generic-v2.blend "$out/laptop"
node $cli quantize "$out/laptop/laptop-generic-v3-full.glb" "$out/laptop/laptop-quant.glb" --quantize-position 16 --quantize-normal 12
node $cli meshopt "$out/laptop/laptop-quant.glb" "$out/laptop/laptop-generic-v3.glb" --level medium
```

历史 v3 手机加载器不启用 MeshoptDecoder，故只量化不使用 meshopt。渲染和独立 QA 通过相对质量门禁后，先 `check` 生成兼容资产，再验证，确认后 `activate`，不覆盖最初的 v2 字节备份。

```powershell
foreach ($kind in @('phone','tablet','laptop')) {
  node tools/models/stage-v3.mjs $kind "$out/$kind/$kind-generic-v3.glb" $out check
  node tools/models/verify-models.mjs _logs/product-stage1/gltf-tools "$out/staged/$kind-generic-v2.glb"
  # 仅在独立视觉审核及真实浏览器验证后执行 activate
  node tools/models/stage-v3.mjs $kind "$out/$kind/$kind-generic-v3.glb" $out activate
}
node tools/models/check-release.mjs frontend/public/assets/repair-models
```

回退：将 `_logs/model-v3/baseline-assets/{kind}-generic-v2.glb` 恢复至原 public 资源路径后重新构建。署名随 GLB 元数据和 `NOTICE-v3.txt` 公开，业务面板有资产许可入口。当时 `deviceAssets.ts` 文件写权限受限，故历史 v3 保留旧 URL；RC1 独立工作区已引入版本锁和内容哈希 URL。三类进一步改善仍不等同商业参考照片的完全还原。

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
