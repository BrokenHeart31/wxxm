# 归档：ADR-0052 / ADR-0042 正文（2026-11-04 P5 一轮腾预算归档）

> 两条均仍为 **Accepted**，约束已分别落地为代码/DDL 与 `AGENTS.md §6.2` 条文。
> 此处只存正文备份；`DECISIONS.md` 留一行摘要。

## ADR-0052 · 非法状态迁移返回真实 HTTP 400（收窄 `ADR-0044 ①`）

- **Status**: Accepted · **Date**: 2026-10-28 · 落地：`IllegalTransitionException`/`TerminalStateException` + `GlobalExceptionHandler`，`OrderActionIT` 12 条真 400。
- **Context**: `ADR-0044 ①` 把"业务规则拒绝"整体定为 HTTP 200 + `code≠0`，使"非法状态迁移"与"业务前置不满足"落在同一层；用户明确要求"所有非法状态迁移必须返回真实 HTTP 400"。两者必须正式协调，且不得靠某个 Controller 私自返回 400 实现（否则其余路径仍 200，客户端无法依赖）。
- **Decision**: ① **判据唯一且可机械检查**：只需 `(action, 当前 status)` 就能判定"这条迁移不合法"的 → 归**非法状态迁移 = HTTP 400**（边不匹配 / 跳阶段 / 越级 / 重复动作 / 用错 action 走同一起终点 → `4101`；终态 `S70`/`S80` 收任何动作 → `4102`）；需要读其它业务数据才能判定的 → 仍归**业务前置不满足 = HTTP 200 + `code`**（`4103/4104/4105/4107/4108/4201`）。② **范围只到迁移入口**：`ADR-0031` 已定状态迁移唯一入口是 `POST /orders/{id}/actions`，故本条 ≡"`/actions` 的 `4101`/`4102` 返回 400"；非迁移端点的 `41xx`（`/diagnoses` 的 `4101`、`PATCH` 与报告的 `4102`）**保持 200**。③ 信封不变 `{code,msg,data}`，`code` 沿用 `4101/4102`（**不新增码**），`data` 必须含 `currentStatus` 与 `allowedActions[]`（终态时 `allowedActions=[]`、`terminal=true`）。④ 必须由**单一异常出口** `GlobalExceptionHandler` 翻译；**禁止** Controller 自行 400、**禁止**把 `BusinessException` 整体改 400、**禁止**保留 `BusinessException.illegalTransition(...)`（200 版后门）。⑤ 校验顺序不变（幂等→404→终态→权限→边合法→`expectedVersion`→前置）。
- **Consequences**: 客户端可用 HTTP 区分"迁移写错（400，不重试）"与"前置未满足（200+`code`，补齐后可重试）"；代价是 `4101/4102` 出现双 HTTP（`/actions`=400，非迁移端点=200），与 `4202` 的 409/422 双 HTTP 同构，须在契约写明。
- **排除**: 全量把业务异常改 4xx；只在一个端点返回 400；新增 `4109` 专用码；把非迁移端点的 `41xx` 也改 400。
- **不改**: `ADR-0044 ②` 与 ③ 一字不动。

## ADR-0042 · 数据字典口径：快照可追溯、不可变触发器、金额分级与列类型

- **Status**: Accepted · **Date**: 2026-10-27 · 落地：V1~V8 DDL 与 `report_version` 列、报价/报告触发器。
- **Decision**: ① `report_version` 补可空列 `diagnosis_revision_id`/`quote_version_id`/`qc_check_id`/`supersedes_version_id`；② `content_hash` 规范化 7 条（key 按 UTF-8 字节序、无缩进、金额 2 位小数字符串、时间 `yyyy-MM-dd'T'HH:mm:ss.SSS+08:00`、空值省略 key、数组保序、字符串 NFC）；③ "已签发/已确认不可变"用 `BEFORE UPDATE`/`BEFORE DELETE` 触发器，条件用**非草稿即冻结**（`OLD.status <> 1`）+ **禁止回到草稿**（`NEW.status=1 AND OLD.status<>1`）两条独立判据；**禁止用枚举白名单**（本轮实测：只判 `ISSUED` 会留下"作废后仍可改"，枚举 `(3,5,6)` 又漏了 `SENT` 原地改价）；④ 金额两级：行级 `DECIMAL(12,2)`、汇总/收款级 `DECIMAL(14,2)`；⑤ **折扣先于计税**（税基 = 实收）；⑥ 时间一律 `DATETIME(3)` + `Asia/Shanghai`，应用赋值为主 + DDL 兜底，`updated_at` 不用 `ON UPDATE`；⑦ 布尔列用 `TINYINT` + `CHECK (col IN (0,1))`，**不用 `TINYINT(1)`**（Connector/J 9.7.0 的 `tinyInt1isBit` 默认 true 会映射成 `Boolean`）。
- **Consequences**: `R-I1` 有可复现验证；金额不再静默溢出；不可变不依赖 Service 自律。代价是触发器需随迁移维护，`ERROR 1644` 要由应用翻译成 `4102`/`4105`。
- **排除**: 只用 JSON 内字符串；纯应用层不可变；用 `CHECK` 代替触发器；触发器只判 `ISSUED`；汇总沿用 `12,2`。
