# CLEANUP-MANIFEST · Round-3 资产清理

> 执行日期：2026-11-13 · 执行人：主理人 Agent · 分支 `feat/round3-assets-3d`
> 扫描口径：`git ls-files` 全量 1124 个文件逐个 SHA256；本地未跟踪目录单独统计。
> **本清单先出结论，再执行删除**；删除项均可由 git 历史或重新生成恢复。

## 0. 总量对比

| 维度 | 清理前 | 清理后 | 变化 |
|---|---:|---:|---:|
| 已跟踪文件数 | 1124 | 1123 | −1 |
| 已跟踪体积 | 23.3 MB | 23.3 MB | ≈0（重复文件只有 0.1 KB） |
| `.git` 体积 | 23.5 MB | 23.5 MB | 不变（历史不重写） |
| `_logs/`（本地，gitignored） | **6086 MB / 300,182 文件** | **279 MB / 12,866 文件** | **−5.8 GB / −287,316 文件** |
| 工作区总计 | ≈9.9 GB | ≈4.1 GB | −5.8 GB |

**结论先行**：仓库本身并不臃肿（23 MB / 1124 文件，其中 15 MB 是有引用价值的文档与截图）；
真正的 6 GB 在**本地未跟踪的 Playwright 产物**里。因此本轮清理以本地产物为主、仓库只做重复文件与规范补强，
不为了"看起来删了很多"去动有价值的证据。

## 1. 已跟踪目录盘点（清理前）

| 目录 | 文件数 | 占用 | 判定 |
|---|---:|---:|---|
| `docs/test` | 159 | 9.1 MB | KEEP（验收证据：截图 / 性能 / e2e 统计） |
| `docs/design` | 50 | 5.2 MB | KEEP（设计正文 + 历史轮次截图归档） |
| `backend/src` | 507 | 2.9 MB | KEEP（源码与测试） |
| `docs/ui-overhaul` | 18 | 2.7 MB | KEEP（Round-2 报告与截图归档） |
| `frontend/src` | 116 | 1.1 MB | KEEP（源码） |
| `docs/api` | 9 | 315 KB | KEEP（接口契约，受保护） |
| `docs/journal` | 44 | 269 KB | KEEP（决策留痕） |
| `docs/audit` / `docs/review` / `docs/archive` | 47 | 565 KB | KEEP（审计与冻结历史） |
| `db/migrations` / `db/seed` / `db/verify` | 35 | 453 KB | **受保护**：唯一 DDL 真相，任何情况不删 |
| `frontend/e2e` / `frontend/tests` | 18+7 | 255 KB | KEEP（测试源码） |
| `tools/` `scripts/` | 16 | 392 KB | KEEP（运行脚本） |
| 根目录配置 | 8 | 140 KB | KEEP |

## 2. 逐项处理清单

| 文件 / 目录 | 大小 | 问题 | 引用情况 | 处理 |
|---|---:|---|---|---|
| `_logs/e2e-run/artifacts-*`（30 轮） | ≈5.8 GB | Playwright trace/截图/视频，每轮约 11.7k 文件 | 无代码/文档逐文件引用；`docs/design/30-e2e-resource-policy.md` §③ 明确"可清理，须 owner 显式执行" | **DELETE**（保留最新一轮 `artifacts-181450` 供排查） |
| `_logs/e2e-run/{api.log,web.log,e2e.err}` | 62 KB | 最近一轮运行日志 | 上述策略 §② "保留最近 3 轮" | KEEP |
| `_logs/e2e-run/raw-*.json` | 190 KB | 两轮 Playwright JSON 报告 | 策略 §③ 允许清理，但体积小且是原始结果 | KEEP |
| `docs/test/e2e/p4r2-e2e-stats.tsv` | 0.1 KB | 与 `p4r4-e2e-stats.tsv` **字节完全相同**（SHA256 一致），且无文档引用 | 仅被同名统计引用（不存在） | **DELETE** |
| `docs/test/screenshots/login-1440x900.png` | 80 KB | 与 `docs/ui-overhaul/screenshots/00-before-login.png` 字节相同 | 前者被 3 篇文档引用；后者属于 `00~12` 归档序列 | KEEP 两者（删任一侧都会破坏"引用"或"序列完整性"，收益 80 KB 不值） |
| `docs/test/perf/lighthouse-login-before-fix.*`（html/json/report.json） | 1.4 MB | 同一份报告三种格式 | `docs/test/perf/README.md`、两篇 round 报告引用 | KEEP（唯一 Lighthouse 基线证据） |
| `docs/test/perf/lh-run-1..3` | 1.3 MB | 三轮原始采样 | 同上 | KEEP |
| `docs/design/ui-revamp/screenshots/*`（14 张） | 3.7 MB | 无逐文件名引用 | `FINAL-REPORT.md` 以目录方式引用："关键截图归档在 `screenshots/`" | **ARCHIVE**（保留，后续如需瘦身另立任务） |
| `docs/ui-overhaul/screenshots/*`（13 张） | 2.7 MB | 无逐文件名引用 | `FINAL-REPORT.md`："入档副本见 `docs/ui-overhaul/screenshots/`" | **ARCHIVE**（同上） |
| `docs/test/screenshots/p4r3/order-knowledge.png` | 116 KB | 无逐文件引用 | 属 p4r3 轮次证据 | INVESTIGATE（保留，等该轮报告补引用） |
| `docs/test/screenshots/p4r4/kb-index-status.png` | 267 KB | 无逐文件引用 | 属 p4r4 轮次证据 | INVESTIGATE（同上） |
| `_backup/`（本地） | 44 MB | T-P305 数据与附件备份 | `.gitignore` 已排除；属"唯一业务证据" | KEEP（**不删**，删除需 owner 单独确认） |
| `_data/`（本地） | 443 MB | 附件与索引运行数据 | gitignored | KEEP |
| `_reference/`（本地） | 198 MB | 上游 LIMS 只读副本 | gitignored，考古用 | KEEP |
| `frontend/node_modules` / `frontend/dist` / `backend/target` | ≈3 GB | 可重建产物 | gitignored | KEEP（重建成本高于收益） |
| `_qa115/`（本地） | 0.3 MB | 独立审计产物 | gitignored | KEEP |

## 3. 目录规范（本轮建立）

```
resource/
├── models/          # 设备模型：原始件 + 处理后 GLB（三形态分目录）
│   ├── laptop/
│   ├── tablet/
│   └── smartphone/
├── textures/        # 共享贴图（HDR / 法线 / AO）
├── illustrations/   # 二维结构示意图（SVG）
├── references/      # 参考素材与拆机参照（可能含第三方授权件）
└── media/           # 视频、动图等演示素材
docs/maintenance/    # 清理清单、轮次报告、维护脚本说明
```

规则见 `resource/README.md`；第三方资产登记见 `resource/models/ASSET-LICENSES.md`。

**为什么不把 `docs/` 拆成 architecture/business/api/decisions/qa**：
现有 229 篇文档之间有大量相对路径交叉引用（`docs/api/`、`docs/design/` 被代码注释直接引用）。
搬家会一次性打断这些引用，收益只是"看起来更整齐"。本轮只新增 `docs/maintenance/`，
其余迁移留到有批量改引用工具时再做（已记入 `ROUND-3-REPORT.md` §未做）。

## 4. 判定标准（本轮实际执行的检查）

对每个候选文件回答六个问题，任一项为"是"就不删：

1. 是否被源码 import / `?url` 引用？ → 用 `grep` 扫 `src/`、`e2e/`、`tests/`
2. 是否被测试断言引用（选择器、快照、csv 基准）？ → 同上
3. 是否被文档引用（文件名或目录名）？ → 全库 grep
4. 是否参与构建（vite `public/`、`index.html`、maven resources）？ → 检查构建配置
5. 是否是某结论的唯一证据？ → 查该轮报告是否引用了同一批数字
6. 是否可重新生成？ → 区分"能重跑"与"重跑需要已失效的环境（如旧版后端）"

结论：只有第 1 项 e2e artifacts 同时满足"无引用 + 可重新生成 + 策略明确允许"，
其余候选要么有引用，要么是唯一证据。

## 5. 未跟踪但未忽略的新增风险

扫描发现 `frontend/run-artifacts/`、`_logs/`、`_data/`、`_backup/`、`_qa115/` 均已在 `.gitignore` 内。
本轮补充的忽略规则见 `.gitignore` 末尾（Playwright trace 解包目录、Lighthouse 临时目录、模型中间件）。

## 6. 复现方式

```bash
# 仓库侧盘点（文件数 / 体积 / 内容重复）
git ls-files | wc -l
git ls-files -z | xargs -0 sha256sum | sort | uniq -w64 -d

# 本地产物体积
du -sh _logs frontend/node_modules frontend/dist backend/target
```

## 7. 产品阶段二现场清理（T-P725）

【已核实】阶段一基线 `c9d3943` 跟踪 1,303 项。逐目录读取 Git 树、按 blob 对比重复文件，并用 `git status --ignored` 区分依赖、构建输出与其他现场文件。本表以处置项计数，后续代码和迁移另计。

| 分类 | 证据和实际处置 |
|---|---|
| KEEP | 保留阶段一 Chromium 基线 `_logs/product-stage1/screens-fresh/` 及已有可追溯截图、运行资源、迁移链和业务文档。外部依赖、备份、运行数据与只读 LIMS 副本留在独立目录。 |
| MERGE | 登录页旧图的两个副本为同一 Git blob。报告引用改为 [登录页基线](../test/screenshots/login-1440x900.png)。 |
| REMOVE | 移除一个重复登录图 `docs/ui-overhaul/screenshots/00-before-login.png`（82,327 字节），可从 `c9d3943` 取回。上节条目记录此前的处理决定。 |
| ARCHIVE | 将 `frontend/run-artifacts/.playwright-artifacts-0` 和 `.playwright-artifacts-1` 移至 `_logs/archive/product-stage2/frontend-run-artifacts/` 同名子目录。原位置 288 文件、21,376,954 字节，移出后为 0。原件可按同名目录移回。 |
| REVIEW | 一次性本地工具、旧日志和其他设计图缺少独立的引用或所有者证据时原地保留，并沿用 Git 忽略边界。 |

【已核实】检查删除项的文件名引用及图像 blob，核对 Vite 公共路径、测试资源与 Playwright 初始化入口；固定两类调试产物的忽略位置，产物轮转先检查物理路径。临时目录归档索引见上表。

【已核实】本轮浏览器全量运行确认历史测试会覆写 `docs/test` 中已归档的报告。新运行的证据统一输出到 `_logs/e2e-evidence/`，可在启动时用 `WXXM_E2E_EVIDENCE_DIR` 指定独立运行目录。已归档证据和测试断言保持原样。
