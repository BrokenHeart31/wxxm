# 独立 QA 复核报告 · 候选提交 `dd073c7`

> 复核对象：`D:\wxxm-qa-r2`（`git worktree`，detached HEAD）
> 复核方式：**只读**。未修改任何源码、未 `git commit`、未 `push`、未执行任何 `DROP/TRUNCATE/DELETE`、未跑 `reset-demo.sh`。
> 唯一写入：本文件 + `_qa-unit.log` / `_qa-it.log`（worktree 内未跟踪的构建日志）。
> 证据前缀沿用 `AGENTS.md §3.2`：`【已核实】/【文档记载-未复验】/【推断】/【待确认】`。

---

## 1. 结论

**【已核实】有条件通过 —— 代码与本轮新增测试可复现且数字对得上（139/238 独立复跑一致），但"声称已完成"在文档层不成立：第二轮没有任何验收报告与状态更新，`STATUS.md`/`HANDOFF.md`/`TODO.md` 仍写"137 单测 / E2E 43/43 / NFF_CLOSE E2E 未完成"，且 `a11y-tree.spec.ts` 引用的 `docs/test/2026-11-02-p3-round2.md` 不存在。**

放行条件（三条缺一不可）：
1. 补 `docs/test/2026-11-02-p3-round2.md`（或把本轮并入 round1 报告），并把 `STATUS.md` / `HANDOFF.md` / `TODO.md` / 契约哈希同步到真实值（139 / 238 / 35 / 73 / `9e4c98cd…`）。
2. 给出 73 条 E2E 的可复核运行产物（`playwright-report` 或 `--reporter=json` 的 XML/JSON 落盘）；当前仓库内**零运行产物**。
3. 处理 `wxxm_test` 的 E2E 残留（481/492 单为 E2E 数据），并在文档登记清理策略。

**没有任何 P0。** 未发现可复现的越权、路径穿越、状态机绕过或伪造凭据的入口。

---

## 2. 基线核对（A）

### A1 提交与 HEAD

```
$ git rev-parse HEAD
dd073c7dcedbecd568783b9115d4e1fc726c839b        ✅ 与指定候选一致

$ git log --oneline -20
dd073c7 docs(api): 端点表序号回到 1..38 连续（仅行序），哈希 9e4c98cd…
d9ce020 test(e2e): 运营总览数据口径核对 4 条（UI 数字 vs 真实 API）
cf6d506 fix(attachment): 畸形 multipart（文件名含 NUL）由 500 改为 400 + 附件安全审计 9 条
3303369 test(a11y): 可访问性树走查 8 条 + NFF 弹窗树留档
32d23f6 test(e2e): NFF_CLOSE 真实浏览器用例（9 条，三角色）+ 审计主体展示可读化
4a7574d test: 最终门禁复跑数据（E2E 43/43、axe 0 violations、CLS 全 0）
…
9423d41 chore: freeze P2 at 9423db6 …
```

**【已核实】** HEAD = `dd073c7`；`git status --short` 为空（worktree 干净）。工作分支之外的提交（`9423d41` 及以前）与声明的 P2 冻结序列一致。

### A2 P2 冻结点未被改写

```
$ git cat-file -t 9423db6      → commit
$ git log --oneline -1 9423db6 → 9423db6 docs(design): formalize P3-P8 roadmap …
$ git diff --stat 9423db6..HEAD -- db/ scripts/
（无输出）
```

**【已核实】** `db/`、`scripts/` 相对 `9423db6` **零差异**，P2 冻结面未被触碰。

### A3 `backend/` 相对冻结点的改动范围

```
$ git diff --name-status 9423db6..HEAD -- backend/src/main
M  common/handler/GlobalExceptionHandler.java      ← +2 个 @ExceptionHandler（Multipart / MaxUploadSize）
A  controller/AttachmentController.java
A  entity/Attachment.java
M  mapper/AttachmentMapper.java                    ← 仅新增 4 个方法（insert/findById/findStagedBySha/findByOrder）
M  mapper/DiagnosisRevisionMapper.java             ← 仅新增 findIdsByOrder
A  service/attachment/{AttachmentService,AttachmentStorage,FileSignature}.java
M  service/order/OrderService.java                 ← 仅 detail 出口 + nffApproval/attachments 组装
A  vo/AttachmentVO.java
M  vo/OrderDetailVO.java                           ← 仅新增 2 个内部类 + 2 个字段
M  resources/application.yml                       ← 仅新增 multipart/attachment 配置 + max-swallow-size
```

**【已核实】** 逐文件看 diff 后确认：

- **状态机零改动**：`domain/order/OrderStateMachine.java`、`OrderActionService.java`、`OrderStatus.java` 均**不在**改动列表内；13 动作 / 17 边白名单、`4101/4102` 的 HTTP 400 语义、幂等 scope 均未触碰。
- **业务码零改动**：`common/ApiCode.java` 不在列表内。
- **既有端点语义零改动**：`OrderService.detail` 只在**非客户视图**分支追加两个字段；客户视图分支只新增两行置空。
- **`application.yml` 的变更需要单独说明**：`server.tomcat.max-swallow-size: 20MB` 与 `spring.servlet.multipart.*` 是**全局**配置，对既有端点同样生效（唯一可见影响：任何 multipart 端点超限时返回 400 而非 500——符合契约 §9 ⑪）。
- **测试目录**：只新增 3 个测试类与 `application-test.yml` 的 `attachment.root: target/it-attachments`（把测试产物隔离到 `target/`，属收紧而非放宽）。**无任何 P2 用例被删改。**

---

## 3. 独立复跑的测试数字（B）

命令（`env-local.sh` 仅在子 shell 内 source，凭据未写入任何文件）：

```
$ cd D:/wxxm-qa-r2/backend
$ source /d/wxxm/_logs/env-local.sh
$ "$MVN" -o -B test
$ "$MVN" -o -B -Pit test
```

| 门禁 | 声称 | 本轮实测 | 判定 |
|---|---|---|---|
| 后端单测 | 139 | **Tests run: 139, Failures: 0, Errors: 0, Skipped: 0**（BUILD SUCCESS，30.1s） | 【已核实】一致 |
| 后端集成 | 238 | **Tests run: 238, Failures: 0, Errors: 0, Skipped: 0**（exit 0，63s） | 【已核实】一致 |
| 其中 `AttachmentIT` | 10 | **10/10**（日志里以 `@DisplayName` "T-P310 附件上传与下载" 记名） | 【已核实】存在且真跑 |
| 其中 `NffCloseIT` | P2 既有 15 | **15/15** | 【已核实】未被削弱 |
| 前端单测 | 35 | 无法执行（无 `node_modules`）；静态统计 `tests/unit/*.spec.ts` = **35 个 `it/test(`** | 【已核实·仅计数】 |
| 前端 E2E | 73 | 无法执行；静态统计 `e2e/*.spec.ts` = **73 个 `test(`**（12 个文件） | 【已核实·仅计数】 |
| axe violations | 0 | 产物 `axe-violations.json`：`strict:true`、`records: []` | 【文档记载-未复验】 |
| CLS 三页 | 0 | 产物 `perf-samples.json`：三页 `cls:{min:0,max:0}`，**`runsPerPage: 3`** | 【文档记载-未复验】 |

**逐文件 E2E 计数**（与声称的构成一致）：

```
a11y-tree 8 / a11y 12 / dashboard-data 4 / keyboard 9 / perf 1 /
security-attachments 9 / write-aftersales 4 / write-deliver 4 /
write-nff-close 9 / write-parts 4 / write-qc 4 / write-quote 5  = 73
```

> 【已核实】副作用：`-Pit` 每次运行都写 `wxxm_test`（这是 P2 既有行为，不是本轮引入）。复跑后 `repair_order` 由 round1 报告口径的 330 增至 **492**。这不是我引入的缺陷，但意味着**任何人复跑都会继续污染演示库**（见 P1-2）。

---

## 4. 代码级对抗性复核（C）

### C1 `AttachmentController` + `service/attachment/*`

| 检查项 | 结论 | 证据 |
|---|---|---|
| 下载是否按归属反查工单并复用 `OrderAccessGuard` | **是** | `AttachmentService.java:265-283`：`bizId==0` → 只比起 `AuditActor.current()` 与 `uploadedBy`；否则 `resolveOrderOf(bizType,bizId)` → `accessGuard.requireRead(order, principal)` |
| 暂存件是否只对上传人 | **是** | 同上 `:267-271`，`ForbiddenException`（真实 403），E2E `DL-STAGED-OTHER` 与 IT `shouldHideStagedAttachmentFromOthers` 双向覆盖 |
| `storage_key` 是否出网 | **HTTP 侧不出网**；**服务端日志里有** | VO（`AttachmentVO`/`OrderDetailVO.AttachmentView`）无该字段；`findById/findByOrder` 查了 `storage_key` 但只进 `Attachment` 实体，不参与序列化；`AttachmentService.java:150,176` 把 key 写进 `log.error`（仅落盘日志，非响应） |
| `resolve` 路径穿越可否绕过 | **未发现可绕过路径** | `resolveInsideRoot`（`:117-130`）拒空/前导 `/`/含 `../`、`./`，再 `normalize()` + `startsWith(root)`（Windows 绝对路径 `C:/…` 会被 `startsWith` 拦掉）；`resolve`（`:94-105`）另做 `toRealPath()` + 二次 `startsWith`，符号链接逃逸被堵 |
| 类型判定是否只信魔术字节 | **是**（声明为空则放行） | `FileSignature.sniff` 只看前 4/8/12 字节；`requireDeclaredMatches`：声明为空返回，声明不符 → 400 |
| `countSignature` 是否只认本单 | **是** | `AttachmentMapper.java:158`：`biz_type=3 AND biz_id=#{orderId} AND id=#{attachmentId}`，`OrderActionService.deliver` 命中 0 → 4103 |

**【已核实】** 一个设计性风险（非本轮引入，但本轮新增了读出口，见 P2-8）：`attachment.biz_id` 在 `biz_type=1` 下是**多态外键**——既可指 `repair_order.id`，也可指 `diagnosis_revision.id`，两表 id 同域且当前范围重叠（order `8200001–9990651`，revision `8300002–9960230`）。实测当前 `JOIN` 撞号 **0 条**，故属风险未爆发。

### C2 `OrderService` 的 `attachments[]` / `nffApproval`

- **客户视图是否真裁剪**：【已核实】`OrderService.java:426` `boolean customerView = principal == null || !principal.isStaff();` —— **服务端由主体类型判定，不接受客户端参数**；`:519-529` 在客户分支把 `attachments = List.of()`、`nffApproval = null`，非客户分支才装配。
- **`nffApproval` 是否只返回 `decision=1`**：【已核实】`toNffApproval`（`OrderService.java:567-580`）显式判 `record.decision != 1 → null`；SQL `findLatestApproved` 也带 `decision = 1`。
- **`repair_order.nff` 是否被误用为流程判据**：【已核实】**没有**。全仓 `nff` 字段只在 `OrderActionService.nffClose` 里 `ctx.update.nff = 1`（落库）与详情 VO 的布尔展示；判断"NFF 流程"用的是 `biz_type=1` 的通过审批，代码注释也写明了这一取舍。
- **`NFF_CLOSE` 消费审批时是否校验归属**：【已核实】`OrderActionService.nffClose`：`approval.bizType != 1 || !order.id.equals(approval.bizId) || decision != 1` → 4107，E2E 反例"审批属于别的工单"覆盖。

### C3 `GlobalExceptionHandler` 新增的 `MultipartException` 映射

- **会不会抢走 `MaxUploadSizeExceededException`**：【推断】**不会**。`MaxUploadSizeExceededException extends MultipartException`，Spring 的 `ExceptionHandlerMethodResolver` 按异常类型深度选**最具体**的 handler，子类方法优先；两个方法都在同一 `@RestControllerAdvice` 内，不存在歧义。
- **会不会把别的真实系统错误吞成 400**：【已核实·读码】`MultipartException` 的语义边界就是"请求解析失败"（缺 part、非法 filename、非法 boundary），映射 400 与 `AGENTS §6.2` 的"参数错误"一致；没有扩大到 `RuntimeException`。
- **测试是否验证了"分派"**：**没有**。`GlobalExceptionHandlerTest` 直接 `handler.handleMalformedMultipart(...)` / `handleUploadTooLarge(...)` 调方法，**绕过了 Spring 的解析器**，因此"子类优先"这条只被推理过、没有被测过（P3-1）。

### C4 `frontend/e2e/write-nff-close.spec.ts`

- **9 条 = 1 正向 + 8 反例**：【已核实】9 个 `test(`，第 1 条含浏览器路径，其余 8 条为反例。
- **是否真的三个账号**：【已核实】`apiFor("admin")` / `apiFor("tech01")` / `apiFor("manager")` 三个独立 `request.newContext`，各自走真实 `/auth/login` 拿独立 token，**不是同一个 token**。
- **申请人是否可能与审批人相同**：【已核实】**不可能**：申请人取"最新诊断 `created_by`"（tech01），审批人取"当前主体"（manager），服务端 `ApprovalService.java:163-166` 再判 `requestedBy.equals(approver)` → 4107 自审拦截。**不是只靠测试数据凑出来的**。
- **反例断言强度**：【已核实】断言了 HTTP + `code` + `statusCode` + `version` + 流水条数（`timeline.data.total`）+ 附件归属（`bizType/bizId` 计数）+ 审批存在性。`stateOf()` 每次重新拉服务端事实，`toEqual(before)` 是整体快照比对，不是只比 toast。
- **是否用数据库直改造前置**：【已核实】**没有**。全文件无 SQL/JDBC；前置全部经 `POST /orders`、`/diagnoses`、`/actions`、`/approvals` 产生。
- **两处名不副实**（P2-5、P3-5）：① 用例"证据属于其他工单 → 4104"实际只断言了 `POST /diagnoses` 的 **403**，**从未调用 `NFF_CLOSE`**，4104 分支没被这条覆盖；② 用例"无审批记录"传 `approvalId=0`，4107 既可来自"审批不存在"也可来自"无审批"，两者不可区分。

### C5 `frontend/e2e/security-attachments.spec.ts`

- **断言能不能失败**：【已核实】绝大多数可以——`record()` 内部 `expect(pass).toBe(true)`，且 actual 串里带真实状态码/响应头；`DL-INTEGRITY` 比的是 `sha256(bytes) === sha256(PNG)`，`DL-HEADERS` 逐项比 `nosniff / sandbox / attachment`；`DL-ORPHAN` 前置 `expect(found.length).toBeGreaterThan(0)`——找不到落盘文件就直接失败，**不是空跑恒真**。唯一的"半恒真"是 `before.ok()`（见 P2-4）。
- **"跨网点"是否被降级成文档说明**：【已核实】**是**。`security-attachments.spec.ts:14-17` 明确写了"契约里没有建号端点，该条由后端集成层覆盖"，`attachment-audit.json` 的 `scope` 字段同样声明。**但集成层确有对应用例**：`AttachmentIT.java:138 shouldForbidCrossBranchBinding`（"跨网点把签名件挂到别人工单：真实 403"），本轮 `10/10` 通过。→ **属如实声明的能力边界，不算虚假声称**，只是"9 组"里 1 组的所属层级与表述不同。
- **"零落库"是否被断言**：【已核实】**没有**。用例标题写"非白名单类型与伪造类型一律 400 且零落库"，正文只取了一次 `GET /orders?size=1` 做 `before.ok()`，**从未比对 `attachment` 行数**（P2-4）。

### C6 `frontend/e2e/dashboard-data.spec.ts`

【已核实】**数值全部从 API 推导，无硬编码期望值**：`countOf()` 逐态 `GET /orders?status=`，`all` 取 `GET /orders?size=1` 的 `total`；`待处理 = counts[20]+counts[30]+counts[50]`、`调度 = 30+50+60`、差值 `= counts[60]-counts[20]`、`pages = ceil(total/size)` 均由接口算出后再与 DOM 比。页面被比较的一方，不是被相信的一方。唯一硬编码的是 `.dispatch__count` 三列的**顺序假设**（P3-6）。

---

## 5. 发现清单

### P1-1 · 第二轮"已完成"在文档层无出处；`a11y-tree.spec.ts` 引用不存在的报告

- **级别**：P1（严重）
- **位置**：`STATUS.md:15,19,28,69`、`HANDOFF.md:53,55,64,80`、`TODO.md:96,99`、`docs/test/2026-11-02-p3-round1.md:162,169,216`、`frontend/e2e/a11y-tree.spec.ts:9`
- **事实**：第二轮 5 个提交（`32d23f6` / `3303369` / `cf6d506` / `d9ce020` / `dd073c7`）**没有触碰** `STATUS.md` / `HANDOFF.md` / `TODO.md` / `docs/test/*.md`（`git show --stat` 逐个核对）。因此：
  - `STATUS.md:15` 仍写"`T-P303`：…`NFF_CLOSE` 浏览器 E2E…未完成"，与已提交的 9 条 NFF 用例**直接矛盾**；
  - `STATUS.md:28` 仍写"已重跑 137 单测"、`:69` 仍写 E2E"43/43"，实测 139 / 73；
  - `docs/test/2026-11-02-p3-round1.md:216` 的完成度矩阵仍把 `NFF_CLOSE 浏览器 E2E` 标为 ❌未完成；
  - `frontend/e2e/a11y-tree.spec.ts:9` 写"见 `docs/test/2026-11-02-p3-round2.md §3`"，**该文件不存在**（`ls docs/test | grep round2` 无结果，全仓仅此一处引用）。
- **证据**：`git diff --name-status 9423db6..HEAD -- STATUS.md HANDOFF.md TODO.md docs/test/` 只含 round1 提交；`grep -rn "p3-round2"` 命中 1 处且目标缺失。
- **建议**：补 round2 报告并同步三件套；或在 round1 报告追加"第二轮追加"章节。`AGENTS §10` 文档门禁要求"文档内引用的路径真实存在"，当前不满足，**P3 不得收口**。

### P1-2 · `wxxm_test` 演示库被 E2E 残留淹没（481/492 单），且无清理策略

- **级别**：P1（严重；**既存问题，第二轮加剧**，不是本轮引入）
- **位置**：`frontend/e2e/support.ts:105-126`（`createOrder` 以 `E2E 客户 <suffix>` / `E2E-SN-<suffix>` 建单，从不回收）
- **事实**：只读查询结果——`repair_order` 492 行中 **481 行**的客户名以 `E2E` 开头（97.8%）；`customer` 490 行中 **481 行**是 `E2E 客户 xxx`；真正的演示客户仅 9 个（张伟…周雨、`P2 演示客户`），合计只挂 11 张单。按小时分布：`2026-11-02 10 时 111 单`、`09 时 51 单`（对应本轮 E2E），`10-29/10-30` 另有 319 单。
- **证据**：
  ```
  SELECT COUNT(*) FROM repair_order o JOIN customer c ON c.id=o.customer_id WHERE c.name LIKE 'E2E%';  → 481
  SELECT COUNT(*) FROM repair_order;  → 492        SELECT COUNT(*) FROM customer;  → 490
  ```
- **影响**：① `运营总览` 的"最近工单""调度队列"首屏会被 E2E 单占满，演示态失真；② 本轮"运营总览口径核对 4 条"是在这个 97.8% 为测试数据的库上做的，数字本身自洽但与演示态无关；③ `AGENTS §13`「演示数据必须来自 seed 脚本且可复现」在事实上已不成立。
- **建议**：给 E2E 一个隔离库（如 `wxxm_e2e`）或运行前快照 + 运行后按 `customer.name LIKE 'E2E%'` 级联清理；并在 `HANDOFF.md` 写清"跑 E2E 会污染演示库"。

### P2-1 · `STATUS.md` 的 `api-spec` 契约哈希是错的

- **级别**：P2
- **位置**：`STATUS.md:19`
- **事实**：登记 `sha1=77a41db9…`；实际 `tr -d '\r' < docs/api/api-spec.md | sha1sum` = **`9e4c98cd65e48960b4316e03f27174f0262c9cee`**，与 `docs/api/README.md:24` 及最后一个提交 `dd073c7` 的标题一致。
- **证据**：`STATUS.md:19` 的 645 行是对的，只有 hash 停留在 `dd073c7` 之前那一版（行序调整过）。
- **建议**：改成 `9e4c98cd…`。

### P2-2 · "附件安全审计 9 组、20 项断言"与实际产物不符（实为 30 条）

- **级别**：P2
- **位置**：`docs/test/security/attachment-audit.json`（30 条 `rows`）
- **事实**：组数 = 9（spec 里 9 个 `test(`）✅；**断言条数 = 30**（`record()` 26 个调用点，其中两个在循环里展开为 4 + 3 条）。声称的"20 项"在产物里找不到对应。
- **证据**：`grep -c 'record('` = 27（含 1 处函数定义）；json 中 `"id"` 30 条。
- **建议**：改口径为"9 组 / 30 条"，或说明"20"指哪 20 条。

### P2-3 · 性能证据只跑了 3 次，报告写"每页 4 次"

- **级别**：P2
- **位置**：`docs/test/perf/perf-samples.json:environment.runsPerPage`、`docs/test/2026-11-02-p3-round1.md:92,96-98`
- **事实**：产物 `runsPerPage: 3`，三页 `runs: 3`；报告正文写"每页 4 次"、表格标题"改后（4 次）0/0/0/0"。
- **证据**：`perf-samples.json` 的 `summary[].runs` 全为 3；`PERF_RUNS` 默认值在 `perf.spec.ts:31` 是 `?? 3`。
- **建议**：把报告改为 3 次，或补一份 4 次的产物。CLS=0 的结论本身不受影响（3 次均为 0）。

### P2-4 · 安全审计用例标题声称"零落库"，但没有任何落库断言

- **级别**：P2
- **位置**：`frontend/e2e/security-attachments.spec.ts:99-131`
- **事实**：用例名"非白名单类型与伪造类型一律 400 **且零落库**"，正文只做了 `GET /orders?size=1` 的 `before.ok()` 前置自检，**从未统计 `attachment` 行数或按 sha256 反查**。若实现日后在拒绝前先落一行，这条用例不会失败。
- **证据**：该 `test()` 内无任何 `attachment` 计数/查询；`before` 变量在后续断言中再未使用。
- **建议**：断言前后 `SELECT COUNT(*) FROM attachment` 不变，或用详情/去重接口反查同一 sha256 不可见。

### P2-5 · NFF 用例名写"4104"，实际只断言了 403，`NFF_CLOSE` 从未被调用

- **级别**：P2
- **位置**：`frontend/e2e/write-nff-close.spec.ts:383-426`
- **事实**：用例名"反例：证据属于其他工单 → **4104**（不跨单借用）"，正文只 `POST /orders/{B}/diagnoses` 带 A 的证据 id，断言 `status === 403`，**没有对 `NFF_CLOSE` 发请求**，也没有出现任何 `4104` 断言。用例内注释其实已经承认"断言的就是这条拒绝"。
- **证据**：该 `test()` 内 `expect` 的数值只有 403 / `>0` / 1，无 4104。
- **建议**：改名为"跨单借用证据被 403 拒绝"，或补一条真正走到 `NFF_CLOSE` 并期望 4104 的路径（可用"结案前把证据改绑走"构造）。

### P2-6 · 73 条 E2E / 35 条前端单测 / axe 扫描次数 均无归档运行产物

- **级别**：P2
- **位置**：仓库根（无 `frontend/playwright-report`、无 `test-results`）、`docs/test/a11y/axe-violations.json`
- **事实**：`73/73`、`35/35` 这两个数字**只能靠数 `test(` 复现条数，无法复现"通过"**——仓库内没有任何 playwright/vitest 运行报告。`axe-violations.json` 只有 `records: []`，**不含扫描次数**，无法证明"12 用例 / 18 次页面状态扫描"确实发生；而 `a11y.spec.ts` 在库里没有 S40 样本时会跳过动作抽屉扫描并只打 annotation（不失败）。
- **证据**：`ls -d frontend/test-results frontend/playwright-report` 均不存在；`axe-violations.json` 只有 `generatedAt/strict/tags/records` 四个键。
- **建议**：CI/本地跑 E2E 时加 `--reporter=json` 落盘到 `docs/test/e2e/`；axe 产物里加 `scans: [{name, passes, violations}]` 数组。

### P2-7 · `attachment.biz_id` 是多态外键，新读出口把风险面扩大了

- **级别**：P2（【推断】，当前未爆发）
- **位置**：`backend/src/main/java/com/wxxm/mapper/AttachmentMapper.java:218-235`（`findByOrder`）、`OrderActionService.nffClose` 的 `countEvidence`
- **事实**：`biz_type=1` 下 `biz_id` 既可能是 `repair_order.id` 也可能是 `diagnosis_revision.id`，两表 id 同域且范围重叠（实测 order `8200001–9990651`、revision `8300002–9960230`）。`findByOrder` 用 `biz_id IN (#{orderId}, revisionIds...)` 一把捞，`countEvidence(revisionId)` 也只按 `biz_id` 计数。**一旦两表出现同号**：A 单详情会列出 B 单的附件元数据（文件名/上传人），且 NFF 的 N3"证据≥1"可能被另一张单的附件满足。
- **证据**：`SELECT COUNT(*) FROM repair_order o JOIN diagnosis_revision d ON o.id=d.id` → **0**（当前未撞号）；`information_schema` 中四张表 `AUTO_INCREMENT` 已同处 9.96M–9.99M 区间，随数据增长会靠拢。
- **建议**：在 `attachment` 加显式 owner 判别（如 `biz_kind`），或规定 `biz_id` 只存 `order.id`、证据与版本的关联走独立表。至少在文档里登记该风险。

### P3（建议级，逐条简写）

| 编号 | 位置 | 事实 | 建议 |
|---|---|---|---|
| P3-1 | `backend/src/test/java/com/wxxm/unit/GlobalExceptionHandlerTest.java:32,44` | 直接调 handler 方法，**绕过 Spring 的异常解析器**，"子类 handler 优先"只被推理、未被测 | 加一条 `@WebMvcTest` + `MockMvc` 上传畸形 multipart 的用例 |
| P3-2 | `backend/src/test/java/com/wxxm/it/AttachmentIT.java`（全文无 NUL） | "NUL → 400"的端到端路径**没有自动化用例**；只有 handler 级单测 + E2E 自证 JSON（JSON 里的 `msg` 与本轮新增 handler 文案逐字一致，可反推 handler 确实被调用） | 补一条 IT：`MockMultipartFile` 文件名带 `\0`（需走真实 Tomcat 容器才有效，可用 `@SpringBootTest(webEnvironment=RANDOM_PORT)`） |
| P3-3 | `AttachmentService.java:150,176` | `storage_key` 写入 `log.error`。"从不出网"成立（响应/VO 均无），但**与"密钥不进日志"的直觉易混** | 文档补一句"key 会进服务端日志，仅用于定位文件"，或改打 sha256 前缀 |
| P3-4 | `frontend/e2e/perf.spec.ts:8-13` | 注释仍写"本轮**没有** Lighthouse 报告 / 无法拉起浏览器"，与仓库里 3 份 `lh-run-*` 及 `perf-samples.json.environment.lighthouse` 冲突 | 更新注释，否则下一个接手者会误判工具链不可用 |
| P3-5 | `write-nff-close.spec.ts:287` | 用 `approvalId=0` 表达"无审批"，4107 无法区分"审批不存在"与"无审批" | 另建一单只走"不创建审批"，与"传错误 id"分开断言 |
| P3-6 | `a11y.spec.ts:138`（硬编码 `/orders/8200003`）、`dashboard-data.spec.ts:62`（依赖 `.dispatch__count` 顺序） | 换库/清库即失败；列顺序一变断言就错 | 用"从列表点进第一张单"的方式；列计数改用带 `data-status` 的选择器 |
| P3-7 | `write-nff-close.spec.ts:14-17` | 声称"三角色真实登录"，实际只有 `manager` 在**浏览器**里登录；`admin`/`tech01` 走 `apiFor()` 的 HTTP 登录。技术上都"真实"，但读者容易理解成三个浏览器会话 | 措辞改为"三角色真实主体（1 个浏览器会话 + 2 个独立 API 会话）" |

---

## 6. 未能验证的项

| 项 | 原因 | 结论 |
|---|---|---|
| 73 条 E2E 复跑 | 本 worktree 无 `frontend/node_modules`，且安装需要外网；`playwright.config` 还要求生产预览 + `WXXM_DEV_PASSWORD` | 【待确认】只核实了"73 个 test 声明"与"断言写法可失败"，**未核实通过** |
| 35 条前端单测复跑 | 同上 | 【待确认】仅核实条数 |
| axe 0 violations 复跑 | 同上 | 【文档记载-未复验】 |
| CLS 三页 0 复跑 | 同上 | 【文档记载-未复验】 |
| "NUL → 400"端到端 | 需要启动真实容器上传畸形 multipart；本轮不改源码、不起服务 | 【推断】handler 级已测；JSON 里的专属文案可作为"该 handler 被调用过"的间接证据 |
| 真人读屏 | 与实现者同一约束：无 NVDA、无外网、讲述人无法捕获语音 | 【待确认】本轮同样**没有**读屏实测，不替实现者背书 |
| Lighthouse | 匿名页 3 份 JSON 在库，未重跑 | 【文档记载-未复验】 |

---

## 7. 数据与环境（E）

| 检查 | 实测 | 判定 |
|---|---|---|
| `sys_user` 行数 | **5** | 【已核实】与声称一致，**没有为 E2E 新建账号**（`username LIKE 'it\_%'` = 0，IT 夹具用户已自清理） |
| `attachment` 行数 | **149** | 【已核实】含本轮 `-Pit` 复跑新增的 10 条 |
| `repair_order` 行数 | **492** | 【已核实】见 P1-2 |
| E2E 残留 | 481 单 / 481 客户 | 【已核实】无清理策略，见 P1-2 |
| `db/` 与 `scripts/` | 相对 `9423db6` 零差异 | 【已核实】 |
| 我是否动了库 | 只执行 `SELECT`；`-Pit` 会写 `wxxm_test`（P2 既有行为） | 【已核实】未执行任何 `DROP/TRUNCATE/DELETE`，未跑 `reset-demo.sh` |

---

## 8. "声称 vs 事实" 判定表

| 组 | 声称 | 事实 | 判定 |
|---|---|---|---|
| **A 基线与冻结** | HEAD=`dd073c7`；P2 冻结点 `9423db6` 未被改写；`backend/` 只增"附件能力 + 详情只读补口" | HEAD 一致；`git diff 9423db6..HEAD -- db/ scripts/` **为空**；`backend/src/main` 10 个文件全部落在附件与详情读出口范围内，状态机/业务码/既有端点语义零改动 | ✅ **属实** |
| **B 后端测试** | 139 单测 / 238 集成 | 独立复跑：**139/139**、**238/238**，0 失败 0 错误；`AttachmentIT 10/10`、`NffCloseIT 15/15` | ✅ **属实（唯一一组我完整复现的"通过"）** |
| **C 代码对抗性复核** | 下载按归属鉴权、暂存只对本人、类型只信魔术字节、`countSignature` 只认本单、客户视图裁剪、`nffApproval` 只认 `decision=1` | 逐条读码 + DB 交叉核对后**全部成立**；另发现 1 处多态外键风险（P2-7）、3 处用例名与断言不匹配（P2-4/5、P3-5） | ✅ 主体属实，⚠️ 有夸大表述 |
| **D 文档诚实性** | 未把 AX 树走查说成读屏；端点 38 个；契约哈希一致；测试数字有出处 | 读屏表述**诚实**（round1 §4.4、STATUS、HANDOFF、`a11y-tree.spec.ts` 注释均明确"不是读屏实测"）；端点 **38** 且无重复、`POST /attachments` 在冻结版即存在、`GET` 为新增——**属实**；但 **`STATUS.md` 哈希错**（`77a41db9` vs `9e4c98cd`）、**第二轮无报告**、`a11y-tree.spec.ts` 引用不存在的 `round2.md`、73/35/axe 无运行产物 | ❌ **不成立** |
| **E 数据与环境** | 库未被建新号、无测试残留 | `sys_user` 仍 5 行 ✅；但 **481/492 单是 E2E 残留**，演示库实质被测试数据覆盖 | ⚠️ **一半成立** |

---

## 9. 给主理人的一句话

**代码可信、数字可信、文档不可信。** 先把 round2 报告补齐并把 `STATUS.md` 的 137/43/旧哈希改掉，再决定 E2E 数据要不要换库——在这之前，"第二轮完成"只是一个没有出处的说法。
