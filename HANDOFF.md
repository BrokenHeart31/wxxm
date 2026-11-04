# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**`T-P316` 附件病毒扫描（2026-11-04）**。

---

## 0. 三十秒版

**附件上传现在会先扫描，扫不过就拒收——但"能检出真实病毒"这件事本机没有验证过。**

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `git diff 9423db6..HEAD -- db/ scripts/` **仍为空**（本轮 0 文件） |
| 分支 | `feat/p3-frontend-experience`（P3.5 增量仍在此分支） |
| 远端 | `main`=`1c1194c`（`ls-remote` 实测）；**全部提交仅在本地，未推送** |
| 本轮交付 | `T-P316` ✅：`ScanProvider` + ClamAV 客户端 + 上传链路改造 + `ADR-0069` |
| 扫描策略 | **同步、拒收、fail-closed**；无扫描状态列、无隔离队列、无人工放行 |
| 默认 provider | **`clamav`**（`127.0.0.1:3310`，TCP 仅回环）；`fake` 仅非 prod |
| 真实引擎 | **未执行**（`R69`）：本机无 clamd/Docker，`ClamAVLiveIT` = Skipped |

**下一轮唯一入口：`R69` —— 在具备 docker 或既有 clamd 的机器上跑 `bash tools/clamav/run-live-test.sh`，把"能检出 EICAR"从"设计如此"变成"本机实测"。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | **`ScanProvider` 五值结论**（不是 boolean）：只有 `CLEAN` 可入库 | `service/attachment/scan/{ScanProvider,ScanStatus,ScanResult,ScanReadiness}.java` |
| 2 | **`ClamAvScanProvider`**：`zINSTREAM` 分块协议、NUL 终止、三档超时、空/半截/乱码响应一律 ERROR | `ClamAvScanProvider.java`、`ClamdTransport.java`（unix socket / TCP） |
| 3 | **就绪探测**：PING + VERSION（病毒库版本/日期/7 天新鲜度）+ 满额 10MB `StreamMaxLength` 实测 | 同上 `readiness()` |
| 4 | **`FakeScanProvider`**：echo/五种固定模式；**prod 下装配失败** | `FakeScanProvider.java`、`config/AttachmentScanConfig.java` |
| 5 | **上传链路改造**：大小→魔数→权限→**扫描**→去重→存储→落库；扫描前零写入 | `AttachmentService#upload` |
| 6 | **错误语义**：`4501/422`、`4502~4504/503`（4503 + `Retry-After`） | `common/exception/*Scan*`、`GlobalExceptionHandler` |
| 7 | **回滚清理**：`store` 后事务失败，仅在"写前不存在 + 无行引用"时删对象 | `AttachmentService#registerRollbackCleanup` |
| 8 | **测试**：协议级 20 条（真实 socket）+ 装配 11 + fake 7 + 异常映射 4 + IT 8 + E2E 2 | `src/test/**`、`frontend/e2e/attachment-scan.spec.ts` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 冻结面 | `db/`、`scripts/` **0 变更** |
| `wxxm` / `lims` | **未被写入**（`wxxm` 无业务表；`lims` 是上游） |
| `wxxm_test` | **893 单 / 383 附件**（本轮 E2E 零写入）；`sys_user` 5 行 |
| 隔离库 | `wxxm_e2e_20261103_102109`：1103 → **1173 单 / 497 → 536 附件**（两轮 +35/+20、+35/+19） |

## 3. 验证结果（本轮真跑）

| 项 | 结果 | 说明 |
|---|---|---|
| 后端单测 | ✅ **217/217** | 179 → 217（+42 新增，−4 被删除的 `AttachmentDigest` 用例） |
| 后端集成 | ✅ **250 通过 / 5 skipped**（共执行 255） | 241 → 255；5 条 skip 全属 `ClamAVLiveIT`（真实 clamd），不计通过 |
| 浏览器 E2E | ✅ **75/75**（0 failed/flaky/skip，rc=0） | 隔离库；`T-P316` +2 |
| 附件对账 | ✅ 3 缺失（全为 `R59`）/ 0 孤儿 / 0 不符 | `tools/verify-attachments.sh` |
| 真实 ClamAV | ❌ **未执行** | 无引擎，`ClamAVLiveIT` Skipped；不计通过 |
| 前端 | ⏸ **未跑**（源码未改） | 只加了 1 个 e2e spec |

## 4. 未解决问题与风险（按优先级）

1. **`R69` 真实引擎未验证** —— 这是本轮**唯一**的能力缺口，不是设计缺口。
2. **`R70` 回滚清理并发窗口** —— 同内容并发 + 一方回滚时可能删掉另一方的对象；后果是下载 404（可重传）。
3. **`R71` 病毒库新鲜度** —— 默认 7 天，离线环境会让上传全 503；部署必须保证 `freshclam`。
4. **`T-P314` 清理未授权**（`wxxm_test` 893 单中 616 张是 `E2E 客户 *`）。
5. **`R68` 的 900MB 产物**：本轮又新增一轮 trace，**只决策未清理**。
6. **`R58`/`R59`/`R57`** 未修；`R63`/`R64` 样本依赖型 flaky 未修。
7. **`T-P307`** HTTP 层异常分类断言未做（本轮新增 4 类扫描异常的映射已有单测，但"HTTP 层"整体断言仍缺）。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `git push` | 未获授权 |
| 真实 clamd 实跑 | 环境不具备（无 docker/clamd，镜像源不可达） |
| `scan_status` / 隔离区 / 异步队列 / 人工放行 | 产品决策明确排除（`ADR-0069`），且需解冻 `db/` |
| MinIO / S3 | 无基础设施；`R50` 未关闭 |
| 按 `sha256` 缓存扫描结果 | 会引入隐式"以前扫过"状态；当前每次真扫 |
| 附件删除端点 | 契约冻结 |
| 前端源码改动 | 422/503 已有通用错误提示通道，无需改 UI |

## 6. 下一轮从哪开始（唯一入口）

```
R69 真实 ClamAV 实测（需 docker 或既有 clamd）
   bash tools/clamav/run-live-test.sh
   |  通过标准：ClamAVLiveIT 4 条全绿（就绪/干净/EICAR/停服）
   v
T-P319（R57 owner_type，需解冻 db/）/ T-P314 清理（需授权）/ T-P309 CI 门禁
```

**E2E 命令**：`bash tools/e2e/run-e2e.sh`（隔离库 8082/5175，**自动以 `fake` 扫描启动**，不碰 8081 与 `wxxm_test`）
**本地起服务**：未接 clamd 时上传必然 503；开发要演示上传请显式
`WXXM_ATTACHMENT_SCAN_PROVIDER=fake WXXM_ATTACHMENT_SCAN_FAKE_MODE=echo`（**仅限本机**）。

### 6.1 启动前必读（按序，≤15 分钟）

1. `STATUS.md §1` + `§6`（**`R69` 是本轮新增**）。
2. `docs/design/31-attachment-scan.md`（链路、五值语义、超时、回滚清理、残余竞态）。
3. `ADR-0069`（为什么是同步拒收、为什么不加扫描态列）。
4. `ADR-0061`（附件安全四条）——**任何存储/扫描改动都不得放松**。
5. `docs/design/27`（§一 已标注"决策过程，不再作为实施依据"）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空 |
| 2 | 冻结面未动 | `git diff 9423db6..HEAD -- db/ scripts/` 为空 |
| 3 | 远端状态 | `git ls-remote --heads origin`（**不要**用 `git rev-parse origin/…`） |
| 4 | 后端基线 | `mvn -o -B test` = **217**；`-Pit` = **255 执行（250 通过 + 5 skipped）** |
| 5 | E2E 前置 | 设 `MYSQL_BIN`；`_logs/e2e.env` 提供 schema 与口令；**扫描 provider 必须是 fake**（脚本已默认） |
| 6 | 端口 | 后端 8081（**8080 是上游 lims**）；前端 5174；E2E 8082/5175 |
| 7 | 账号 | `WXXM_DB_USER=wxxm_app` + `WXXM_DB_PASSWORD`；测试用 `WXXM_IT_*` |
| 8 | 附件根 | `WXXM_ATTACHMENT_ROOT`（默认 `_data/attachments`）；provider 只能配 `local` |
| 9 | 扫描 | 生产/预发：`clamav` 可达且签名 < 7 天；本地无引擎属**预期**（上传 503） |

## 7. 开工前必须知道的约束

1. **P2 冻结基线不可改**（`db/`、`scripts/`）；新增运维脚本放 `tools/`。
2. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
3. **附件安全四条**（`ADR-0061`）+ **扫描一条**（`ADR-0069`）：只有 `CLEAN` 能进正式存储与业务链路。
   **禁止**新增任何"仅告警继续"的分支；禁止把 `ScanStatus` 改回 boolean。
4. **`storage_key` 是数据事实**：不得改格式、不得批量改写、不得进日志/出网。
5. **Provider 选择只由配置决定**：不得按请求参数选实现；不得静默回退到 fake 或 local。
6. **`_logs` 已 900MB+**：新增产物前先想清楚放哪；不要用批量删除清理。
7. **审计主体永远是 `ptype:id`**；禁止把历史 `STAFF:{id}` 改写成用户名。
8. **`wxxm_test` 无任何外键**：删除类操作必须前后逐表对账。
9. **契约冻结**：新增端点/字段/业务码先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希；本轮只加错误码（`v2.4`）。
