# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**T-P317 附件存储抽象 + R68 治理（2026-11-03）**。

---

## 0. 三十秒版

**附件存储已从"业务层直接写本地盘"改为"业务层只认 `storage_key`、实现由 Provider 决定"。**
**MinIO/S3 没有实现**（无依赖、无空壳类）——接口可扩展 ≠ 已支持对象存储。**多实例仍不成立。**

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `git diff 9423db6..HEAD -- db/ scripts/` **仍为空**（本轮 0 文件） |
| 分支 | `feat/p3-frontend-experience`（P3.5 增量仍在此分支，未新建） |
| 远端 | `main`=`1c1194c`（`ls-remote` 实测）；**全部提交仅在本地，未推送** |
| 本轮交付 | `T-P317` ✅（`AttachmentStorage` + `LocalAttachmentStorage`）、`R68` ✅ 决策（`ADR-0068`） |
| 附件存储 | `wxxm.attachment.storage.provider`，默认 `local`；未知值 / `minio` / `s3` → **启动失败** |
| 应用数据库身份 | `wxxm_app`@`localhost`（4 项 DML）；触发器 DEFINER = `wxxm_migrator`（已锁定） |

**下一轮唯一入口：定"扫描失败策略"（拒收/隔离/仅告警）→ `T-P316` 病毒扫描。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | **`AttachmentStorage` 接口 + `LocalAttachmentStorage`**：业务层零 `Path`/`Files`；键规则与 383 行历史数据一字未改 | `backend/service/attachment/{AttachmentStorage,LocalAttachmentStorage,AttachmentDigest,StorageException,StoredObject,StorageMetadata}.java` |
| 2 | **Provider 选择**：`wxxm.attachment.storage.provider`，未知/未实现值启动失败，不静默回退 | `config/{AttachmentStorageConfig,WxxmAttachmentProperties}.java`、`application.yml` |
| 3 | **下载改流式**（不再 `readAllBytes` 整文件进堆），响应头与状态码不变 | `AttachmentController`、`AttachmentService#open` |
| 4 | **启动自检去文件系统化**：探针移入 provider（`verifyAvailable`） | `config/SchemaReadinessChecker` |
| 5 | **契约测试 21 条**（14 项通用契约 + 7 项 local 专属），未来 Provider 直接复用 | `test/unit/{AbstractAttachmentStorageContract,LocalAttachmentStorageContractTest}.java` |
| 6 | **历史附件兼容 IT 3 条**：`att/`、`demo/`、`p2demo/` 三种键形态 | `test/it/AttachmentLegacyReadIT.java` |
| 7 | **R68 口径重建 + 治理**：4 次执行的逐轮增量；`run-meta.json`；三策比较 | `docs/design/30-e2e-resource-policy.md`、`ADR-0068` |
| 8 | **对账工具适用范围显式化**：非 local 时 `exit 2` 拒绝出报告 | `tools/verify-attachments.sh` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 冻结面 | `db/`、`scripts/` **0 变更**（脚本改动全在 `tools/`） |
| `wxxm` / `lims` | **未被写入**（`wxxm` 无业务表；`lims` 是上游） |
| `wxxm_test` | **893 单 / 383 附件**（本轮 E2E 两轮均零写入）；`sys_user` 5 行 |
| 隔离库 | `wxxm_e2e_20261103_102109`：1033 → **1103 单 / 459 → 497 附件**（两轮各 +35/+19） |
| 新增账号 | 无（沿用 `wxxm_app` / `wxxm_it` / `wxxm_e2e_app`） |

## 3. 验证结果（本轮真跑）

| 项 | 结果 | 说明 |
|---|---|---|
| 后端单测 | ✅ **179/179** | 基线 149 → +30（契约 21 / 选择 5 / 摘要 4） |
| 后端集成 | ✅ **241/241** | 基线 238 → +3（历史附件兼容） |
| 附件定向 | ✅ 10/10 | 下载改流式后 `AttachmentIT` 全过 |
| 浏览器 E2E | ✅ **73/73 × 2 轮** | 隔离库，0 failed / 0 flaky / 0 skip，rc=0 |
| 附件安全审计 | ✅ 32 项 | `docs/test/security/attachment-audit.json` |
| 附件对账 | ✅ 3 缺失（全为 R59）/ 0 孤儿 / 0 不符 | `tools/verify-attachments.sh` |
| 前端 | ⏸ **未跑**（本轮未改前端任何文件） | 不为凑数重跑 |

## 4. 未解决问题与风险（按优先级）

1. **`T-P316`（R49）病毒扫描**未做 —— 需先定"扫描失败时业务如何表现"，这是产品决策，不是技术选型。
2. **MinIO/S3 未实现**，`R50` 未关闭：多实例部署前必须换对象存储，且要先写迁移脚本（`docs/design/29 §5` 有步骤）。
3. **`T-P314` 清理未授权**（`wxxm_test` 893 单中 616 张是 `E2E 客户 *`）。
4. **`R68` 的 900MB 产物**：`_logs` 899 MB / 37,739 文件，其中 4 轮 trace 各 211~241 MB；**本轮只决策未清理**。
5. **`R58` `quote_item` 孤儿 / `R59` 3 个种子附件缺文件** 未修（后者已有 IT 固化"键可解析、对象不在"）。
6. **`R57`** `attachment.biz_id` 多态外键未改（需 `db/` 解冻）。
7. **`R63`/`R64`** 样本依赖型 flaky 未修；`ADR-0068` 明确"用固定样本修，不靠重建库掩盖"。
8. **`T-P307`** HTTP 层异常分类断言未做。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `git push` | 未获授权 |
| MinIO / S3 实现 | 无基础设施；空壳类不构成"支持" |
| 附件删除端点 | 契约冻结（`v2.3`）；删除涉及审计与法务口径，应单独立项 |
| 改 `db/`（迁移、表结构） | P2 冻结面；键格式不变，本就不需要 |
| E2E 数据/产物清理 | 破坏性，未获授权（`ADR-0068` 只定策略） |
| 前端回归 | 本轮未改前端；不为凑数重跑 |
| 独立 QA | 纯重构 + 全量回归已覆盖；下一轮若改业务语义应补 |

## 6. 下一轮从哪开始（唯一入口）

```
定"扫描失败策略"（拒收 / 隔离 / 仅告警）   ← 产品决策，需用户拍板
   |  依据：docs/design/27 §1.3~1.4（扫描态列、fail-closed 默认）
   v
T-P316 病毒扫描（ScanProvider 抽象 + ClamAV + 迁移加 3 列 → 需解冻 db/）
   v
T-P319（R57 owner_type，需解冻 db/）/ T-P314 清理（需授权）/ T-P309 CI 门禁
```

**E2E 命令**：`bash tools/e2e/run-e2e.sh`（隔离库 8082/5175，不碰 8081 与 `wxxm_test`）
**存储配置**：`WXXM_ATTACHMENT_PROVIDER=local`（默认）；配 `minio` 会**启动失败**，这是设计。

### 6.1 启动前必读（按序，≤15 分钟）

1. `STATUS.md §1` + `§6` 风险（**R68 是本轮新增**）。
2. `docs/design/29-attachment-storage-abstraction.md`（存储抽象的"修改前/后 + 边界"）。
3. `docs/design/30-e2e-resource-policy.md`（R68 的 4 次执行重建 + 三策比较）。
4. `ADR-0067`（存储抽象）、`ADR-0068`（E2E 资源）、`ADR-0066`（对账工具适用范围）。
5. `ADR-0061`（附件安全四条）——**任何存储改动都不得放松**。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空 |
| 2 | 冻结面未动 | `git diff 9423db6..HEAD -- db/ scripts/` 为空 |
| 3 | 远端状态 | `git ls-remote --heads origin`（**不要**用 `git rev-parse origin/…`） |
| 4 | 后端基线 | `mvn -o -B test` = **179**；`-Pit` = **241**（**跑前想清楚要不要污染演示库**） |
| 5 | E2E 前置 | 设 `MYSQL_BIN`（`D:/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe`）；`_logs/e2e.env` 提供 schema 与口令 |
| 6 | 端口 | 后端显式 `--server.port=8081`（**8080 是上游 lims**）；前端 `vite preview` 5174；E2E 用 8082/5175 |
| 7 | 账号 | `WXXM_DB_USER=wxxm_app` + `WXXM_DB_PASSWORD`；测试用 `WXXM_IT_*`；**`DB_PASSWORD` 只给置备脚本** |
| 8 | 附件根 | `WXXM_ATTACHMENT_ROOT`（默认 `_data/attachments`）；provider 只能配 `local` |

## 7. 开工前必须知道的约束

1. **P2 冻结基线不可改**（`db/`、`scripts/`）；新增运维脚本放 `tools/`。
2. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
3. **附件安全四条**：类型只信魔术字节、路径只信 id、`storage_key` 不出网、下载必带 `nosniff`+`CSP sandbox`。
   > 本轮已补：读取失败的 error 日志**不再打印 `storage_key`**。
4. **`storage_key` 是数据事实**：不得改格式、不得批量改写、不得让 Provider 反向影响键规则；`demo/`、`p2demo/` 形态的旧键也必须能解析。
5. **Provider 选择只由配置决定**：不得出现"按请求参数选实现"，也不得静默回退到 local。
6. **`_logs` 已 899 MB**：新增产物前先想清楚放哪；不要用批量删除清理（`safe-delete` 会拦 >50 文件）。
7. **审计主体永远是 `ptype:id`**；**禁止**把历史 `STAFF:{id}` 改写成用户名。
8. **`wxxm_test` 无任何外键**：删错顺序不报错，只静默孤儿 → 删除类操作必须前后逐表对账。
9. **契约冻结**：新增端点/字段先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希；本轮**未改契约**。
