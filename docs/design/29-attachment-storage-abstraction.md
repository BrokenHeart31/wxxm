# 附件存储抽象：实施记录（`T-P317` / `R50`）

> 日期：2026-11-03 · 状态：**已实施（local 实现）** · 决策：`ADR-0067`
> 上游决策稿：`docs/design/27-attachment-scan-and-storage.md §二`（2026-11-02，只定方案未落地）
> 关联：`ADR-0061`（附件安全边界）、`R51`（库↔盘对账）、`R59`（3 个种子附件缺文件）、`T-P316`（病毒扫描）
> **本文只写"改了什么、为什么、边界在哪"**；"做了什么决策"在 `DECISIONS.md`，"跑出了什么"在 `docs/test/2026-11-03-t317-storage-abstraction.md`。

---

## 一、修改前架构（抽取前，`9423db6..3c04f39` 现状）

```text
AttachmentController
   │  POST /attachments            GET /attachments/{id}
   ▼
AttachmentService ────────────────┬── 直接持有 java.nio.file.Path
   │  sha256(byte[])              │   storage.write(key, stream)
   │  storageKey(day,sha,kind)    │   storage.resolve(key) → Files.readAllBytes
   ▼                              ▼
AttachmentMapper            AttachmentStorage（@Component，具体类）
   │                              │   root = wxxm.attachment.root
   ▼                              ▼
 attachment 表                本地磁盘 <root>/att/yyyyMMdd/{sha256}{ext}
```

### 1.1 业务层直接操作文件系统的位置（逐条核实）

| # | 位置 | 原代码 | 说明 |
|---|---|---|---|
| 1 | `AttachmentService#upload` | `storage.write(key, new ByteArrayInputStream(bytes))` | 业务层决定"写到哪" |
| 2 | `AttachmentService#open` | `Path path = storage.resolve(...)` + `Files.readAllBytes(path)` | 业务层拿到**绝对路径**并自行读文件；整文件进堆 |
| 3 | `AttachmentService#upload` | `AttachmentStorage.sha256Hex(bytes)` | 静态方法挂在存储类上，业务层直接引用 |
| 4 | `SchemaReadinessChecker#run` | `Path.of(root)` / `Files.isDirectory` / `Files.isWritable` / `createTempFile` | **启动自检第二处**独立实现本地盘语义 |
| 5 | `AttachmentStorage`（自身） | `Files.copy` / `Files.move` / `toRealPath` | 属于存储实现，合理；问题在于它是**唯一且具体的**实现 |

第 1~2 项是真正的耦合：业务层不但知道"有本地盘"，还知道"路径长什么样"（`Path` 类型泄漏）。
第 4 项更隐蔽：即使把 `AttachmentService` 抽干净，启动自检仍会在对象存储环境下报"附件根目录不存在"。

### 1.2 `storage_key` 的产生、保存、解析

| 阶段 | 位置 | 规则 |
|---|---|---|
| 生成 | `FileSignature#storageKey(dayKey, sha256, kind)` | `"att/" + yyyyMMdd + "/" + sha256 + ext`，`ext` **由嗅探类型决定**，不用用户文件名 |
| 保存 | `attachment.storage_key`（`VARCHAR(255)`，普通索引） | **不存 URL、不存绝对路径、不存 bucket** |
| 解析 | `AttachmentStorage#resolve` | 根目录 + 相对键 → 绝对路径；越界/`..`/符号链接逃逸一律拒绝 |
| 出网 | 从不 | `AttachmentVO` 无 `storageKey` 字段（`AttachmentIT` 有一条专门断言） |

### 1.3 上传时的临时文件

- **容器层**：`spring.servlet.multipart.file-size-threshold=1MB`，超过 1MB 由 Tomcat 落临时文件（容器管理，应用不碰）；
- **应用层**：`AttachmentStorage#write` 先在目标目录创建 `.upload-*.tmp`，`Files.copy` 写入后 `ATOMIC_MOVE` 到目标，`finally` 删临时文件；
- **内存**：`file.getBytes()` 把整文件读成 `byte[]`（≤10MB）——这是抽取前最大的隐患，见 §3.2。

### 1.4 下载时的权限、归属与响应头

```text
GET /attachments/{id}
  → AttachmentMapper.findById        （行不存在 → 404）
  → requireReadable(row, principal)  （暂存件只看 uploaded_by；其余反查所属工单复用 OrderAccessGuard.requireRead）
  → storage.resolve(key) + readAllBytes（文件缺失/键非法 → 一律 404「附件文件不可用」）
  → 响应头：Content-Type / Content-Disposition(attachment|inline) / Content-Length
           + X-Content-Type-Options:nosniff + CSP:sandbox + Cache-Control:private,no-store
```

`inline=true` 只对 JPEG/PNG/WebP 生效；PDF 永远 `attachment`。

### 1.5 删除：**没有删除**

这是本轮**最重要的现状纠正**：

| 说法 | 事实（`【已核实】`） |
|---|---|
| "附件删除流程" | **不存在**。`AttachmentController` 只有 `POST` 与 `GET`；`AttachmentService` 无删除方法；契约 `v2.3` 的 38 个端点里没有附件删除 |
| 逻辑删除 | 表有 `deleted_at` 列（统一规范），但附件业务从不写它 |
| 物理删除 | 只在存储实现内部清理**临时文件**（`.upload-*.tmp`、`.probe-*`），不删已提交对象 |

因此：**附件只增不减**。`R51` 说的"崩溃窗口留孤儿文件"与 `R59` 的"3 个种子附件缺文件"都是这个前提下的现象。
本轮只在 Provider 接口上提供 `delete()`（幂等，供将来"暂存件过期清理"与对象存储迁移使用），
**不新增 HTTP 删除端点**（契约冻结，且删除附件涉及审计与法务口径，应单独立项）。

### 1.6 SHA-256 计算的阶段

| 阶段 | 是否计算 | 说明 |
|---|---|---|
| 上传 | ✅ 一次 | `AttachmentStorage.sha256Hex(bytes)`，用于生成内容寻址键 + 写 `attachment.sha256` |
| 落盘 | ❌ 抽取前不算 | 写完就算成功，**没有校验落盘内容与声明一致** |
| 下载 | ❌ | 只按 `Content-Length` 返回，不做哈希校验（避免每次读盘都全量哈希） |
| 对账 | ✅ | `tools/verify-attachments.sh` 用 `sha256sum` 逐文件复核 |

抽取后的变化：落盘时**再算一次**并与声明比对（§3.2），即上传路径变成"两遍独立哈希"。

### 1.7 历史路径与新路径是否不一致——**不一致，且有 3 种形态**【已核实】

`wxxm_test.attachment` 实测（`GROUP BY SUBSTRING_INDEX(storage_key,'/',1)`）：

| 前缀 | 行数 | 样例 | 来源 |
|---|---|---|---|
| `att/` | 380 | `att/20261030/c414cd…ce77.png` | 应用上传（内容寻址） |
| `demo/` | 2 | `demo/2026/10/8800007.png` | 演示种子（**带 id 的文件名、含年月子目录**） |
| `p2demo/` | 1 | `p2demo/sign/143215` | 演示签名（**连扩展名都没有**） |

补充事实：383 行只对应 **15 个不同 `storage_key`**、磁盘上 **12 个文件**——内容寻址把重复上传压成了同一对象。
缺的 3 个正是 `demo/`×2 + `p2demo/`×1，即 `R59` 既存缺陷。

**结论**：键空间**不是单一形态**。任何"只认 `att/…`"的实现都会让 `demo/` 与 `p2demo/` 的 3 行永久 404。
本轮的做法是：Provider **按通用相对键**处理（不假设前缀、不假设有扩展名），
`AttachmentLegacyReadIT` 用三种形态各写一遍读一遍来固化这条性质。

### 1.8 哪些能抽象、哪些必须留在业务层

| 关注点 | 归属 | 理由 |
|---|---|---|
| 字节存取、原子性、根目录限制、临时文件 | **Provider** | 换后端时必须整体替换 |
| 启动可写探针 | **Provider**（`verifyAvailable`） | 对象存储没有"目录"，探针语义必须由实现定义 |
| 键的**生成规则**（`att/日期/哈希.ext`） | **业务层**（`FileSignature`） | 键是数据库事实，不能随实现漂移 |
| 键的**合法性校验** | **Provider** | 防穿越是存取安全的一部分 |
| 类型嗅探、大小上限、文件名消毒 | **业务层**（`FileSignature`） | 纯策略，与存储无关，可脱框架单测 |
| 归属、权限、去重、`biz_id` 三态 | **业务层**（`AttachmentService`） | 业务规则，换存储不该变 |
| 下载响应头（`nosniff`/`CSP`/`Disposition`） | **Controller** | 与存储无关，属 HTTP 契约 |

---

## 二、修改后架构

```text
AttachmentController ──(InputStreamResource 流式响应)──┐
        │                                              │
        ▼                                              │
AttachmentService ── 只认 storage_key，不认路径 ────────┤
        │   · digestOf(file)  → sha256 + 头 12 字节 + 实际大小（64KB 缓冲）
        │   · storage.store(key, in, size, sha)
        │   · storage.stat(key) / storage.open(key)
        ▼
AttachmentStorage（接口，7 个方法）  ← 唯一装配点 AttachmentStorageConfig
        │                              provider=local（默认） / minio,s3 → 启动失败
        ├── LocalAttachmentStorage（本轮实现）
        └── MinioStorageProvider / S3StorageProvider（**未实现**，见 §5）
                 │
                 ▼
        <root>/att/yyyyMMdd/{sha256}{ext}（布局与历史完全一致）
```

### 2.1 接口（最终形态，非设计稿原样）

```java
public interface AttachmentStorage {
    String provider();                                                  // "local"
    StoredObject store(String key, InputStream in, long size, String sha256);
    InputStream open(String key);
    boolean exists(String key);
    StorageMetadata stat(String key);
    void delete(String key);                                            // 幂等
    void verifyAvailable();                                             // 启动探针
}
```

与 `docs/design/27` 的设计稿差异（**以实际代码为准**）：

| 设计稿 | 实际 | 原因 |
|---|---|---|
| 接口名 `StorageProvider` | `AttachmentStorage` | 原具体类就叫 `AttachmentStorage`，另起 `StorageProvider` 会同时存在两个语义重复的抽象名 |
| `void put(...)` | `StoredObject store(...)` | 返回**实测** size/sha，业务层可直接核对，不必二次 stat |
| `long size(String)` | `StorageMetadata stat(String)` | 留出"未来补 etag/lastModified"的位置，不改变方法签名 |
| 未定义异常 | `StorageException` + 5 个子类 | 设计稿没写失败语义，实现时必须补（否则又是一把 `IOException`） |
| 未定义启动探针 | `verifyAvailable()` | 否则启动自检只能继续自己碰文件系统 |
| 未定义配置项 | `wxxm.attachment.storage.provider` | 选择机制必须显式且 fail-fast |

### 2.2 业务层剩余的文件系统直接依赖（`【已核实】`）

`grep -rn "java.io.File|java.nio.file|Files\." backend/src/main/java`：

| 类 | 抽取前 | 抽取后 |
|---|---|---|
| `AttachmentService` | ✅ 有（`Path`/`Files`） | ❌ **零** |
| `AttachmentStorage` | ✅（就是实现） | 接口，零 |
| `LocalAttachmentStorage` | — | ✅ 唯一持有 `Path`/`Files` 的类 |
| `SchemaReadinessChecker` | ✅（探针） | ❌ **零**（改为 `storage.verifyAvailable()`） |

结论：本地文件系统 API 现在**只出现在 `LocalAttachmentStorage` 一个文件里**。

---

## 三、兼容性与安全

### 3.1 `storage_key` 前后格式

| 项 | 抽取前 | 抽取后 |
|---|---|---|
| 生成规则 | `att/{yyyyMMdd}/{sha256}{ext}` | **完全一致**（`FileSignature` 未改） |
| 分隔符 | `/` | **完全一致**（Windows 上也不变） |
| 数据库已有值 | 383 行 | **0 行被改写**（本轮无 `UPDATE` 语句，无迁移） |
| 历史非 `att/` 形态 | 3 行 | 仍可解析（`AttachmentLegacyReadIT` 固化） |

### 3.2 上传路径：从"读完再写"到"两遍流 + 双向校验"

```text
抽取前： getBytes() → byte[]（≤10MB 全在堆） → sha256(bytes) → write(stream)
抽取后： ① digestOf(file)  一遍流：sha256 + 头 12 字节 + 实际大小（堆占用恒定 64KB）
        ② FileSignature.sniff(head) / requireDeclaredMatches / requireAllowedSize
        ③ storage.store(key, 新流, 实测大小, 实测哈希)
             └─ provider 再算一遍 sha256 与字节数，不一致 → Integrity 异常 + 清临时文件
```

新增的两条保护（抽取前没有）：

1. **落盘内容自校验**：以前"写成功"就算成功，磁盘写坏/流被截断都不会被发现；现在 provider 边写边算，不一致就拒绝提交；
2. **期望大小是上限**：写超立即中止（不再"先写完再报错"），避免被一个谎报大小的请求把磁盘写满。

### 3.3 下载路径：从"整文件进堆"到"流式"

- `AttachmentService#open` 返回 `InputStream` + **存储实测大小**；
- Controller 用 `InputStreamResource` 交给容器按块搬运，`Content-Length` 取实测值（不是库里的历史值）；
- 响应头逐项未变（`nosniff` / `CSP sandbox` / `Disposition` / `Cache-Control`）；
- 文件缺失 → 仍是 `404 附件文件不可用`（**契约行为零变化**）。

### 3.4 路径穿越与非法键

`LocalAttachmentStorage#resolveInsideRoot` 在原有校验上收紧了三处：

| 校验 | 抽取前 | 抽取后 |
|---|---|---|
| 空键 / 绝对路径（`/x`） | ✅ 拒绝 | ✅ 拒绝 |
| `contains("../")` / `contains("./")` | ✅ | ✅ **改为逐段判断**，额外挡住 `att/..`、`att/.` |
| 盘符前缀（`C:/x`） | ❌ 在 Linux 上会被当成相对名（行为随 OS 变） | ✅ **显式拒绝**（键由服务端生成，本不该有盘符） |
| NUL 字节 | ❌ 未显式检查 | ✅ 显式拒绝 |
| 符号链接逃逸 | ✅ `toRealPath` 复核 | ✅ 保留（有专门用例） |

### 3.5 半成品处理

- 写临时文件（`.upload-` 前缀，同目录）→ 校验通过 → `ATOMIC_MOVE`；
- 任一失败路径（哈希不符 / 大小不符 / 流中断 / 超限）都会在 `finally` 删除临时文件；
- 覆盖已有对象失败时，**旧对象保持不变**（有专门用例 `shouldKeepExistingObjectIntactAfterFailures`）。

### 3.6 日志脱敏（顺手修掉的一个既存缺陷）

`HANDOFF.md §7.7` 记录：抽取前 `AttachmentService#open` 的 error 日志打印 `storage_key`
（"运维日志等于一份可枚举的路径清单"）。
本轮改为只打印 `attachmentId` + `provider` + 异常类别名，**不再打印键**。

---

## 四、Provider 选择机制

```yaml
wxxm:
  attachment:
    root: ${WXXM_ATTACHMENT_ROOT:_data/attachments}
    storage:
      provider: ${WXXM_ATTACHMENT_PROVIDER:local}
```

| 配置值 | 行为 |
|---|---|
| 不配 / `local` / `LOCAL` / ` Local ` | 本地实现（归一化：trim + 小写） |
| `minio` / `s3` | **启动失败**："尚未实现…拒绝在未实现时静默回退到 local" |
| 其它任何值（含空白） | **启动失败**："未知的附件存储 provider" |

- 没有任何请求参数、Header、数据库字段能改变实现；
- 同一环境启动后实现固定（Spring 单例 Bean）；
- `AttachmentStorageConfigTest` 5 条用例覆盖上述三行。

---

## 五、MinIO / S3：**未实现**（能力边界声明）

本轮**没有**引入对象存储。以下都是事实，不是待办清单的修饰：

| 项 | 状态 |
|---|---|
| 新增依赖 | **0 个**（未引入 minio-java / aws-sdk） |
| `MinioStorageProvider` / `S3StorageProvider` 类 | **不存在**（不建空壳类：不会被实例化的类只能证明类名存在） |
| 对象存储端点/bucket/密钥配置 | **不存在** |
| 多实例共享存储 | **仍不成立**（`R50` 未关闭） |
| 迁移脚本（local → 对象存储） | 未写 |

**将来接入的最小步骤**（写在这里是为了"下次不用重新论证"）：

1. 立 ADR + 在 `pom.xml` 加 SDK（需评估体积与许可）；
2. 写 `MinioStorageProvider implements AttachmentStorage`，**先过 `AbstractAttachmentStorageContract`**；
3. `AttachmentStorageConfig` 增加一个分支（`case "minio"`），配置项补齐 endpoint/bucket/ak/sk（全部走环境变量）；
4. 迁移：按 `storage_key` 批量 copy → 逐 key 比对 size+sha256（复用 `verify-attachments.sh` 的分类思路）→ 切换 provider → 保留本地文件 N 天作为回滚窗口。

---

## 六、`tools/verify-attachments.sh` 的适用范围（本轮显式化）

该脚本**直接读文件系统**，不经过 Provider 接口。因此：

| 部署 | 脚本结论的正确解读 |
|---|---|
| `provider=local` | MISSING_FILE = "库有记录、本地盘没有对象"（当前 3 项，全部是 `R59` 的演示件） |
| `provider=minio/s3` | **结论无效**。本地目录为空不代表对象存储为空 |

本轮改动：脚本开头声明适用范围；检测到 `WXXM_ATTACHMENT_PROVIDER != local` 时**拒绝出报告**（`exit 2`），
而不是产出一份会被误读的对账结果。

同样地，`frontend/e2e/security-attachments.spec.ts` 的"文件被移走"用例**直接改本地文件**，
它天然只在 local provider 下成立——这一点写进了该文件的注释与测试报告，未做伪装。

---

## 七、本轮明确没做

| 没做 | 原因 |
|---|---|
| MinIO / S3 真实实现 | 无基础设施；空壳实现不构成"支持" |
| 附件删除端点 | 契约冻结；删除涉及审计与法务口径，应单独立项 |
| 附件病毒扫描 | `T-P316`，依赖"扫描失败如何表现"的产品决策 |
| 改 `db/`（迁移、表结构） | P2 冻结面；键格式不变，本就不需要 |
| 把 `storage_key` 改成 URL / 加 bucket 列 | 会让数据与实现耦合，违背 `ADR-0061` |
