# 设备模型资产包：版本化发布、校验和恢复

## 当前 v4 候选资产恢复与可编辑工程

`asset-active.lock.json` 与当前 v4 候选锁一致。使用本机 `_logs/rc1/release/wxxm-assets-v4-candidate.zip`，在下文 verify/install/verify-installed 命令中指定 `--lock tools/release/asset-active.lock.json`。runtime ZIP SHA-256: `0db8cd2f0d520b8bb2790d8942dff3f49378ab3134d1a45c1cfce47332820c6c`。

`wxxm-editable-v4-candidate.zip` 含三套 .blend、同源许可与 EDITABLE-MANIFEST.json；三份工程实际打开、pack_all 另存，零外链库、零缺失文件图像。ZIP 成员按 [可编辑资产锁](asset-editable-v4.lock.json) 校验字节/ SHA-256；33,204,397 字节，SHA-256 `dc5f717880f7d84bfa96dd982d57781a0f980f9935f8bd45cea0e81327c116a9`。两包作为候选发布附件，不进源码 Git 历史。绝对商业视觉未通过。

本目录只管理可发布的运行时 GLB 和许可证据；建模与加工流程见 [模型制备说明](../../resource/models/README.md)。工具仅需 Python 3.10+ 标准库，不依赖 Blender、npm、网络或旧机器绝对路径。

## 为什么单独发布

GLB 二进制不纳入 Git。运行时文件随独立 ZIP 发布，而版本锁 `asset-vN.lock.json`、工具、冻结来源/许可登记 `provenance/vN/` 纳入版本控制。请从**可信的代码版本**取得锁文件，不得使用 ZIP 中的自带清单作为唯一信任根。

| 属性 | v3 基线值 | 含义 |
|---|---|---|
| `revision` | 3 | 实际生产修订（GLB `asset.extras.productionRevision`） |
| `fileRevision` | 3 | 发布文件使用 `phone/tablet/laptop-generic-v3.glb` |
| `compatibility` | 2 | GLB 场景根节点及 `asset.extras.compatibilityName` 仍为 `*-generic-v2` |
| `review.quality` | `relative-only` | 相对迭代质量；**未认定达到商业参考图绝对水准** |

【已核实】v3 资产锁绑定三个模型各自的实际字节数、SHA-256、原始源 GLB SHA-256、根名称、生产修订、完整稳定部件 ID、版权及署名。v3 旧本地文件虽然命名为 `*-generic-v2.glb`，实际生产修订为 v3。打包时仅采用规范文件名，不修改原模型字节。

## 新机器、干净检出：安装与校验

1. 检出对应的代码版本，获取与其配套的独立模型包，例：将 `wxxm-assets-v3.zip` 放到项目根目录。RC1 本地产物路径为 `_logs/rc1/release/wxxm-assets-v3.zip`。本指南不代表 ZIP 已上传远程发布服务。
2. 项目根目录运行：

```sh
python tools/release/asset_bundle.py verify --bundle wxxm-assets-v3.zip --lock tools/release/asset-v3.lock.json
python tools/release/asset_bundle.py install --bundle wxxm-assets-v3.zip --lock tools/release/asset-v3.lock.json --dest frontend/public/assets/repair-models
python tools/release/asset_bundle.py verify-installed --asset-dir frontend/public/assets/repair-models --lock tools/release/asset-v3.lock.json
```

`VERIFY OK`、`INSTALL OK`、`INSTALLED OK` 才是正常结果。如果前端代码使用另一版本，必须取得相应版本的锁/ZIP，而不是重命名其它文件绕过校验。随后执行项目约定的发布构建及浏览器验证。

ZIP 成员是固定白名单：3 个 GLB、`NOTICE-vN.txt`、`ASSET-LICENSES.md`、`KiCad-LICENSE.md`、`source-lock.json`、`ASSET-MANIFEST.json`。其中前四个运行时文件安装到 `--dest`；完整独立包应保留，后三个来源许可文件及清单作为随附可核验证据，不复制进 Web 静态目录。包包含的是经来源登记评审可分发的派生运行时资产，并不包含上游 CAD 全库、付费模型、拆机参考图、原始工程、私密配置或临时日志。

校验对缺少文件、额外文件、重复成员、路径穿越、符号链接、压缩方法异常、CRC、SHA-256、部件 ID、外链资源、版本不一致和未评审 lock 一律拒绝，退出码非零。安装无需手动解压，不覆盖不同字节的现有文件；重复安装一致的文件是幂等的。若目标目录有冲突，先保留原目录，改用独立目录安装审查，再按对应的代码/资产版本进行回退；工具不负责删除、不自动启用回滚版本，也不自动部署。

## 维护机器：复刻 v3 发布包

若保留原来的旧命名文件、相配套的 NOTICE 和冻结来源登记：

```sh
python tools/release/asset_bundle.py pack --asset-dir frontend/public/assets/repair-models --source-file-revision 2 --lock tools/release/asset-v3.lock.json --output _logs/rc1/release/wxxm-assets-v3-repack.zip
python tools/release/asset_bundle.py verify --bundle _logs/rc1/release/wxxm-assets-v3-repack.zip --lock tools/release/asset-v3.lock.json
```

若已安装规范 v3 文件名，则去掉 `--source-file-revision 2`。输出路径必须尚不存在。已有 ZIP 不会被覆盖。v3 冻结来源记录与 NOTICE 以 LF 字节为锁定基准，不自动改变源文件（许可证文字不能为了通过 hash 而改写）。源模型、NOTICE、来源登记任一字节改变均需重新人工评审；不要重写历史锁伪造通过。

【已核实】本地 v3 发布 ZIP 的 SHA-256：`a9c07a01bb29c8755e53cab4638e39218ebf2c0bd84a428858f73af6f783e6d9`，大小 22,065,211 字节。该包已实际恢复到独立目录，并完成运行时文件校验；这不代表模型视觉绝对合格，也不替代 Web 业务、权限和功能验证。

## 后续修订（例：v4）

1. 在独立暂存目录生成三类 `*-generic-v4.glb` 与 `NOTICE-v4.txt`。真实根节点可升级为 v4，也允许显式保留与旧查看器兼容的 v2；不得把生产修订、文件修订、兼容根混为一谈。保持稳定部件 ID，GLB 资源内嵌，每个文件不超过 8,000,000 字节。
2. 冻结相应版本的逐项来源、许可证及源文件哈希登记到 `provenance/v4/`，文件名使用既有三个 provenance 名称。人工对照真实源文件、加工记录、许可证以及产出模型；不清楚可分发权限的素材不得发布。新版本不要覆盖 v3 冻结来源。
3. GLB `asset.extras` 写入真实 `productionRevision`、 `compatibilityName`、`distributionNotice`、`sourceSha256` 与 `attribution`、`componentLibrary`、`componentLicense`、`modelPurpose`，`asset.copyright` 非空。严禁从旧模型复制已失效的源哈希和署名。
4. 对实际根节点为 v4 的模型，生成仅用于盘点的草稿（保留旧根时相应调整 `--compatibility`）：

```sh
python tools/release/asset_bundle.py draft --asset-dir <候选暂存目录> --revision 4 --compatibility 4 --file-revision 4 --output <新lock草稿路径>
```

5. 逐条审查来源授权、实际源哈希、模型与独立视觉/功能评审证据；之后才允许形成正式 `asset-v4.lock.json`，明确写入 `review.distribution=reviewed-source-provenance`、`review.quality=relative-only`（只有确实绝对验收通过才可使用 `absolute-passed`）及真实 `review.evidence`。草稿本身**不具备发布资格**。按 v3 相同命令结构 `pack`、`verify`、`install`，改为新版本路径、文件名及锁。
6. 前端查看器及构建发布同步引用新版本锁与兼容根，真实独立检出执行安装、构建和业务回归后，才能正式发布。开发期间保留 v3 锁及产物作为回退基准。

## 测试

```sh
python -m unittest discover -s tools/release -p "test_*.py" -v
```

【已核实】本轮 16/16 通过：覆盖 v3/v2 兼容根及 v4/v4 版本契约（结构测试素材，不是 v4 视觉评审）、重复恢复、确定性打包、白名单、路径穿越、缺失/重复/符号链接、非法压缩、错误 CRC/哈希、伪造内嵌清单、源/许可登记改变、未经评审草稿、目标冲突、部件错配及外链等；本地命令输出 `_logs/rc1/release/asset-bundle-tests.log`。
