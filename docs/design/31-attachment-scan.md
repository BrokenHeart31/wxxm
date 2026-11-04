# 附件病毒扫描：实施记录（`T-P316` / `R49`）

> 日期：2026-11-04 · 状态：**已实施（同步拒收，fail-closed）** · 决策：`ADR-0069`
> 上游设计稿：`docs/design/27-attachment-scan-and-storage.md §一`（2026-11-02，方案未落地）
> 关联：`ADR-0061`（附件安全四条）、`ADR-0067`（存储抽象）、`T-P317`（存储）、`T-P321`（隔离 E2E）
> **本文只写"改了什么、为什么、边界在哪"**；决策正文在 `DECISIONS.md`，跑出来的数字在 `docs/test/2026-11-04-t316-attachment-scan.md`。

---

## 一、结论先行

| 问题 | 答案 |
|---|---|
| 扫描是同步还是异步 | **同步**：在上传请求内完成，扫完才落库 |
| 扫描失败怎么办 | **拒收**（fail-closed）：不落库、不落正式存储 |
| 有"待扫描"状态吗 | **没有**，也没有隔离区、重试队列、人工放行 |
| 数据库改了吗 | **没有**（`db/` 0 文件变更，无迁移） |
| 扫描服务挂了会怎样 | 应用照常启动、其它业务可用；**上传返回 503** |
| 现在能检出真实病毒吗 | **接上 clamd 就能**；本机无引擎，E2E 用 `fake`，真实引擎用例 `ClamAVLiveIT` 本轮 **Skipped（未执行）** |

> **一句话边界**：本轮交付的是"**扫描不通过就进不了业务**"的闭环与可替换的引擎接口；
> 不是"已经拥有生产级病毒检测能力"。后者取决于部署环境是否有 clamd 与有效签名库。

---

## 二、修改前（`9423db6..c1a004e` 的现状）

```text
POST /attachments
  → 大小（≤10MB）→ 魔数白名单 → 归属/权限
  → 摘要（sha256 + 头 12 字节 + 实际大小）
  → 暂存去重 → INSERT attachment → storage.store → 返回
```

**没有任何内容安全检查**。`ADR-0061` 当时明确登记："本机无引擎、无隔离沙箱，不写'已做病毒扫描'"。
下载侧只有 `nosniff` + `CSP sandbox` + `attachment` 三件套——它降低"在浏览器里被打开"的风险，
但**不改变"恶意文件已经躺在正式存储里"这个事实**。

---

## 三、修改后（目标链路）

```text
HTTP 上传（multipart，≤10MB）
   │
   ├─ ① 大小校验（FileSignature.requireAllowedSize）
   ├─ ② 魔数嗅探（只读前 12 字节）+ 声明 MIME 反查
   ├─ ③ 归属与权限（bizId 解析 / OrderAccessGuard.requireWrite）
   │
   ├─ ④ ScanProvider.scan(流, 声明大小)         ← 同一遍流算 SHA-256（64KB 缓冲）
   │      │
   │      ├─ INFECTED   → 422 + 4501 ─┐
   │      ├─ UNAVAILABLE→ 503 + 4502  ├─► 不写存储、不写 attachment 行
   │      ├─ TIMEOUT    → 503 + 4503  │   （`stored=false` 进日志）
   │      └─ ERROR      → 503 + 4504 ─┘
   │
   ├─ ⑤ 暂存去重（同人 / 同 sha256 / biz_id=0）
   ├─ ⑥ INSERT attachment（拿到 id，同事务）
   ├─ ⑦ AttachmentStorage.store(key, 新流, size, sha256)
   │      └─ provider 复算 SHA-256 与字节数：**必须等于第 ④ 步**
   └─ ⑧ 提交；若回滚 → 清理本次新写入对象（见 §6）
```

### 3.1 为什么扫描要放在"暂存去重"之前

把去重放在扫描前，就存在一条"命中已有暂存件 → 直接返回 200"的路径，**未经本次扫描**。
虽然命中的是同一份内容、理论上已被扫过，但那条路径无法自证（历史行可能早于扫描上线）。
现在的顺序让"每一次成功返回 200 的上传，都刚刚被扫过一次"成为**无条件事实**。
代价只是重复上传时多扫一遍（≤10MB），这个代价换来的是一条不需要解释的规则。

### 3.2 读几次流 / 内存 / 上限

| 阶段 | 读取量 | 缓冲 | 说明 |
|---|---|---|---|
| 魔数嗅探 | ≤12 字节 | 12B | 只读文件头，不缓冲 |
| 扫描 + 摘要 | 全量（≤10MB） | 64KB | `DigestInputStream` 与扫描器共用同一遍读 |
| 落盘 | 全量（≤10MB） | 64KB | provider 边写边算，复算哈希 |

**最多两遍全量 + 一次 12 字节**，堆占用恒定为 64KB 量级，与文件大小无关。
第 ④ 步与第 ⑦ 步的 SHA-256 必须相等——这把"扫描的字节"与"落盘的字节"锁成同一份，
封住了"扫 A 存 B"的 TOCTOU 窗口（不一致时 `StorageException.Integrity` → 上传失败）。

`MultipartFile#getInputStream()` 在 Spring 的标准解析器下可重复打开（小文件在内存、>1MB 落容器临时文件，
`file-size-threshold=1MB`）。因此**不需要**自建 staging 目录；若将来换用不可重读的流式解析，
必须改为"受控 staging + 单遍哈希"，**不得**退回 `readAllBytes`。

---

## 四、`ScanProvider` 与五值语义

```java
public interface ScanProvider {
    String provider();                                   // clamav / fake
    ScanResult scan(InputStream content, long declaredSize);
    ScanReadiness readiness();                           // 启动自检 / 排障，不抛异常
}
```

| 结论 | 含义（由 provider 负责证明） | 业务处置 | HTTP |
|---|---|---|---|
| `CLEAN` | 扫描**确实完成**，引擎明确未发现威胁 | 允许落库 | 200 |
| `INFECTED` | 引擎明确检出，**且带签名名** | 拒收 | 422 + 4501 |
| `UNAVAILABLE` | 连不上 / 未启动 / 病毒库不可用 | 拒收 | 503 + 4502 |
| `TIMEOUT` | 超过明确时限 | 拒收 | 503 + 4503 + `Retry-After: 1` |
| `ERROR` | 空响应 / 无终止符 / 无法解析 / 检出却无签名名 | 拒收 | 503 + 4504 |

**为什么不是 boolean**：`boolean` 只有两个格子，而现实有五种结局；把后四种压成 `false` 后，
调用方一定会写出 `if (!clean) { log.warn(...); }` 然后继续——那不是"处理失败"，是"记录失败"。
五值闭集 + `ScanStatus.allowsStorage()` 让"只有 CLEAN 能过"成为类型层面的事实，
新增第六种结论时编译器会逼所有 `switch` 表态。

**异常分层**：上传流本身读失败（客户端断流）抛 `ScanInputException` → `400`；
扫描服务故障走 `ScanResult` → 四类 `AttachmentScanRejectionException` 子类 → 单一异常出口。
两者语义相反，不能合成一个 `IOException`。

---

## 五、ClamAV 实现

### 5.1 为什么是 `clamd` 而不是 `clamscan`

`clamscan` 每次启动都要重新加载上百 MB 签名库，等于把"上传延迟"与"进程创建 + 内存映射"绑定；
并发上传时会同时起 N 个进程。`clamd` 常驻、加载一次、经 socket 提供 `INSTREAM`，
且天然支持"连接超时 / 读超时 / 整体超时"三档控制。**本项目不实现"每次上传起进程"的路径。**

### 5.2 协议（逐条对齐官方 `clamd` 协议）

```text
C→S  "zINSTREAM\0"                z 前缀 = 响应以 NUL 结尾
C→S  [4B 大端长度][数据] ...      分块，64KB/块
C→S  [0x00000000]                 终止
S→C  "stream: OK\0"               → CLEAN
S→C  "stream: <签名> FOUND\0"     → INFECTED
S→C  "…ERROR\0"                   → ERROR / UNAVAILABLE（病毒库未就绪）
C→S  "zPING\0"    → "PONG\0"
C→S  "zVERSION\0" → "ClamAV 1.4.2/27262/Wed Nov  5 08:00:00 2025\0"
```

解析纪律：响应**必须**有 NUL 终止符；空响应、缺终止符、超长（>4KB）、无法识别一律 `ERROR`。
`readReply` 不做"读到 EOF 就当完整"的宽容——那是把半截响应变成结论。

### 5.3 超时

| 超时 | 默认 | 触发后的结论 |
|---|---|---|
| 连接 | 2s | `UNAVAILABLE`（服务没起来） |
| 单次读 | 15s | `TIMEOUT` |
| 整体扫描 | 30s | `TIMEOUT`（看门狗**关闭连接**，让阻塞读立刻失败） |

整体超时用看门狗而不是"依赖每次 read 都守时"：对端可以在发送响应头之后挂死，
只靠 `SO_TIMEOUT` 只能保证"每次读有上限"，不能保证"整次扫描有上限"。

### 5.4 连接方式与暴露面

- **优先 unix domain socket**（`wxxm.attachment.scan.clamav.socket`）：同机部署的首选，没有 TCP 端口；
- **TCP 只允许回环**：`host` 解析后每个地址都必须是 loopback，否则**启动失败**；
  非回环必须显式 `allow-remote-tcp=true`（启动日志 WARN）——clamd 无认证，暴露即等于给出一个
  免认证的"扫描/探测"接口。

### 5.5 病毒库与就绪

`readiness()` 依次做三件事，任一不满足即 `ready=false`：

1. `PING` → 必须 `PONG`；
2. `VERSION` → 必须能解析出 `引擎/签名版本/日期`；签名版本为空或 `0` 判"未加载"；
   签名日期早于 `max-signature-age-days`（默认 **7 天**，`<=0` 关闭）判"过期"；
3. **容量探测**（默认开）：用**满额 10MB 零字节**跑一次真实 `INSTREAM`。
   clamd 协议没有"查询 `StreamMaxLength`"的命令，只能靠"发满额看它拒不拒"来验证。
   返回 ERROR（size limit）→ `streamLimitOk=false` → 未就绪。

> **未就绪不阻止启动**（见 §7），但会让每一次上传在真连一次后得到 `503`。
> 这是刻意的：把"扫描不可用"变成"上传不可用"，而不是"上传可用但没人检查"。

### 5.6 日志纪律

| 记录 | 不记录 |
|---|---|
| `traceId`（MDC）、结论类别、耗时、字节数、`sha256`、`bizType`、`provider`、`stored=false` | 文件内容、原始文件名、`storage_key`、绝对路径、socket 路径、协议原文、签名库路径 |

签名名（`threatName`）只进服务端日志，**不进 HTTP 响应**：它暴露引擎版本与检测能力，对攻击者有用、对用户无用。

---

## 六、失败清理与残余竞态

扫描通过但后续失败（落盘失败 / 事务提交失败）时，磁盘上可能留下一个没有任何 `attachment` 行指向的文件
——`R51` 的孤儿文件，且**不可追溯**。处理方式：

```text
store 之前：preexisting = storage.exists(key)
store 成功：注册 TransactionSynchronization
回滚后：   if (!preexisting && countByStorageKey(key) == 0) storage.delete(key)
```

三个约束：

1. **只在"写前不存在"时注册清理**：对象已存在说明它是别人的（内容寻址共享），不能删；
2. **回滚后再查一次引用**：同 `sha256` 可能被多行共享（实测 383 行只对应 15 个键），有引用就保留；
3. **清理失败只记日志**：原始失败才是要报告的，清理失败会由 `tools/verify-attachments.sh` 暴露。

**残余竞态（如实声明）**：两个并发上传同一内容，A 先 `store` 未提交，B 此时回滚并检查"无行引用"→ 删除，
随后 A 提交 → A 的行指向一个已删除的对象。窗口是"B 的 afterCompletion 与 A 的 commit 之间"，
概率极低且需要同内容并发 + 一方失败；后果是该行下载 404（可重传恢复），不是数据泄漏。
彻底消除需要"引用计数 + 延迟删除"或"对象所有权表"，那属于新的数据模型，本轮不做（`ADR-0069`）。

---

## 七、配置矩阵

```yaml
wxxm.attachment.scan:
  provider: ${WXXM_ATTACHMENT_SCAN_PROVIDER:clamav}
  clamav: { socket, host, port, connect-timeout-ms, read-timeout-ms, scan-timeout-ms,
            max-signature-age-days, probe-stream-limit, allow-remote-tcp }
  fake:   { mode: echo|clean|infected|unavailable|timeout|error }
```

| 配置 | 结果 |
|---|---|
| 不配 / `clamav` | `ClamAvScanProvider`（**不配置 ≠ 不扫描**） |
| `fake` + 非 prod | `FakeScanProvider` + 启动 WARN |
| `fake` + `prod` | **启动失败**（"生产不允许假扫描"） |
| `clamd` / `local` / 空串 / 拼错 | **启动失败** |
| TCP 非回环 + 未允许 | **启动失败** |
| 超时 ≤0 / 端口越界 | **启动失败** |

**为什么默认是 `clamav` 而不是 `fake`**：默认值的语义是"什么都不配时最安全的解释"。
`fake` 作为默认会让一次漏配变成"所有文件都被判定为安全"，而 `clamav` 作为默认最多让上传不可用——
后者是**可用性事故**，前者是**安全事件**。

**为什么扫描服务不是启动强制依赖**：售后主流程（建单、诊断、报价、质检、交付）不依赖上传。
把 clamd 设为硬依赖，会让"扫描服务重启 30 秒"升级为"全站不可用"。
但上传侧没有降级：不可用就是 `503`，不是"跳过扫描"。

---

## 八、与相邻任务的关系

| 任务 | 关系 |
|---|---|
| `T-P317` 存储抽象 | 扫描在 `store` 之前；`AttachmentStorage` 一行未改；回滚清理复用 `delete()` / `exists()` |
| `T-P318` 对账 | 孤儿文件的最终发现手段；本轮清理只覆盖"回滚窗口"，崩溃窗口仍靠对账 |
| `T-P321` 隔离 E2E | E2E 后端以 `WXXM_ATTACHMENT_SCAN_PROVIDER=fake` 启动；不写共享库 |
| `R50` 对象存储 | 接 MinIO 后 `store` 语义不变，扫描位置不变；`delete` 幂等语义已具备 |
| `R57` 多态 `biz_id` | 本轮未改；扫描不改变归属规则 |

---

## 九、本轮明确没做

| 没做 | 原因 |
|---|---|
| `scan_status` / `scan_engine` / `scanned_at` 列 | 产品决策：无持久化扫描状态；且需解冻 `db/` |
| 异步扫描队列 / 隔离区 / 人工放行 / 重试队列 | 同上；将来要做必须新立 ADR + 数据模型 |
| 真实 ClamAV 实跑 | 本机无 clamd、无 Docker/WSL，`clamav.net` 与 GitHub 在代理下不可达；`ClamAVLiveIT` 记 **Skipped** |
| MinIO / S3 | `R50`，与扫描无关 |
| 附件删除端点 | 契约冻结；删除涉及审计与法务口径 |
| 按 `sha256` 缓存扫描结果 | 会引入"这一份内容以前扫过"的隐式状态；当前每次上传都真扫 |

---

## 十、真实引擎的启用步骤（下次不用重新论证）

```bash
# 1) 起一个只绑回环的 clamd（首次启动会 freshclam 拉库，可能数分钟）
docker compose -f tools/clamav/docker-compose.yml up -d

# 2) 等 PING，再跑真实引擎用例（干净 PDF / EICAR / 停服 UNAVAILABLE）
bash tools/clamav/run-live-test.sh

# 3) 让应用接上它（同机部署优先 unix socket）
export WXXM_ATTACHMENT_SCAN_PROVIDER=clamav
export WXXM_CLAMAV_SOCKET=/run/clamav/clamd.sock   # 或 WXXM_CLAMAV_HOST/PORT
```

生产额外要求：`StreamMaxLength ≥ 10M`（启动探测会验证）、`MaxFileSize`/`MaxScanSize` 覆盖上传上限、
`freshclam` 定时更新且监控签名日期（超过 7 天本应用会把上传判为 `503`）。
