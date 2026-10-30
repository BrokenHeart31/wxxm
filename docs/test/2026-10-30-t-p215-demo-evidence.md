# T-P215 第三项收口：`p2-demo.sh` 最终版本证据

> 日期：2026-10-30 · 执行者：主执行者（非独立 QA）
> 结论：**接受历史验证证据（方式 B）**。本轮**未**重新运行演示脚本，理由与等价性论证见 §2~§4。
> 独立 QA 复核点：本文件的论证链是否成立（见 `docs/review/05-t-p215-independent-qa-r2.md §11` 前提 3）。

---

## 1. 为什么不选"方式 A（重新实测）"

| 因素 | 事实 |
|---|---|
| 脚本不自我清理 | 门禁报告 §5 明确："跑一次演示就必然在库里留 1 单 + 1 份报告"（已签发报告受 `trg_report_version_bd` 保护，不可删） |
| 回退手段只有重置 | 唯一回退是 `reset-demo.sh --clean`，而它会**删除现有 306 行**历史 IT 残留 → 属任务明令禁止的"重置共享库" |
| 数据代价不可逆 | 跑一次 = `repair_order 306→307`、`report_version 3→4`，且无法撤回到 306 |
| 环境代价 | 需启动后端占 8081、配 `WXXM_DEV_PASSWORD`/`WXXM_DEMO_PASSWORD`/`WXXM_JWT_SECRET`，与 `-Pit` 互斥 |
| 任务明令 | "优先保证真实环境的数据安全，不要为了产生一份新输出而重置共享库" |

**权衡**：为一份"更新时间戳"的输出而永久改变共享库状态，收益小于风险。故选方式 B，并把等价性论证做到可核查。

---

## 2. 历史证据的出处

| 项 | 值 |
|---|---|
| 运行时间 | 2026-10-29 14:36（见门禁报告 §5） |
| 证据位置 | `docs/test/2026-10-29-t-p215-p2-gate.md §5`（原始输出块） |
| 引入脚本的提交 | `64a2909`（2026-10-29 14:35:27，`test(p2): T-P215 门禁补 8 条零覆盖边、3 组并发与 4 项独立缺口`）——`scripts/p2-demo.sh` 在该提交中**新建**（+289 行） |
| 运行结果 | 16 步全绿，终态 `S70`；真实单号 `WX20261029000035`（`id=9990049`）；质保到期 `2027-01-29` |
| 唯一非 HTTP 步骤 | 插入 `biz_type=3` 签名附件（`POST /attachments` 未实现，`R43`），脚本输出中已显式标注 |

> 时间点判定依据：脚本由 `64a2909`（14:35:27）引入，运行发生在 14:36，故运行版本的**下界**是 `64a2909`。
> 该提交之后的 `af2964f`（14:39）尚未提交，故运行点不会晚于 `64a2909` 之后的下一个提交。

---

## 3. 等价性论证（`64a2909` → `16aff18`）

### 3.1 直接影响演示行为的文件：零改动

| 范围 | `git diff --stat 64a2909..16aff18 -- <路径>` | 判定 |
|---|---|---|
| `scripts/p2-demo.sh` | **空** | 脚本逐字未改 |
| `db/migrations/` | **空** | 表结构、触发器、约束未改 |
| `api-spec.md` 哈希 | `e5a4fd91…` 未变（`docs/api/README.md`） | 主契约未变 |

### 3.2 后端代码：仅 4 处只读 VO 追加

`git diff 64a2909..16aff18 -- backend/src/main` 的全部内容：

| 文件 | 改动 | 是否影响演示写路径 |
|---|---|---|
| `OrderService.java` | `+1`：`view.qcCheckId = round.id`（详情 VO 赋值） | 否（详情读接口） |
| `OrderDetailVO.java` | `+7`：新增 `QcRoundView.qcCheckId` 字段 | 否 |
| `QuoteService.java` | `+1/-1`：`QuoteVersionVO` 构造多传 `version.snapshotHash` | 否（报价列表读接口） |
| `QuoteVersionVO.java` | `+2`：新增 `snapshotHash` 组件 | 否 |

**四处都是 `ADR-0059` 的"只增只读字段"补口**：不加端点、不改状态机、不改错误码、不改任何写 SQL。

### 3.3 demo 实际依赖的响应字段：均早于 `64a2909` 存在且此后未变

脚本从**写端点响应**取 4 个 id/hash，不读详情或列表接口：

| 脚本变量 | 来源端点 | 来源 VO | `64a2909..16aff18` 是否变 |
|---|---|---|---|
| `data.versionId` / `data.snapshotHash` | `POST /orders/{id}/quotes` | `QuoteCreatedVO` | **未变**（变的是 `QuoteVersionVO`，列表用） |
| `data.qcCheckId` | `POST /orders/{id}/qc` | `QcSubmittedVO` | **未变** |
| `data.reportId` | `POST /orders/{id}/reports` | `ReportGeneratedVO` | **未变** |
| `data.orderId` | `POST /orders` | `OrderCreatedVO` | **未变** |

### 3.4 第一轮 QA 固定点之后：完全零改动

`git diff --stat 1c1194c..16aff18 -- backend/src/main db/ scripts/` → **空**。

即：从第一轮独立复核的固定点到本轮候选版本，演示涉及的生产代码、迁移、脚本**一行未动**。

### 3.5 契约文档的变化性质

`docs/api/` 有 3 个文件变化（`README.md`/`endpoints-order.md`/`endpoints-quote-part.md`），内容为
`qcRounds[]` 增加 `qcCheckId`、报价列表增加 `snapshotHash`——同样是只增只读字段，
`api-spec` 哈希不变。**不涉及 demo 调用的任何端点语义**。

---

## 4. 脚本自身的安全机制（静态核查）

| 机制 | 实现 | 结论 |
|---|---|---|
| 目标库 allowlist | `DB_NAME="wxxm_test"` 硬编码（`p2-demo.sh:30`） | 不可通过参数改成别的库 |
| 连库前身份断言 | `SELECT DATABASE(), CURRENT_USER()`，`[ "$DB_ACTUAL" = "$DB_NAME" ] \|\| fail`（`:249-251`） | 连错库直接退出 |
| 每步断言 | 每步校验 `code==0`，失败打印**原始响应**并 `exit 1` | 不吞错、不伪造成功 |
| 不写死 id | 订单/报价/报告/质检 id 全部从响应取 | 换库也能跑 |
| 语法 | `bash -n scripts/p2-demo.sh` → **通过** | 脚本可被 bash 解析 |
| 非 HTTP 步骤 | 仅签名附件 1 处，输出显式标注 `R43` | 未伪装成"全 HTTP" |

**未触碰**：`wxxm`（0 表）、`lims`（28 表）——脚本既无对应连接串，也无跨库 SQL。

---

## 5. 结论与残余风险

### 结论

**接受历史验证证据。** 依据：脚本、迁移、主契约、demo 依赖的写端点响应字段在
`64a2909..16aff18` 全部未变；第一轮固定点 `1c1194c..16aff18` 更是完全零改动。
历史 16 步输出（`WX20261029000035` → `S70`）可代表 `16aff18` 的演示行为。

**这不是"本轮重新实测"**，措辞必须保持区分。若在正式材料中引用，应写：
> "演示脚本的 16 步全绿证据来自 `64a2909` 的真实运行；`64a2909..16aff18` 期间脚本、迁移、
> 主契约与写端点响应字段均未变化（`git diff` 可核），故该证据对本候选版本有效。"

### 残余风险（明确记录，不掩盖）

| 风险 | 说明 | 触发条件 |
|---|---|---|
| 未在 `16aff18` 上端到端跑过 | 上述论证是"代码等价"，不是"再次执行" | 若后续改动 `backend/src/main` 的写路径、`db/migrations` 或 `scripts/p2-demo.sh`，本证据立即失效，必须复跑 |
| 环境漂移 | 2026-10-29 的运行环境与本轮可能不同（JDK/MySQL 版本） | 换机或升级依赖后需复跑 |
| 数据前提 | 历史运行假设库内已有可登录账号与种子数据 | 空库首次部署时需先 `reset-demo.sh` |

### 需要更强证据时的执行步骤（不在本轮）

1. 选一个**独立库**（如 `wxxm_demo_verify`），从 `db/migrations` 全量迁移 + seed；
2. 用指向该库的配置启动后端（8081）；
3. `WXXM_BASE_URL=http://127.0.0.1:8081/api bash scripts/p2-demo.sh`；
4. 记录 `DATABASE()`/`CURRENT_USER()`/跑前后行数/退出码；
5. 验证完丢弃该临时库（**不碰** `wxxm`/`lims`/`wxxm_test`）。

> 该方案需新建临时库（属 DDL 变更），应先经主执行者批准；本轮不做。
