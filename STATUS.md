# STATUS.md · 当前可验证状态

> **只写“现在有效”的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-04 · 更新者：主理人 Agent（`T-P316` 附件病毒扫描）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / **P2 已冻结**（代码冻结点 `9423db6`；**冻结面** `db/`+`scripts/` 变更 **0 文件**）/ **P3 ✅ 已收口** / **P3.5 进行中**：`T-P304`/`T-P305`/`T-P308`/`T-P315`/`T-P316`/`T-P317`/`T-P318`/`T-P320`/`T-P321` ✅；`T-P307` 部分 |
| 本轮交付（第八轮） | **`T-P316` 附件病毒扫描**：`ScanProvider` 五值结论 + `ClamAVScanProvider`（`clamd`/`INSTREAM`）+ `FakeScanProvider`（仅非 prod）；上传链路改为**扫描前置、非 CLEAN 零落库零落盘**；`ADR-0069` |
| 仍未完成 | `T-P319`(R57) 待决策；`T-P306`/`T-P309` 未开始；`T-P314` 清理未授权；`T-P307` 的 HTTP 层异常分类断言未做；**真实 clamd 用例未执行**（`R69`） |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Flyway 12.4.0；Spring Security 7.1.2；前端 Vue 3.5.44 + TS 5.9.3 + Vite 7.3.7 + Pinia 3.0.4 + Router 4.6.4（`ADR-0057`） |
| 后端工程 | `backend/`；端口 8081，context-path `/api`；**37/38 契约端点已实现**（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`）。附件：`AttachmentStorage`（`local`）+ `ScanProvider`（`clamav` 默认 / `fake` 仅非 prod） |
| 前端工程 | `frontend/`；端口 5174；17 UI + 6 业务组件；首屏 gzip ≈60KB（本轮未改前端代码） |
| 契约版本【已核实】 | **`v2.4`**（`docs/api/api-spec.md`；LF 归一化 `sha1=62c8b642…`，650 行）；`endpoints-order 7f249d49…`（362，未变）/ `endpoints-quote-part 55c68124…`（323，未变）/ `endpoints-qc-report c7c3c70e…`（283） |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` 37（5 目录 + 32 权限行）/ `sys_role_menu` 111 / `sys_user` **5** |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = 25 表 / 7 触发器 / 65 `CHECK` / `flyway` 10 行（`success=1`）；**本轮 `db/` 零变更、零迁移、无新列** |
| 演示数据【已核实】 | `wxxm_test` **893 单 / 383 附件**（本轮 E2E 零写入）；隔离库 `wxxm_e2e_20261103_102109` 本轮 **2 次**：1103→1138→1173 单 / 497→517→536 附件（+35/+20、+35/+19；第二轮为最终 jar 复跑） |
| 分支 / 提交 | `feat/p3-frontend-experience`；**远端最后同步点仍 = `1c1194c`**（`ls-remote` 核实）；此后提交仅在本地 |

> **P2 冻结声明（2026-10-30，仍然有效）**
> - **代码冻结点**：`9423db6`，已通过最终独立 QA 定点确认（`docs/review/06-t-p215-final-confirmation.md`）。
> - 该点之后**不得**改 `db/`、`scripts/` 与 P2 业务测试；`backend/` 若要改必须记录“冻结后变更”并重跑门禁。
> - **P3 已发生三次后端变更**：① 附件端点 + 详情只读补口（`ADR-0061`）；② 畸形 multipart 映射（400）；③ **附件扫描前置（`ADR-0069`）**。
>   三次均已重跑门禁（本轮 217 单测 / 255 集成执行）；**状态机、白名单、业务码既有值、幂等 scope、历史迁移一字未改**（`git diff 9423db6..HEAD -- db/` 为空）。
> - 冻结表示 **P2 业务闭环基线固定**，**不代表**整个项目完成或已上线。

## 2. 环境矩阵【已核实·2026-11-04】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；`CHECK` 强制；**客户端需 `--default-character-set=utf8mb4`** | ✅/⚠️ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| 浏览器 | Edge（Chromium）+ playwright-core 1.64.1 | ✅ |
| 默认 shell `java` | 1.8.0_504（PATH 仍是 JDK 8） | ⚠️ 必须显式 `JAVA_HOME` |
| 宿主环境变量 | `SERVER__PORT=52739` 会覆盖 `server.port` | ⚠️ 启动须显式 `--server.port=8081` |
| **ClamAV** | **未安装；无 Docker；WSL 被安全策略拦截；`clamav.net`/GitHub 经代理不可达** | ❌ 真实引擎用例 `R69` |
| 读屏 | NVDA 未安装、无安装包、无外网 | ❌ `T-P313`（按 `ADR-0063` 豁免） |
| 批量删除 | 无沙箱批量 `rm`（`safe-delete` 拦截 >50 文件） | ⚠️ |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库（目标） | `wxxm` @ 127.0.0.1:3306（**0 表**，未触碰） |
| 本地开发/测试库 | `wxxm_test`（`ADR-0050`）；`lims` 未写入 |
| 迁移 | `bash db/scripts/migrate.sh`（`WXXM_MIGRATOR_PASSWORD`；root 硬拒绝） |
| 后端启动 | `java -jar target/*.jar --spring.profiles.active=dev --server.port=8081`（需 `DB_PASSWORD`+`WXXM_JWT_SECRET`+`WXXM_DEV_*`） |
| 附件存储 | `wxxm.attachment.root`，默认 `_data/attachments`（gitignored；不可写则启动失败） |
| **附件扫描** | `wxxm.attachment.scan.provider` 默认 **`clamav`**（`127.0.0.1:3310`，TCP 仅回环）；**未接 clamd 时上传返回 503**，不降级；开发/测试显式设 `fake` |
| E2E 数据清理 | `bash tools/cleanup-e2e-data.sh`（默认 dry-run）→ `WXXM_CONFIRM_CLEANUP=yes … --apply` |
| 凭据 | 只在环境变量或 gitignored `_logs/`；仓库 grep 零命中 |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **217/217**（`T-P316` 净 +42：协议 20 / 装配 11 / fake 7 / 异常映射 4；删除被扫描链路取代的 `AttachmentDigestTest` 3 + 1） | 本轮命令输出；`docs/test/2026-11-04-t316-attachment-scan.md §E` |
| **后端集成（真库）** | `mvn -o -B -Pit test` | ✅ **255 执行 / 250 通过 / 5 skipped**（新增 `AttachmentScanIT` 9 全过；`ClamAVLiveIT` 5 条因无引擎全部 Skipped，**不计通过**） | 同上 |
| 扫描定向 | `-Dtest=AttachmentScanIT` | ✅ 8/8 | 同上 |
| 协议定向 | `-Dtest=ClamAvScanProviderTest` | ✅ 20/20（真实 socket 伪 clamd） | 同上 |
| **前端类型检查 / Lint** | `vue-tsc --noEmit` / `eslint .` | ⏸ 本轮未改前端源码（仅加 1 个 e2e spec） | — |
| 前端单测 | `vitest run` | ⏸ 未跑（未改源码，不为凑数重跑） | — |
| **浏览器 E2E** | `bash tools/e2e/run-e2e.sh`（隔离库） | ✅ **75/75**（0 failed / 0 flaky / 0 skip，rc=0；`T-P316` +2） | `docs/test/e2e/t316-e2e.json` + `-stats.tsv` + `-run-meta.json` |
| 附件安全审计 | `e2e/security-attachments.spec.ts` | ✅ 32 项（随 75 条一起跑） | `docs/test/security/attachment-audit.json` |
| 附件对账 | `bash tools/verify-attachments.sh` | ✅ 3 缺失（全为 `R59` 演示件）/ 0 孤儿 / 0 不符 | 本轮命令输出 |
| **真实 ClamAV** | `tools/clamav/run-live-test.sh` | ❌ **未执行**（无 docker/clamd）；`ClamAVLiveIT` = Skipped，**不计通过** | `R69` |

## 4. 本轮关键修订（第八轮）

| # | 修订 | 结果 |
|---|---|---|
| 1 | **扫描前置** | 上传顺序改为 大小→魔数→权限→**扫描**→去重→存储→落库；扫描前不写库不写盘 |
| 2 | **五值结论** | `CLEAN/INFECTED/UNAVAILABLE/TIMEOUT/ERROR`；只有 CLEAN 可入库；`INFECTED` 必须带签名名，否则 ERROR |
| 3 | **错误语义** | `4501/422`；`4502~4504/503`（4503 带 `Retry-After: 1`）；签名名与协议原文不出网 |
| 4 | **单遍摘要** | 扫描与 SHA-256 同一遍流；落盘复算必须相等 → 封住"扫 A 存 B" |
| 5 | **回滚清理** | 仅"写前不存在 + 回滚后无行引用"才删；残余竞态已登记（`R70`） |
| 6 | **配置守卫** | 默认 `clamav`；`fake`+prod 启动失败；未知值失败；TCP 非回环失败 |
| 7 | **删除死代码** | `AttachmentDigest` 及其 3 条单测（扫描链路自带摘要，不再需要"读一遍算哈希"的旧工具） |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| `T-P314` / `T-P319` | 主理人 Agent | `tools/cleanup-e2e-data.sh`、`docs/test/cleanup/**` | `backend/**` 本轮由同一 Agent 串行占用（`T-P316`），已释放 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R69** | **真实 ClamAV 用例未执行**：本机无 clamd、无 Docker，WSL 被拦，`clamav.net`/GitHub 不可达 | "能检出真实病毒"**未经本机验证**；E2E 用 fake 只证明收场逻辑 | `tools/clamav/run-live-test.sh` 一键可跑（需 docker 或既有 clamd）；`ClamAVLiveIT` 已写好，环境具备即执行 |
| **R70** | 回滚清理的并发窗口：同内容并发上传且一方回滚，可能删掉另一方将要引用的对象 | 该行下载 404（可重传），非泄漏 | 已限定"写前不存在 + 回滚后无引用"；彻底解决需引用计数/所有权表（新数据模型），本轮不做 |
| **R71** | 病毒库过期默认判"未就绪"（7 天） | 离线环境签名不更新 → 上传全 503 | 部署须保证 `freshclam`；`WXXM_CLAMAV_MAX_SIGNATURE_AGE_DAYS=0` 可显式关闭（不建议） |
| **R49** | ~~附件无病毒扫描~~ **已关闭**（2026-11-04 `T-P316`） | — | 同步拒收 + fail-closed；见 `ADR-0069` |
| **R53** | 真人读屏未实测（0/11） | — | 按 `ADR-0063` 豁免，不记通过 |
| **R56** | E2E 残留占演示库 | 演示时看到大量 `E2E 客户` 单 | `T-P314`，删除待授权 |
| **R58** | 清理脚本漏删 `quote_item`（303 条） | 清理后库不"干净" | 先补 SQL 再执行 |
| **R59** | 3 个种子附件磁盘文件缺失 | 演示下载 404 | 既存缺陷；`T-P309` |
| **R57** | `attachment.biz_id` 多态外键 | 将来 id 重叠会误判归属 | `T-P319` |
| **R42** | 审计主体为 `STAFF:{id}` | 令牌无 username | 展示层已可读；写入语义归 P3.5 |
| **R50** | 多实例仍不成立 | 部署前必须换对象存储 | MinIO/S3 未实现 |
| **R51** | 崩溃窗口可能留孤儿文件 | 磁盘增长 | 对账（只报告）+ 本轮回滚清理；定时清理归 P3.5 |
| **R46/R41/R47'/R30/R31/R36/R61/R62~R68** | 与上轮相同，未变 | — | 见 `docs/test/2026-11-03-t317-storage-abstraction.md` 与 `DECISIONS` |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `service/attachment/scan/**`（`ScanProvider`/`ScanStatus`/`ScanResult`/`ScanReadiness`/`ClamAvScanProvider`/`ClamdTransport`/`FakeScanProvider`/`ScanInputException`）、`service/attachment/AttachmentService`（扫描前置 + 回滚清理）、`config/{AttachmentScanConfig,AttachmentScanReadinessChecker}`、`common/handler/GlobalExceptionHandler`、`common/exception/AttachmentScanRejectionException` + 4 子类 |
| **契约** | `docs/api/api-spec.md`（`v2.4`，650 行）+ `endpoints-qc-report.md`（283 行）+ `README.md`（新哈希） |
| **前端** | **源码未改**；新增 `frontend/e2e/attachment-scan.spec.ts`（2 条） |
| **测试** | **`docs/test/2026-11-04-t316-attachment-scan.md`**、`docs/test/e2e/{t316-e2e.json,t316-e2e-stats.tsv,t316-e2e-run-meta.json}` |
| **设计决策** | `docs/design/31-attachment-scan.md`（实施）、`27-…md`（§一 标注已被取代）、`DECISIONS.md`（`ADR-0069`） |
| **工具** | `tools/clamav/{docker-compose.yml,run-live-test.sh}`、`tools/e2e/run-e2e.sh`（显式 fake 扫描配置） |
| 治理 | `TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-04-lead-t316-scan.md` |
