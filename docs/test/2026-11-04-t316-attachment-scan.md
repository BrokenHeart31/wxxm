# T-P316 · 附件病毒扫描与安全上传闭环（测试报告）

> 日期：2026-11-04 · 分支 `feat/p3-frontend-experience` · 决策 `ADR-0069` · 设计 `docs/design/31-attachment-scan.md`
> 结论：**上传链路已 fail-closed**；**真实 ClamAV 未在本机执行**（无引擎、无容器），该项记 `R69`，不计通过。

---

## A. 基线与范围

| 项 | 值 |
|---|---|
| 本轮起点 HEAD | `c1a004e`（工作区清洁） |
| P2 冻结点 | `9423db6` |
| 冻结面 | `git diff 9423db6..HEAD -- db/ scripts/` = **空**；`git status -- db/ scripts/` = **空** |
| 数据库结构 | **0 变更**：无迁移、无新列、无索引改动；`attachment` 表列集与 `V7` 完全一致 |
| 契约 | `v2.3` → **`v2.4`**（只增错误码 `4501~4504`；端点仍 38，权限码仍 35） |
| 失败策略 | 同步扫描、非 `CLEAN` 一律拒收（产品决策，`ADR-0069`） |

---

## B. 扫描架构与状态模型

```text
大小(≤10MB) → 魔数(≤12B) → 归属/权限 → 扫描 → 暂存去重 → INSERT → store → 提交
                                          │
                            非 CLEAN ─────┴──► 422/503，零库行、零对象
```

| 结论 | 出处（provider 必须证明） | 业务结果 | HTTP |
|---|---|---|---|
| `CLEAN` | 引擎回 `stream: OK` | 入库 | 200 |
| `INFECTED` | 引擎回 `stream: <签名> FOUND` | 拒收 | 422 + 4501 |
| `UNAVAILABLE` | 连接失败 / 未启动 / 病毒库未就绪 | 拒收 | 503 + 4502 |
| `TIMEOUT` | 读超时或整体看门狗 | 拒收 | 503 + 4503 + `Retry-After: 1` |
| `ERROR` | 空响应 / 无 NUL / 无法解析 / 检出无签名名 | 拒收 | 503 + 4504 |

**没有** `scan_status` 字段、没有"扫描中"、没有隔离区、没有人工放行。
"是否扫过"由"能不能被下载"回答：**库里有行 = 扫过且 CLEAN**。

---

## C. ClamAV 环境、协议、病毒库与超时

| 项 | 实现 | 证据 |
|---|---|---|
| 守护进程 | `clamd` 常驻，**不**每请求起 `clamscan` | 代码：`ClamAvScanProvider`（无 `ProcessBuilder`） |
| 协议 | `zINSTREAM` + 4B 大端长度分块（64KB）+ 4B 零终止；响应必须 NUL 结尾 | `ClamAvScanProviderTest` 20/20（真实 socket 对端逐字节校验） |
| 连接 | unix socket 优先；TCP **仅回环**，非回环须显式 `allow-remote-tcp` | `AttachmentScanConfigTest#shouldRejectNonLoopbackTcp` |
| 超时 | 连接 2s / 读 15s / 整体 30s（看门狗关连接） | `shouldReturnTimeoutOnReadTimeout`、`shouldReturnTimeoutWhenOverallDeadlineExceeded` |
| 病毒库就绪 | `VERSION` 解析签名版本与日期；`0`/空 = 未加载；>7 天 = 过期 | `shouldReportNotReadyWhenSignatureMissing/Stale` |
| `StreamMaxLength` | 启动探测：发**满额 10MB 零字节**，必须回 `OK` | `shouldReportReady`（对端收到 10MB）、`shouldReportNotReadyWhenStreamLimitTooSmall` |
| 本机环境 | **未安装 ClamAV**；无 docker（`docker: command not found`）；WSL 被安全策略拦截；`clamav.net`/GitHub 经代理 `000` | 见 §E.4 |

---

## D. 上传流程安全性与失败清理

| 保证 | 实现 | 测试 |
|---|---|---|
| 扫描先于正式存储 | `scanOrReject` 在 `storage.store` 之前，失败直接抛 | `shouldRejectInfectedFileWithoutAnyTrace`（断言 `storage.exists(key)==false`） |
| 扫描先于库记录 | 同上；`INSERT` 在扫描之后 | 同上 + 三个 503 用例（`attachment` 计数不变） |
| 不产生悬空行 | 落盘失败 → 事务回滚 | 既有 `AttachmentIT` + `LocalAttachmentStorageContractTest` |
| 回滚清理正式文件 | `afterCompletion(ROLLED_BACK)`：仅"写前不存在 + 无行引用"才删 | `shouldDeleteNewlyStoredObjectWhenTransactionRollsBack`（REQUIRES_NEW 内上传后强制回滚，断言对象不存在） |
| 扫描字节 == 落盘字节 | 扫描同遍算 SHA-256；`store` 复算并比对 | `shouldPersistCleanPdfWithConsistentKeyAndHash`（键以 sha 结尾、大小一致） |
| 不整文件进内存 | 12B 嗅探 + 两遍 64KB 缓冲流 | 代码审查（`AttachmentService` 无 `readAllBytes`/`getBytes`） |
| 流中断 | `ScanInputException` → 400 | `shouldRejectBrokenUploadStream` |
| 归属规则不变 | 扫描不改 `biz_id` 三态与条件更新 | `shouldClaimStagedAttachmentIntoNewOrder`、`shouldBindCleanAttachmentToDiagnosisRevision` |

**重复读取说明**：最多 2 遍全量 + 1 次 12 字节；堆占用 64KB 量级；上限 10MB（未扩大）。
不使用自建 staging（`MultipartFile` 在标准解析器下可重读）；若将来换成不可重读的流，必须改 staging，**不得**退回 `readAllBytes`。

---

## E. 测试证据

### E.1 单元测试（`mvn -o -B test`）

```
Tests run: 217, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

| 组 | 条数 | 覆盖 |
|---|---:|---|
| `ClamAvScanProviderTest` | 20 | CLEAN / INFECTED / 空响应 / 无终止符 / 乱码 / 引擎 ERROR / 病毒库未就绪 / 连接拒绝 / 读超时 / 整体超时 / 声明大小不符 / 流中断 / 就绪（4 种未就绪）/ 分块边界 |
| `AttachmentScanConfigTest` | 11 | 默认 clamav / fake 非 prod / fake+prod 失败 / 未知值失败 / 归一化 / 非回环失败 / 显式远程 / unix socket 跳过回环 / 非法端口与超时 / fake 模式拼错 |
| `FakeScanProviderTest` | 7 | EICAR 命中（含跨 8KB 块）/ 五种固定模式 / 强制钩子 / 流中断 / 就绪 |
| `GlobalExceptionHandlerTest`（新增 4 条） | 8 | 422 / 503 / 503+Retry-After / 503 / 专属 handler 分派 / 响应不含签名名 |

> 本轮删除了 4 条已被扫描链路取代的用例（`AttachmentDigestTest` 3 条 + `FileSignatureTest` 中 1 条 SHA-256 断言），
> 因为 `AttachmentDigest` 已不再位于上传主路径（扫描那一遍自己算哈希）。**删除原因写在这里，避免被读成"测试变少"**。

### E.2 集成测试（`mvn -o -B -Pit test`，真库）

```
Tests run: 255, Failures: 0, Errors: 0, Skipped: 5
BUILD SUCCESS
```

- **250 通过**；**5 skipped 全部来自 `ClamAVLiveIT`**（真实引擎，本机无 clamd）——**不计通过**。
- 新增 `AttachmentScanIT` **9/9**：
  `shouldRejectInfectedFileWithoutAnyTrace`、`shouldRejectWhenScannerUnavailable`、
  `shouldRejectWhenScannerTimeout`、`shouldRejectWhenScannerProtocolError`、
  `shouldPersistCleanPdfWithConsistentKeyAndHash`、`shouldClaimStagedAttachmentIntoNewOrder`、
  `shouldBindCleanAttachmentToDiagnosisRevision`、`shouldDeleteNewlyStoredObjectWhenTransactionRollsBack`、`shouldRejectBrokenUploadStream`。
- 既有 `AttachmentIT` 10/10、`AttachmentLegacyReadIT` 3/3 未回归。

### E.3 隔离 E2E（`bash tools/e2e/run-e2e.sh`）

```
stats: {"expected":75,"unexpected":0,"flaky":0,"skipped":0} actual=75
✅ 统计自洽（非空、无 unexpected、无 skip、rc=0）
run=20261104-090222（最终 jar）schema=wxxm_e2e_20261103_102109 Δ+35 单 / +19 附件
共享库 wxxm_test（只读核对）：repair_order=893 attachment=383   ← 零写入
```

| 检查 | 结果 |
|---|---|
| E2E schema | `wxxm_e2e_20261103_102109`（`wxxm_e2e_*` 前缀白名单） |
| 专用账号 / `CURRENT_USER()` | `wxxm_e2e_app@localhost`（脚本前置断言） |
| 共享库防护反向断言 | e2e 账号访问 `wxxm_test` → `1044` 拒绝 |
| 附件根 | 随 `WXXM_E2E_ATTACHMENT_ROOT` 隔离，不碰共享目录 |
| 七个触发器 DEFINER（`wxxm_test`） | ✅ 清单 7/7、`DEFINER` 不匹配 0（`bash tools/check-definer.sh wxxm_test`） |
| ClamAV 测试服务 | **无**；后端以 `WXXM_ATTACHMENT_SCAN_PROVIDER=fake`（echo）启动，启动日志有 WARN |
| 统计 JSON | 非空、可解析、`skipped=0`、`rc=0` |
| 新增用例 | `attachment-scan.spec.ts` 2 条：恶意 PDF → 422/4501 且存储无对象；干净 PDF → 200 且落盘键=sha |
| 复跑 | **两次** 75/75：08:47 一轮（含改动前 jar）+ 09:02 一轮（**最终 jar**，证据以这一轮为准）；两轮均 0 skip / rc=0 |

> `check-definer.sh` 不带参数时会扫描全部 `wxxm_*`，包括 `T-P320` 遗留的临时 schema `wxxm_t320_085645`，
> 因此全库模式 rc=1。**本轮按 schema 定向检查**，结论为 `wxxm_test` 合规；遗留临时 schema 的清理需单独授权（不在本轮范围）。

### E.4 真实 ClamAV（**未执行**）

| 探针 | 实测 |
|---|---|
| `which clamd clamscan freshclam` | 全空 |
| `docker --version` | `docker: command not found` |
| `wsl --list` | 被安全策略拦截（`wsl.exe` 在黑名单） |
| `curl https://www.clamav.net/` / `https://github.com/...` | `000`（代理不放行） |
| 可达镜像 | `mirrors.aliyun.com`、`tuna` 均 200，但**不提供 ClamAV 二进制/签名库** |

因此 `ClamAVLiveIT`（5 条：就绪 / 干净 / EICAR / 停服 / 契约）状态为 **Skipped**。
启用方式已固化：`bash tools/clamav/run-live-test.sh`（见 `tools/clamav/`）。

**能力边界（必须照此表述）**：
- 已验证：**协议正确性**（真实 socket 逐字节）、**失败收场**（422/503 与零写入）、**业务闭环**（E2E）。
- 未验证：**真实签名库能否检出真实恶意样本**。E2E 的 EICAR 判定来自 `FakeScanProvider`，不是引擎能力。

---

## F. 数据库与文件系统安全证明

| 证明 | 证据 |
|---|---|
| 无扫描状态列 | `git diff 9423db6..HEAD -- db/` 为空；`attachment` 列集未变 |
| 恶意文件零库行 | `AttachmentScanIT` 断言 `COUNT(*)` 前后相等（EICAR / 503 三类各一次） |
| 恶意文件零对象 | 断言 `storage.exists(att/{today}/{sha}.pdf)` 为 false；E2E 用文件系统独立复核 |
| 通过件键与哈希一致 | `storage_key` 以 `sha256` 结尾；`stat().sizeBytes == size_bytes == 内容长度` |
| 共享库零写入 | E2E 前后 `wxxm_test` 均 `893 / 383` |
| 日志不泄密 | 拒绝日志只有 `status/provider/bizType/size/threat(仅日志)/ms/stored=false`；无文件名、无路径、无 `storage_key` |
| 响应不泄密 | 4501/4502~4504 的 `data` 只有 `{reason,scanStatus,retryable}`；单测断言响应体不含 `EICAR` |

---

## G. 未完成事项与下一轮建议

| # | 事项 | 原因 | 建议 |
|---|---|---|---|
| 1 | **真实 ClamAV 实测**（`R69`） | 本机无引擎/容器、镜像源不可达 | 在具备 docker 或既有 clamd 的机器执行 `tools/clamav/run-live-test.sh`；通过后把 `R69` 关闭 |
| 2 | **`R70` 并发清理窗口** | 需要引用计数/所有权表（新数据模型） | 若将来做异步或对象存储迁移，一并设计 |
| 3 | **`R71` 病毒库新鲜度策略** | 默认 7 天在离线环境会让上传全 503 | 部署侧接 `freshclam` 定时任务并监控签名日期；不建议关检查 |
| 4 | **`T-P307` HTTP 层异常分类断言** | 本轮只到 handler 单测 | 与既有 11 类异常一起补 HTTP 层断言 |
| 5 | **遗留临时 schema `wxxm_t320_085645`** | 上轮验证残留，删除需授权 | 归入清理任务，先审计再删 |
| 6 | 前端上传失败文案 | 422/503 已走通用错误通道，未做专属提示 | 可选：把 4501 映射为"文件未通过安全扫描"的专属提示 |
