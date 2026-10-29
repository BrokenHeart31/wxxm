# 2026-10-29 · P2 配件闭环 + T-P207 演示数据 + P3 前端首个切片

> 角色：主理人/交付 · 分支：`feat/p1-exit-p2-core`（未推送）
> 入口依据：`HANDOFF.md` 写"下一轮唯一入口 T-P207"，但 `TODO.md` 的 `T-P204`/`T-P210` 仍为 ⬜；
> 按"当前仓库 + TODO + 真实依赖"优先补 P2 核心，再进 T-P207/P3（状态矛盾已在 `TODO.md` 修正）。

## 1. 目标

1. 核实事实：HEAD、工作区、五件套、任务状态、前端现状、ADR-0054/0056。
2. 补齐 `T-P204`/`T-P210`（配件消耗/台账四条端点）并用真库 + 真并发验收。
3. 完成 `T-P207`：独立受限账号、幂等演示数据、清理、29 项验收。
4. P3：设计规范 + 令牌 + 17 个 UI 组件 + 3 个业务组件 + 应用外壳 + 总览/工单列表/详情/配件/客户/设备页面。
5. 文档、门禁、独立 QA。

## 2. 做法（关键判断）

| 判断 | 依据 |
|---|---|
| `T-P204`/`T-P210` 先做，不跳 | `TODO.md` 仍 ⬜；HANDOFF 的"唯一入口 T-P207"与前序任务依赖冲突，以 TODO + 代码为准 |
| 释放复用 `ReservationReleaser#releaseOne` | 避免第二套释放 SQL；同时满足 TODO"复用"与设计"单一写入口" |
| 消费/退回/预留用条件 UPDATE + 版本守卫 | `ADR-0035`；并发超发靠 DB 判定 |
| 竞态重读用 `FOR UPDATE` | 本轮真并发测试暴露快照读导致 409；当前读才能看到并发方提交 |
| 演示账号逐表授权 | 任务 4.1；18 条 GRANT、无全局、无 DDL |
| 演示数据用 `INSERT ... WHERE NOT EXISTS` | `R__` 断言与不可变触发器决定不能 upsert；业务键幂等 |
| 前端不引 UI 组件库 | 仓库无存量；自建令牌/组件可控可访问性与包体；新依赖立 `ADR-0057` |
| 动作未开放项显式列出 | 无 `qcCheckId`/`attachmentId`/`approvalId`，不能伪造按钮 |

## 3. 踩坑（现象→根因→处理）

1. **演示清理报 `quote_item frozen`**
   - 现象：`DELETE quote_item` 触发 `trg_quote_item_bd`。
   - 根因：先删子行，父版本仍非 DRAFT。
   - 处理：先删 `quote_version` 再删 `quote_item`；这是 V4 注释已记录的 NULL 边界，仅用于受控清理。

2. **并发预留失败方返回 409 而非 4201**
   - 现象：`PartConcurrencyIT` 第一次运行，失败方 HTTP 409。
   - 根因：条件 UPDATE 0 行后用普通 SELECT 重读；REPEATABLE READ 快照看不到并发方刚提交的版本。
   - 处理：重读改 `findByPartAndBranchForUpdate`（当前读）；4/4 并发用例通过（含并发退回）。

3. **事务测试里"整请求回滚"断言假绿**
   - 现象：失败请求的第一次写入在断言时仍可见。
   - 根因：服务事务加入测试事务，异常只标记 rollback-only。
   - 处理：该用例改 `NOT_SUPPORTED` + 显式清理已提交夹具。

4. **`--verify` diff 全行不同 / status 顺序漂移**
   - 根因：MySQL Windows 输出 CRLF；`ORDER BY status` 命中第一列别名（字符串字面量）。
   - 处理：`tr -d '\r'`；改 `ORDER BY 2`。

5. **演示账号突然 1045**
   - 根因：本地 `_logs/demo.env` 追加 dev 口令时缺换行，两个 export 粘在一行，bash 解析出的口令被污染。
   - 处理：从文件原值恢复并重写为多行；演示账号未重置备，口令不变。**教训：本地环境文件写入必须保留行尾换行。**

6. **清理遇到 1213 死锁**
   - 根因：后台 `-Pit` 作业与清理并发。
   - 处理：停止并行作业后重跑；运行手册明确"演示与 IT 互斥"。

## 4. 验证（真实命令）

- `mvn -o -B clean test` → 106/106，exit 0。
- `mvn -o -B -Pit test` → 156/156，exit 0（含 `PartLedgerIT` 20 + `PartConcurrencyIT` 4）。
- `reset-demo.sh` 两次 → 29 项 diff 全等；`--clean` → 基线 10/0；`--reset` → 通过。
- 演示快照哈希：3 报价 + 1 报告 `hash_match=True`。
- 前端：typecheck 0；lint 0；Vitest 8 文件/33 条；build 0；首屏 gzip ≈60KB。
- 截图 13 张（1440/1024/390），无 pageerror/console.error。

## 5. 可复用结论

1. "0 行更新"之后的重读必须是当前读，否则版本守卫在 REPEATABLE READ 下会把可重试竞态误判成不可重试冲突。
2. 演示数据与 `-Pit` 共享库时，必须在脚本/文档层强制互斥，而不是靠"记得先清"。
3. 不可变触发器的清理顺序要引用既有边界说明（V4 的 NULL 行为），并在注释里写明"仅清理可用"。
4. 前端"未开放"必须落到页面可见文案 + 任务号，不能只藏在代码注释里。
5. 独立 QA 应基于固定 commit；本轮先本地提交，再让 QA 只读复核。

## 6. 独立 QA 后的修复（2026-10-29 下午）

独立 QA 在 `e18166b` 裁决 P0=0 / P1=1 / P2=8 / P3=6。已修复：
- `P1-1`：clean 先删父行再子查询导致 14 行孤儿 `quote_item`；改为先存 id、删父、按 id 删子，`verify-clean` 增两行断言，实测 `quote_item=0/orphan=0`。
- `P2-1`：退回重试仍用快照读；改 attempt==0 普通读、之后 `FOR UPDATE`，新增并发退回用例。
- `P2-2`：幂等回放先于主体校验；`idempotency_record.created_by` 参与回放校验，新增跨账号 403 用例。
- `P2-3`：reserve/consume 加锁顺序相反；统一 usage→stock，并加 `PessimisticLockingFailureException → 409/4202` 兜底。
- `P2-4`：13 行硬编码色值全部迁入令牌。
- 文档类 P2/P3：请求数 13→15、契约差异补登记、STATUS 契约口径、ADR 引用、`status[]`→重复 `status` 等。

## 7. 未完成 / 交接

- `T-P302`（报价编辑、质检提交、交付、库存写入口）、`T-P303`（axe/Lighthouse）、`T-P211`、`T-P215`（P2 全链路门禁）。
- 应用运行账号仍为 root（`R16` 应用侧未关）。
- 详见 `STATUS.md §6`、`HANDOFF.md §4`。