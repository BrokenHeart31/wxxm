# T-P317 附件存储抽象（Local → MinIO / S3 可扩展）：交付报告

> 日期：2026-11-03 · 分支 `feat/p3-frontend-experience` · 起始 HEAD `3c04f39`
> 结论：**Provider 抽象与 local 实现已交付并通过全量回归；MinIO/S3 未实现**（接口可扩展 ≠ 已支持对象存储）。
> 决策：`ADR-0067`（存储抽象）、`ADR-0068`（E2E 资源）、`ADR-0066`（对账工具适用范围）

---

## A. Git 基线与提交

| 项 | 值 |
|---|---|
| 起始 HEAD | `3c04f392732efc552b99c6d75c495920811c507d`（`test(e2e): 隔离库两轮 73/73 的产物快照`） |
| 分支 | `feat/p3-frontend-experience` |
| 起始工作区 | 干净（`git status --short` 空） |
| 提交（3 个逻辑提交 + 2 个记录订正） | ① `71ed1bf` `refactor(attachment)` 存储抽象 + local 实现 + 契约测试<br>② `2981f34` `test(e2e)` 隔离库两轮产物 + `run-meta` + 安全审计<br>③ `c6beacc` `docs(governance)` 报告 + ADR-0066/0067/0068 + 台账<br>④ `c244915` `docs(journal)` 行数记录订正（123→128）<br>⑤ `f96e530` `docs(test)` 补记 `provider=minio` 真进程失败证据 |
| 最终 HEAD | **`f96e530`**（`docs(test): 补记 provider=minio 的真进程启动失败证据`） |
| 远端真实状态 | `main = 1c1194ce25efc28b2b6ce87c3e3988106aa2963a`（`git ls-remote` 实测）；`feat/p3-frontend-experience` **不存在于远端**（从未推送） |
| 工作区终态 | 干净（`git status --short` 空） |

> ④⑤ 为什么单列：④ 是数字不自洽（记录写 123，实测 128），⑤ 是"只有单测没有真进程证据"。
> 两者都不改结论，但都属"证据链上的窟窿"，按 `AGENTS §3.2` 应当期补，不留给下一轮。

**P2 冻结面**：

```text
$ git diff --name-status 9423db6..HEAD -- db/ scripts/
（空）
```

0 文件变化。本轮所有脚本改动都在 `tools/`（`verify-attachments.sh`、`e2e/run-e2e.sh`），不触碰冻结面。

## B. 附件架构

### B.1 改动前（`3c04f39` 时点）

```text
AttachmentController ── byte[] 整文件进堆 ──┐
        │                                   │
AttachmentService ── 持有 Path、调 Files ───┤  ← 业务层直接操作本地文件系统
        │   · file.getBytes() 全量读入       │
        │   · AttachmentStorage.sha256Hex    │
        ▼                                    │
AttachmentStorage（@Component 具体类）────────┘
        │  root = wxxm.attachment.root
        ▼
<root>/att/yyyyMMdd/{sha256}{ext}

SchemaReadinessChecker ── 自己 Path/Files 探针（第二处本地盘语义）
```

业务层直接依赖文件系统的位置共 4 处（详见 `docs/design/29 §1.1`）：
`AttachmentService#upload`（`storage.write`）、`#open`（`storage.resolve` + `Files.readAllBytes`）、
`AttachmentStorage.sha256Hex` 静态调用、`SchemaReadinessChecker#run`（目录探针）。

### B.2 改动后

```text
AttachmentController ── InputStreamResource 流式 ──┐
        │                                          │
AttachmentService ── 只认 storage_key ─────────────┤  ← 零 Path / 零 Files
        │   · AttachmentDigest.digest(in, 12, 10MB) │
        │   · storage.store / stat / open           │
        ▼                                          │
AttachmentStorage（接口，7 方法）                    │
        │  ← 唯一装配点 config/AttachmentStorageConfig
        ├── LocalAttachmentStorage（本轮）
        └── MinIO / S3（**未实现**）
                 ▼
<root>/att/yyyyMMdd/{sha256}{ext}   ← 布局与历史逐字节一致
```

### B.3 Provider 接口

```java
public interface AttachmentStorage {
    String provider();                                                       // "local"
    StoredObject store(String key, InputStream in, long size, String sha256);
    InputStream open(String key);
    boolean exists(String key);
    StorageMetadata stat(String key);
    void delete(String key);                                                 // 幂等
    void verifyAvailable();                                                  // 启动探针
}
```

失败语义（`StorageException` 五个子类）：`InvalidKey` / `NotFound` / `Integrity` / `WriteFailed` / `Unavailable`。
与设计稿的差异对照见 `docs/design/29 §2.1`（接口名未用 `StorageProvider`，避免与既有类名重复造成两个抽象）。

### B.4 业务层剩余的文件系统直接依赖

```text
$ grep -rln "java.io.File|java.nio.file|Files\." backend/src/main/java
backend/src/main/java/com/wxxm/service/attachment/LocalAttachmentStorage.java   ← 唯一
```

| 类 | 改动前 | 改动后 |
|---|---|---|
| `AttachmentService` | ✅ `Path` + `Files` | ❌ 零 |
| `AttachmentStorage` | ✅（就是实现） | 接口，零 |
| `SchemaReadinessChecker` | ✅ 目录探针 | ❌ 零（委托 `verifyAvailable()`） |
| `LocalAttachmentStorage` | — | ✅ 唯一持有者 |

### B.5 Local 实现范围

路径规范化、根目录限制、逐段拒绝 `..`/`.`、拒绝绝对路径与盘符、拒绝 NUL、符号链接逃逸复核、
同目录临时文件 + `ATOMIC_MOVE`、边写边算 SHA-256 与字节数、超声明大小立即中止、
失败清理临时文件、`verifyAvailable` 真写探针。逐条对应用例见 §D.1。

### B.6 MinIO / S3 是否实现

**未实现。** 具体事实：

| 项 | 状态 |
|---|---|
| 新增依赖 | **0 个**（`pom.xml` 未改） |
| `MinioStorageProvider` / `S3StorageProvider` | **不存在**（不建空壳类） |
| endpoint / bucket / ak / sk 配置 | **不存在** |
| 迁移脚本 | 未写 |
| 配 `provider=minio` 的后果 | **启动失败**（`IllegalStateException`，拒绝静默回退） |

**真进程实测（不是只有单元测试）**：

```text
$ WXXM_ATTACHMENT_PROVIDER=minio java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
exit=1
Caused by: java.lang.IllegalStateException: 附件存储 provider=minio 尚未实现（T-P317 只交付 local 实现）。
本项目拒绝在未实现时静默回退到 local：请把 wxxm.attachment.storage.provider 改回 local，
或先完成该实现并通过 Provider 契约测试
```

失败发生在 bean 装配阶段（服务根本没起来），DB 都没连——不存在"先跑起来再想办法"的中间态。

## C. 兼容性与安全

### C.1 `storage_key` 前后格式

| 项 | 结果 |
|---|---|
| 生成规则 | `att/{yyyyMMdd}/{sha256}{ext}`，`FileSignature` **未改一行** |
| 分隔符 | 恒 `/`（Windows 下也是；`Path.resolve` 负责适配） |
| 历史数据改写 | **0 行**（本轮无 `UPDATE`，无迁移） |
| 键空间实测 | 383 行 / **15 个不同键** / `att/` 380 + `demo/` 2 + `p2demo/` 1 |

### C.2 历史附件读取（`AttachmentLegacyReadIT`，3 条）

| 用例 | 断言 | 结果 |
|---|---|---|
| 抽样旧附件（**按 key 去重**取 12 个对象） | `exists` 真、`stat.size` 与库一致、读出内容 SHA-256 与库一致 | ✅ |
| `demo/` 与 `p2demo/sign/` 形态 | 抛 `NotFound`（而非 `InvalidKey`）——**键可解析、只是对象不在**（`R59`） | ✅ |
| 非内容寻址键（含子目录、无扩展名）在本机可写根上往返 | 写入/读出/哈希一致，且 `demo/../../etc/passwd` 仍被拒 | ✅ |

> 抽样为什么按 key 去重：内容寻址把 383 行压成 15 个对象（一个键被 303 行引用），
> 按行抽样会反复命中同一份文件，"抽样验证"会变成自我安慰。

### C.3 路径穿越与非法键

| 攻击形态 | 结果 |
|---|---|
| `../outside.png`、`att/../../outside.png` | `InvalidKey` |
| `..\outside.png`、`att\..\..\outside.png`（反斜杠） | `InvalidKey` |
| `att/..`、`./att/x.png`（段级 `.`/`..`） | `InvalidKey`（**比抽取前的字符串包含判断更严**） |
| `/etc/passwd`、`C:/Windows/win.ini` | `InvalidKey`（**盘符显式拒绝**：同一份数据在 Windows/Linux 行为一致） |
| 键含 `\u0000` | `InvalidKey` |
| 符号链接指向根目录外 | `InvalidKey`（`toRealPath` 复核；平台不支持建链接时该用例跳过） |

### C.4 SHA-256 与 size

| 阶段 | 改动前 | 改动后 |
|---|---|---|
| 上传算哈希 | ✅ 一次（`getBytes()` 后） | ✅ 一次（流式，64KB 缓冲） |
| 落盘校验 | ❌ 无 | ✅ provider **再算一次**，与声明比对 |
| 大小校验 | 只校验 `file.getSize()`（客户端声明） | 声明 + **实际流字节数**双向校验，写超立即中止 |
| 下载校验 | ❌ | ❌（不做全量哈希，由对账工具负责） |

### C.5 半成品处理

失败路径（哈希不符 / 大小不符 / 流中断 / 超限）均在 `finally` 删除 `.upload-*.tmp`；
覆盖同名对象失败时旧对象保持原样。用例：`shouldNotLeaveTempFilesAfterFailure`、
`shouldKeepExistingObjectIntactAfterFailures`、`shouldNotLeaveHalfWrittenObject`。

### C.6 下载权限与响应头

| 项 | 结果 |
|---|---|
| 权限模型 | **未变**：暂存件只对 `uploaded_by`；其余反查工单复用 `OrderAccessGuard#requireRead`；`bizType=5` 仅 `ADMIN`/`MGR` |
| 响应头 | **未变**：`Content-Type` / `Content-Disposition`（`attachment`，图片 `inline=true` 可内联，PDF 永不内联）/ `X-Content-Type-Options: nosniff` / `CSP: sandbox; default-src 'none'` / `Cache-Control: private, no-store` |
| `Content-Length` | 改为**存储实测大小**（原为内存字节数）；实测与库一致 |
| 文件缺失 | 仍 **404 `附件文件不可用`** |
| 字节完整性 | `AttachmentIT` 逐字节比对 + E2E `DL-INTEGRITY` 哈希比对，均通过 |

### C.7 API 兼容性

契约 `v2.3` **一个字未改**：端点 38 个、权限码 35 个、业务码、状态机、幂等 scope 全部未动。
`docs/api/README.md` 的 LF 归一化哈希因此无需重算。

## D. 测试

### D.1 Provider 契约测试（21 条）

| 组 | 用例 |
|---|---|
| 通用契约（14，`AbstractAttachmentStorageContract`） | 成功写入元数据 / 读回一致 / 不存在对象 / 重复键覆盖 / 删除 / 重复删除 / 8MB 流式 / 空文件拒绝 / 大小不符 / 哈希不符 / 写入中断 / 非法键 8 种 / 反斜杠穿越 / 根目录边界 / 失败不破坏已有对象 |
| local 专属（7） | 目录布局与历史一致 / 无 `.upload-` 残留（成功+失败）/ 错误消息不含绝对路径 / 符号链接逃逸 / 根目录不可用失败关闭 |

`AbstractAttachmentStorageContract` 是**抽象类**：将来 `MinioStorageProvider` 只需 `extends` 并实现
`newStorage(root)` + `providerUnderTest()`，同一套断言自动生效——这是"可替换"的可执行证明，而不是一句设计口号。

### D.2 后端单测与集成

| 门禁 | 结果 | 与基线的差 |
|---|---|---|
| `mvn -o -B test` | ✅ **179/179** | 149 → 179（+30：契约 21 / Provider 选择 5 / 流式摘要 4） |
| `mvn -o -B -Pit test`（真库） | ✅ **241/241** | 238 → 241（+3：`AttachmentLegacyReadIT`） |
| `-Dtest=AttachmentIT` | ✅ 10/10 | 下载改流式后**未改一行测试**仍全过（响应头/字节/权限逐条断言） |

Provider 选择 5 条：默认 local / `LOCAL` 与 ` Local ` 归一化 / 未知值失败 / `minio`+`s3` 失败（不静默回退）/ 空白值失败。

### D.3 前端

**未运行**（`vue-tsc` / `eslint` / `vitest` / `build` 均未跑）。原因：本轮**未修改 `frontend/` 任何文件**
（`git status` 可证），跑一遍只能得到与上轮相同的数字，属凑数。**不以"上轮 42/42"充作本轮结果。**

### D.4 浏览器 E2E（隔离库，2 轮）

| 轮次 | runId | 开始 | expected | unexpected | flaky | skipped | rc | 增量 |
|---|---|---|---|---|---|---|---|---|
| 1 | （改动前脚本，无 meta） | 13:50 | **73** | 0 | 0 | 0 | 0 | +35 / +19 |
| 2 | `20261103-135827` | 13:58 | **73** | 0 | 0 | 0 | 0 | +35 / +19 |

- 统计 JSON：`docs/test/e2e/t317-e2e.json`（第 2 轮原始 JSON）+ `t317-e2e-stats.tsv` + `t317-e2e-run-meta.json`
- 原始日志（本地、gitignored）：`_logs/e2e-run/{api.log,web.log,e2e.err,raw.json,raw-20261103-135827.json}`
- 产物目录：`_logs/e2e-run/artifacts-135044`、`artifacts-135827`（各 ~211 MB）
- **失败 / 跳过 / flaky 均为 0**；`run-e2e.sh` 内置统计自洽校验（非空、unexpected=0、skipped=0、errors 空、rc=0），不通过即 `exit 1`
- 启动日志确认新探针：`startup checks OK: user=wxxm_e2e_app@localhost db=wxxm_e2e_20261103_102109 schemaVersion=9 attachmentStorage=local`

附件安全审计随 E2E 重跑：`docs/test/security/attachment-audit.json`，**9 组 / 32 项全过**
（含 `DL-ORPHAN`：把本地文件改名后必须 404 且消息不含磁盘路径——该用例**只对 local provider 成立**，已在文件注释中声明）。

## E. 数据库与附件资源

| 项 | 实测 |
|---|---|
| 被测数据库 | `wxxm_e2e_20261103_102109` |
| `DATABASE()` | `wxxm_e2e_20261103_102109`（runner 每轮断言） |
| `CURRENT_USER()` | `wxxm_e2e_app@localhost`（runner 每轮断言 + 启动自检日志） |
| E2E app 授权 | `USAGE ON *.*` + `SELECT,INSERT,UPDATE,DELETE ON wxxm_e2e_20261103_102109.*`（**零全局、零跨 schema**） |
| 共享库防护 | 同一账号访问 `wxxm_test` → **`ERROR 1044 Access denied`**（反向断言，每轮执行） |
| migrator 对该 schema | 6 条表级（5×`SELECT+TRIGGER`、1×`SELECT`），仍 `ACCOUNT LOCK` |
| 七个触发器 DEFINER | 7/7 = `wxxm_migrator@localhost` |
| 隔离附件根 | `backend/_data/e2e-attachments`（`WXXM_ATTACHMENT_ROOT`）；**12 个文件 / 11 MB**（内容寻址去重，两轮未新增文件） |
| 共享库写入 | **0**：两轮跑完 `wxxm_test` 始终 **893 单 / 383 附件** |

## F. R68：口径重建与策略

### F.1 真实增量（结论）

**报告称"两轮 +140/+76"，实际是 4 次执行**（10:29 / 10:39 失败重跑 / 10:44 / 10:52），每次 +35/+19。
本轮再跑 2 次后：`893 + 6×35 = 1103`、`383 + 6×19 = 497`，与库内值完全吻合——**增量本身没有异常，错的是记账口径**。
完整证据链（DB 时间戳 / 产物目录 `.last-run.json` / 统计 JSON `startTime` / `run-meta.json`）见
`docs/design/30-e2e-resource-policy.md §1.2`。

### F.2 当前资源增长

| 资源 | 规模 | 每轮增量 |
|---|---|---|
| E2E schema | 10.7 MB | **+0.3 MB**（+35 单 / +19 行附件） |
| E2E 附件目录 | 11 MB / 12 文件 | **0 个文件**（去重） |
| `_logs` | **899 MB / 37,739 文件** | **+211~241 MB**（Playwright trace） |
| `docs/test`（入库证据） | 6.3 MB / 97 文件 | +0.1 MB |

**结论：真正的增长源是产物，不是数据库（差 700 倍）。**

### F.3 三策比较与推荐

| 维度 | A 每轮重建 | B 逐表重置 | C 累积+上限 |
|---|---|---|---|
| 安全性 | 中高 | **最低**（无外键，删错不报错） | 最高 |
| 可重复性 | 最高 | 高 | 中（样本漂移） |
| 执行时间 | 分钟级【推断】 | 秒级 | 0 |
| 资源增长 | 0 | 0 | +0.3MB 库 / **+220MB 产物** |
| 误删影响 | 中（丢现场） | **高** | 低 |
| runner 改动 | 中 | **高** | 低（本轮已完成一半） |

**推荐（已写入 `ADR-0068`）**：**C 默认 + A 作为 `--recreate` 显式开关 + 拒绝 B**。
触发重建的阈值：schema 订单数 > 2000（≈ 基线 + 30 轮）或单轮增量 > 2×。
产物四分类（入库证据 / 本地日志 / 可清理临时产物 / 永久报告），`_logs/e2e-run` 保留最近 3 轮，
**清理必须由 owner 显式执行**。

### F.4 本轮已落地（非破坏性）

`tools/e2e/run-e2e.sh` 每轮写 `run-meta.json` + `raw-<runId>.json`：

```json
{ "runId": "20261103-135827", "schema": "wxxm_e2e_...", "artifacts": "artifacts-135827",
  "before": { "repairOrder": 1068, "attachment": 478 },
  "after":  { "repairOrder": 1103, "attachment": 497 },
  "delta":  { "repairOrder": 35, "attachment": 19 },
  "stats":  { "expected": 73, "unexpected": 0, "flaky": 0, "skipped": 0 }, "exitCode": 0 }
```

### F.5 是否需要后续开发

需要，但都不在本轮：`--recreate`（依赖 `T-P305` 恢复脚本）、`_logs/e2e-run` 轮转（破坏性，需授权）、
`R63`/`R64` 的固定样本化、E2E schema 数量上限告警。

## G. 风险与下一轮

| 风险 | 说明 | 处置 |
|---|---|---|
| MinIO/S3 未实现 | `R50` 未关闭，多实例仍不成立 | 接入步骤已写进 `docs/design/29 §5`（先过契约测试再谈接线） |
| 大文件两遍流 | 上传要读两次流（10MB 上限下可接受） | 若上限提到 100MB，应改"staging + 单遍哈希 + 提交"，属独立改动 |
| 存储迁移风险 | 换 provider 时旧键必须能逐个 copy + 校验 | 迁移脚本未写；校验可复用对账工具的分类思路 |
| 未完成的测试 | 前端未跑（未改前端）；无独立 QA；性能未复测 | 下一轮若改业务语义应补 QA |
| `T-P316` 依赖 | 扫描挂点需要"写入前后"的稳定接口——本轮已提供 `store` 前后各一处钩位 | 但**扫描失败策略**仍未定，属产品决策 |
| 下一批工作 | 定扫描失败策略 → `T-P316`；`T-P319`/`T-P314` 需解冻或授权 | 见 `HANDOFF §6` |
