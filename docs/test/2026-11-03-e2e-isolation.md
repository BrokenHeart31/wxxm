# E2E 隔离化：专用 schema + 专用账号 + 统计自洽

> 日期：2026-11-03 · 分支 `feat/p3-frontend-experience` · 起点 `3750790`

---

## A. Git 基线与提交

| 项 | 值 |
|---|---|
| 分支 | `feat/p3-frontend-experience` |
| 起始 HEAD | `3750790` |
| 提交 | `91b871b` E2E 隔离实现（+ 本报告与治理提交） |
| 工作区 | 干净 |
| 远端 | `main = 1c1194c`（`ls-remote` 实时）；P3 分支**从未推送** |
| P2 冻结 | `9423db6..HEAD -- db/ scripts/` → **0 文件** |

## B. E2E 架构改动

### B.1 依赖地图（改动前）

| 依赖点 | 原状态 | 影响 |
|---|---|---|
| 目标库 | `global-setup.ts` 硬编码 `-D wxxm_test` | E2E 只能打共享库 |
| 账号 | 硬编码 `-u wxxm_demo` | 无法换身份 |
| 库名断言 | `if (database !== "wxxm_test") throw` | 换库即失败 |
| 附件物理根 | `security-attachments.spec.ts` 硬编码 `../backend/_data/attachments/att` | 隔离后找不到文件，"移走文件"用例失效 |
| 匿名下载地址 | 同文件硬编码 `http://127.0.0.1:5174` | 换端口即 `fetch failed` |
| 后端连接串 | **已可配**（`WXXM_DB_NAME/USER/PASSWORD`） | 无需改代码 |
| 前端 API base | 相对 `/api` + `vite preview` proxy 硬编码 `8081` | 需可配 |
| 启动自检白名单 | `wxxm.db.allowed-schemas` 默认 `wxxm_test` | 换库即拒绝启动 |

结论：**不能隔离不是因为架构不支持，而是 4 处硬编码 + 1 处 proxy 固定值**。

### B.2 选定方案：从 R67 有效备份恢复全新 E2E schema

采用**方案 A**（不重写 fixtures）：`wxxm_e2e_20261103_102109` 从 `_backup/20261103-095532` 恢复。理由：现有 73 条用例深度依赖种子数据（配件库存、演示账号、固定订单形态），从空库初始化要重做全部夹具，风险远大于收益。

### B.3 三层防线（核心设计）

| 层 | 机制 | 实测 |
|---|---|---|
| **① 数据库权限（硬兜底）** | `wxxm_e2e_app` 只被 `GRANT ... ON wxxm_e2e_xxx.*` | 访问 `wxxm_test` → **`ERROR 1044 Access denied`** |
| ② runner 前缀白名单 | `case "$SCHEMA" in wxxm_e2e_*) ;; *) exit 1` | 非 `wxxm_e2e_*` 直接退出 |
| ③ 启动自检 | `WXXM_DB_ALLOWED_SCHEMAS=<E2E schema>` | 不匹配 → `目标 schema 不在允许列表` 并退出 |

**第 ① 层是唯一真正兜底的**：即使有人把 `WXXM_E2E_DB` 写成 `wxxm_test`，连接也会被数据库拒绝，写不进去。

### B.4 环境与服务

| 项 | 值 |
|---|---|
| schema | `wxxm_e2e_20261103_102109` |
| 应用账号 | `wxxm_e2e_app`（该 schema 4 项 DML，零全局） |
| 触发器 DEFINER | `wxxm_migrator@localhost`（给它授该 schema 的 6 条表级，**未解锁**） |
| 后端端口 | 8082（不占用常规 8081） |
| 前端端口 | 5175（proxy → 8082） |
| 附件根 | `backend/_data/e2e-attachments`（从共享目录只读复制 12 个文件） |
| 入口 | `bash tools/e2e/run-e2e.sh` |

## C. 数据库安全证据

| 项 | 值 |
|---|---|
| `DATABASE()` / `CURRENT_USER()` | `wxxm_e2e_20261103_102109` / `wxxm_e2e_app@localhost`（runner 每次断言） |
| `SHOW GRANTS`（e2e_app） | `USAGE ON *.*` + `SELECT,INSERT,UPDATE,DELETE ON <e2e schema>.*` |
| `SHOW GRANTS`（migrator 增量） | 6 条表级（5×`SELECT+TRIGGER`、1×`SELECT`），**仍 ACCOUNT LOCK** |
| 触发器 | 7 个，DEFINER 全 `wxxm_migrator`；R65 门禁 **rc=0**（清单 7/7、0 不匹配） |
| 触发器真实路径 | 已签发报告改 hash → `45000 IMMUTABLE`；草稿改状态 → 成功 |
| **共享库写入** | **0**（两轮跑完 `wxxm_test` 始终 893 单 / 383 附件） |
| `wxxm` / `lims` | 零访问 |

## D. 完整测试证据

| 轮次 | expected | unexpected | flaky | skipped | rc | 隔离库增量 |
|---|---|---|---|---|---|---|
| 第 1 轮 | **73** | 0 | 0 | 0 | 0 | 998 单 / 440 附件 |
| 第 2 轮 | **73** | 0 | 0 | 0 | 0 | 1033 单 / 459 附件 |

统计自洽校验（runner 内置，不通过即 `exit 1`）：JSON 可解析、实际执行数 > 0、`unexpected=0`、`skipped=0`（**skip 不算通过**）、`errors` 为空、`rc=0`。

其他回归：后端单测 **149/149**、前端单测 **42/42**、axe 严格模式随 E2E 全过。

## E. 数据完整性

| 数据 | 共享库 `wxxm_test` | E2E 库 |
|---|---|---|
| 跑前 | 893 单 / 383 附件 | 恢复基线 893 / 383 |
| 两轮后 | **893 / 383（未变）** | 1033 / 459 |

所有增量（+140 单 / +76 附件）**全部归属 E2E 库**。附件文件增量落在 `backend/_data/e2e-attachments`，共享附件目录未被写入。

## F. 资源清理

**本轮未清理**（保留供复核）：`wxxm_e2e_20261103_102109`、`wxxm_e2e_app`、`backend/_data/e2e-attachments`。
`tools/e2e/run-e2e.sh` 目前**没有** `--cleanup`（刻意的：清理是破坏性动作，应由人确认后手动执行）。清理 SQL 见 §H。
**历史遗留未被触碰**：`wxxm_restore_t305`、`wxxm_r60_probe*`、`wxxm_t320_*`、`wxxm_restore_r67_*`。

## G. T-P316 / T-P317

| 项 | T-P316 | T-P317 |
|---|---|---|
| 目标 | 附件病毒扫描（ClamAV 优先，`ScanProvider` 抽象） | `AttachmentStorage` 抽 `StorageProvider` + 对象存储（Local→MinIO→S3） |
| 决策 | 已完成（`docs/design/27-attachment-scan-and-storage.md`） | 同左 |
| 依赖 | 需 `ScanProvider` 抽象；扫描失败的处置策略（拒收/隔离/告警） | 需 `StorageProvider` 抽象；**键与契约不变** |
| 相互依赖 | **T-P317 先做更合理**：扫描发生在"写入存储"前后，存储抽象定了，扫描挂点才稳定 | — |
| 与 E2E 隔离的关系 | **强依赖**：扫描用例需要可注入的假 provider 与独立库 | 弱依赖（可用本地实现跑） |
| 是否需解冻 `db/` | 否（`scan_status` 若加列则**需要**） | 否（键格式不变） |
| **当前是否具备启动条件** | ⏸ **不具备**：需先定"扫描失败时业务如何表现"（拒收 vs 隔离 vs 仅告警），这是产品决策 | ✅ 具备（纯重构，不动表结构） |

**建议顺序**：`T-P317`（存储抽象，可独立交付）→ 定扫描失败策略 → `T-P316`。

## H. 风险与下一轮

| 项 | 说明 |
|---|---|
| 未做 | `T-P316`/`T-P317` 本轮**未开工**（见 §G：T-P317 可开工，但本轮时间已用于 E2E 验收，不硬塞） |
| E2E 库会持续增长 | 每轮 +35 单 / +19 附件；`--cleanup` 未实现，需人工定期重建 |
| 清理命令（**确认后执行**） | `DROP DATABASE wxxm_e2e_20261103_102109; DROP USER 'wxxm_e2e_app'@'localhost'; rm -rf backend/_data/e2e-attachments;` |
| `R59` 残留 | E2E 库同样缺 3 个种子附件（与源库一致），相关用例依赖此现状 |
| 三个踩坑（已修正，值得记住） | ① 白名单环境变量是 `WXXM_DB_ALLOWED_SCHEMAS` 不是 `WXXM_ALLOWED_SCHEMAS`——填错时**自检真的拒绝了**，反而是它有效的证据；② Playwright 清理旧产物触发 safe-delete（7966 文件），改用每轮唯一目录；③ `security-attachments` 里还有一处硬编码 `5174` |

**下一轮唯一入口**：`T-P317` 存储抽象（可独立交付、不动表结构）→ 定"扫描失败策略"→ `T-P316`。
