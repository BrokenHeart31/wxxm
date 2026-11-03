# 2026-11-03 · T-P317 附件存储抽象 + R68 治理（主理人 Agent）

> 目标：把"业务层直接写本地盘"改成"业务层只认 `storage_key`"，同时把 R68 的数字口径查清并给出策略。
> 本文只写**判断与踩坑**；结论在 `docs/test/2026-11-03-t317-storage-abstraction.md`，规则在 `DECISIONS.md`。

---

## 1. 动手前查到什么（按 AGENTS §3.3 先检索）

| 查了什么 | 结论 | 是否采用 |
|---|---|---|
| `docs/design/27-attachment-scan-and-storage.md §二` | 只有方案（`StorageProvider` 4 方法），未实施；明确写"真正抽取属重构，需独立任务" | 采用其"键与契约不变"的约束，**接口签名不照抄**（见 §3.1） |
| `docs/test/2026-11-03-e2e-isolation.md §G` | 明确 `T-P317` 先于 `T-P316`，理由：扫描挂点依赖存储接口稳定 | 采用，本轮只做存储 |
| `HANDOFF.md §7.7` | 已知缺陷：读取失败的 error 日志打印 `storage_key` | **顺手修掉**（改日志字段） |
| `.agents/skills/` | 无相关技能 | — |
| 官方/框架行为 | `ResourceHttpMessageConverter` 会在写完响应后关闭 `InputStream` | 采用（下载改流式的前提） |

## 2. 关键判断（每条都能被反驳，所以写清理由）

### 2.1 接口叫 `AttachmentStorage`，不叫 `StorageProvider`

设计稿写的是 `StorageProvider`。但**原具体类就叫 `AttachmentStorage`**，如果新接口另起名，
项目里会同时存在 `AttachmentStorage`（旧类）与 `StorageProvider`（新接口）两个语义重复的名字，
下一个人必须先读代码才能分清。所以：**保留 `AttachmentStorage` 作接口名，实现改名 `LocalAttachmentStorage`**。
`AttachmentService` 的字段名 `storage` 与类型名不用改，diff 更小、更容易审。

### 2.2 下载改 `InputStreamResource`，不改 `StreamingResponseBody`

异步返回需要 MockMvc `asyncDispatch`，会让 `AttachmentIT` 10 条用例全部重写——那是"为了改而改"。
`InputStreamResource` 是同步写、由 `ResourceHttpMessageConverter` 搬运并在 finally 关闭输入流，
既满足"不把整文件读进堆"，又让**既有测试一行不改仍然有效**（这是兼容性的活证据）。

### 2.3 `InvalidKey` 对外仍是 404

库里的键是服务端生成的，出现非法键说明数据腐坏，按语义该 500。但抽取前 `IOException → 404`，
改了就动了契约行为（虽然没测试覆盖）。**决定：对外保持 404，区分只体现在日志与对账分类里**——
兼容性优先，且在报告里写明这是"刻意的信息收敛"，不是遗漏。

### 2.4 空文件在 Provider 层也拒

业务层 `FileSignature.requireAllowedSize` 已拦，Provider 仍拒绝 `expectedSize <= 0`。
理由：Provider 是**可被别的调用方复用**的组件（将来清理任务、迁移脚本），不能假设调用方一定先校验。

### 2.5 显式拒绝盘符前缀

`C:/x` 在 Windows 是绝对路径、在 Linux 是普通相对名。若不做段级判断，**同一份数据在两种系统上行为不同**，
而这正是"不能因操作系统改变 `storage_key` 语义"要防的事。

### 2.6 三个 ADR 而不是一个

存储抽象（0067）、对账工具适用范围（0066）、E2E 资源（0068）是三件独立的事，撤一个不该牵动另两个。
代价是 `DECISIONS.md` 从 299 行涨到 306 行超预算 → 归档 `ADR-0034`/`ADR-0062` 正文 + 压缩 `0063`~`0065`，回到 300 行。

## 3. 踩坑（现象 → 根因 → 处理）

### 3.1 `AttachmentStorage.sha256Hex` 被测试引用 → 编译失败

- **现象**：把 `AttachmentStorage` 改成接口后，`FileSignatureTest#shouldComputeSha256` 报"找不到符号 `sha256Hex`"。
- **根因**：静态工具方法挂在"即将变成接口"的类上；接口不能有静态实现（严格说可以有 static 方法，但把哈希工具放进存储接口本身就是错的位置）。
- **处理**：新增 `AttachmentDigest`（流式哈希 + 头字节 + 计数），把 `sha256Hex(byte[])` 一并搬过去，测试改引用。
- **教训**：重构具体类为接口前，先 `grep` 它的**静态成员**——静态方法不会被编译器提醒"实现丢了"。

### 3.2 `@DisplayName` 里写中文引号差点炸掉编译

- **现象**：写 `@DisplayName("…（不降级为"上传全 500"）")` 时，内层用的是 ASCII 双引号，Java 字符串提前结束。
- **根因**：中文语境下习惯用 `"…"` 包裹强调词，但 Java 字符串只认 ASCII 引号，混用必炸。
- **处理**：所有 `@DisplayName` 内不再嵌引号，改用顿号/破折号。
- **教训**：中文注释可以随意，**字符串字面量里的强调语不要加引号**。

### 3.3 `verify-attachments.sh` 的退出码看起来是 0

- **现象**：`WXXM_ATTACHMENT_PROVIDER=minio bash tools/verify-attachments.sh | tail -5; echo $?` 输出 `exit=0`。
- **根因**：`$?` 取的是**管道最后一个命令**（`tail`）的退出码，不是脚本的。
- **处理**：重定向到文件再取 `$?` → 确认是 **2**；`run-e2e.sh` 里的统计校验也复核了同类问题（它用 `STAT_RC=$?` 紧跟在无管道命令后）。
- **教训**：**验证退出码时永远不要接管道**。这条差点让我在报告里写错"拒绝出报告"是否生效。

### 3.4 R68 的"两轮"其实是四次执行

- **现象**：报告写"两轮 +140/+76"，同时又写"每轮 +35/+19"，两者相乘对不上。
- **根因**：`run-e2e.sh` 用 `> raw.json` 覆盖统计文件，只有最后一轮留存；报告把"前 3 次执行"合记成"第 1 轮"，
  且其中一次是**失败重跑**（`artifacts-103858/.last-run.json` = `status: failed`）。
- **处理**：用 DB `created_at` 按分钟聚合，得到 4 个清晰窗口（35/19 each）；再用产物目录与统计 JSON 的 `startTime` 交叉验证；
  最后用本轮两轮（`run-meta.json`）反证：`893 + 6×35 = 1103`、`383 + 6×19 = 497`，**完全吻合**。
  落地修复：每轮写 `run-meta.json` + `raw-<runId>.json`。
- **教训**：**"报告里的数字"和"能复现的数字"是两件事**。口径对不上时不要调和措辞，去查原始表。

### 3.5 按行抽样旧附件等于没抽样

- **现象**：第一版 `AttachmentLegacyReadIT` 取 `ORDER BY id DESC LIMIT 12`，12 行全部通过。
- **根因**：内容寻址下 383 行只对应 **15 个键**（其中一个键被 **303 行**引用），按行抽样反复命中同一份文件。
- **处理**：改成 `GROUP BY storage_key, size_bytes, sha256` 再抽样 → 覆盖到全部 12 个实际存在的对象。
- **教训**：**抽样前先看基数**。行数不是样本空间，键才是。

### 3.6 想读 `AbstractOrderItSupport` 被工具拦了

- **现象**：`Read`/`Grep` 该文件返回敏感内容审批超时。
- **处理**：不绕过——改为**从既有用例反推可用成员**（`AttachmentIT` 里用了 `jdbc`，我就只用 `jdbc`），
  并且新 IT 不依赖基类任何私有字段。编译通过即证明假设成立。
- **教训**：读不到就少依赖；**不要为了"看一眼"去换工具绕开审批**。

### 3.7 文档基线数字是旧值

- **现象**：`STATUS.md §3` 写"后端单测 144/144"，本轮实测 **149**（未改代码前）。
- **根因**：上一轮加了 5 条测试但只更新了报告，没回写 STATUS。
- **处理**：本轮所有基线一律**先跑再写**；STATUS 更新为 179，并在"本轮关键修订"里记这条勘误。
- **教训**：**基线数字只能来自本轮命令输出**，抄文档迟早出事。

## 4. 验证（本轮真跑，逐条可复现）

| 项 | 命令 | 结果 |
|---|---|---|
| 编译 | `mvn -o -B -q compile` | rc=0 |
| 单测 | `mvn -o -B test` | **179/179** |
| 集成（真库） | `mvn -o -B -Pit test` | **241/241** |
| 打包 | `mvn -o -B -DskipTests package` | rc=0，jar 36 MB |
| E2E 第 1 轮 | `bash tools/e2e/run-e2e.sh` | 73/73，+35/+19 |
| E2E 第 2 轮（含 `run-meta`） | 同上 | 73/73，+35/+19，meta 正确 |
| 对账（local） | `bash tools/verify-attachments.sh` | 3 缺失（全 R59）/ 0 孤儿 / 0 不符 |
| 对账（非 local） | `WXXM_ATTACHMENT_PROVIDER=minio …` | **exit 2** 拒绝出报告 |
| 启动失败关闭 | `WXXM_ATTACHMENT_PROVIDER=minio java -jar …` | **exit 1**，bean 装配阶段即失败，明确报"尚未实现/拒绝静默回退" |
| 冻结面 | `git diff --name-status 9423db6..HEAD -- db/ scripts/` | 空 |

## 5. 可复用结论（给下一个 Agent）

1. **"换个实现仍全绿"是抽象成立的唯一证据**。契约测试写成抽象类，新实现只填两个方法，
   断言一条不改——这比任何架构图都有说服力。
2. **兼容性约束要写成测试**。"旧键仍能读"如果只写在文档里，下一个人重构时会理直气壮地改键规则；
   写成 `AttachmentLegacyReadIT` 就不会（它还会告诉你 `p2demo/sign/143215` 连扩展名都没有）。
3. **口径对不上时，去查原始表，不要调和措辞**。`created_at` 按分钟聚合 5 分钟就能定案。
4. **统计产物必须唯一命名**。`> raw.json` 这种写法会让"跑了几次"永久丢失。
5. **验证退出码不要接管道**；**抽样前先看基数**；**基线数字只信本轮命令输出**。
6. **MinIO/S3 的"支持"不能靠空壳类**：先是契约测试全绿，才轮到接线。本轮宁可写"未实现"。

---

## 6. END-CHECKLIST（本轮）

- 本轮日期：2026-11-03
- 本轮任务 ID：`T-P317`（+ `R68` 决策）
- 本轮开始时的测试基线：`STATUS.md` 记 144 单测 / 238 集成；**实测 149 / 238**（差异已记勘误）

| # | 检查项 | 结果 |
|---|---|---|
| 1 | 改动文件逐项可解释、无意外新增/删除 | ✅ `git status` 逐条对应 §B/§D |
| 2 | 未碰 `_reference/`、未改无关业务代码 | ✅ 冻结面 0 文件 |
| 3 | 敏感信息扫描 | ✅ 新增文件零凭据；日志改动为**去除** `storage_key` |
| 4 | 后端门禁 | ✅ 179 单测 / 241 集成 |
| 5 | 前端门禁 | ⏸ 未执行（本轮未改 `frontend/`，不凑数） |
| 6 | 端到端验证 | ✅ E2E 2 轮 73/73（隔离库） |
| 7 | 测试结果如实登记 | ✅ `STATUS §3` 三态标注（含 ⏸） |
| 8 | `STATUS.md` | ✅ 143 行 |
| 9 | `TODO.md` | ✅ `T-P317` 关闭、`T-P321` 补 R68 |
| 10 | `HANDOFF.md` 整篇重写 | ✅ 128 行 |
| 11 | `DECISIONS.md` 新 ADR | ✅ `0066`/`0067`/`0068`；归档 `0034`/`0062` |
| 12 | journal | ✅ 本文件 |
| 13 | `.workbuddy-ai/memory/INDEX.md` | ✅ 更新新鲜度与新增文档 |
| 14 | 文档引用路径存在 | ✅ 逐个核对（含 `docs/archive/decisions/implemented-*.md`） |
| 15 | 数字一致性 | ✅ 179/241/73 在 STATUS、报告、HANDOFF 三处一致 |
| 16 | 规模预算 | ✅ AGENTS 311 / STATUS 143 / TODO 191 / HANDOFF 123 / DECISIONS 300 |
| 17 | 归档执行 | ✅ 2 份 ADR 正文入 `docs/archive/decisions/` |
| 18 | 无重复叙述 | ✅ 报告 vs 设计 vs ADR 分工：结果 / 依据 / 决策 |
| 19 | 分支合规 | ✅ `feat/p3-frontend-experience` |
| 20 | Git 身份 | ✅ 沿用既有配置 |
| 21 | 提交信息 | ✅ 3 个逻辑提交（refactor / test / docs） |
| 22 | 推送策略 | ✅ **未推送**（未获授权） |
