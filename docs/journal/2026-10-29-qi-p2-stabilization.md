# 2026-10-29 · P2 稳定化：建基线、补 A-01/A-02/A-07、两轮独立 QA

> 角色：实现者（非最终审核者）。审核由两个独立 QA 子代理完成，结论见
> `docs/test/2026-10-29-p2-stabilization.md`。
> 上一轮入口：`docs/review/02-p2-checkpoint-independent-audit.md`（P2 checkpoint 独立审查）。

## 1. 目标

1. 把审计时"全部未提交"的 173 项成果**安全落成本地检查点**（不推送、不动 `main`）。
2. 修掉审计的三条实质缺口：`A-01`（NFF 六前置零测试）、`A-02`（拒报价端点零测试）、
   `A-07`（业务唯一键冲突落 500）。
3. 消除治理文档自相矛盾，给下一轮留下**唯一入口**。

## 2. 做法

| 步骤 | 动作 |
|---|---|
| 固定成果 | 逐文件 `git hash-object` 与审计基线比对（`IDENTICAL`）→ 按"文档 / 后端代码 / 治理状态"三组拆分；治理状态组因含矛盾，**延后到文档修好再提交** |
| 建检查点 | `2f32059`（文档 15 项）→ `bea1fa1`（后端 156 项）→ 此时代码可用、状态文档仍未提交 |
| 补 A-01 | `NffCloseIT` 15 条；正例走**真实审批端点**而不是直接塞 `approval_record` |
| 补 A-02 | `QuoteRejectIT` 11 条；路径以 `QuoteController` 实际映射为准（`/orders/{id}/quotes/{vid}/reject`） |
| 补 A-07 | `ReservationReleaser` 三分：同参跳过 / 异参 `422` / 并发 `409`；新增 `BizKeyConflictException`（复用 `4202`，**不新增码**） |
| 回归 | `mvn -o -B clean test` + `mvn -o -B -Pit test` |
| 独立 QA | 第一轮在 `4bba53b` 查出 `P1-1`；修复后 `b353380` 二轮复核通过 |

## 3. 判断（含被否掉的备选）

1. **P1 与 P2 不按文件拆提交**：`ApiCode`/`GlobalExceptionHandler`/`CustomerMapper` 等 6 个文件同时承载
   两阶段改动，硬拆会产出**未经编译验证**的中间提交，违反"可验证优先于好看"。改为按产物类型拆。
2. **N4 不伪造 4104**：`ck_dr_nff_qc` 已在库层禁止"NFF + 要求质检"。要么改约束（任务明令禁止），
   要么在库层验证——选后者，并在类注释写明"接口层 4104 是防御性冗余"。
3. **A-07 用预检 + 1062 兜底两条路径**：预检避免"重复释放把预留扣两次"的无谓写；`1062` 兜住并发。
   只做其一都会留洞。
4. **不新增业务码**：`BIZ_KEY_CONFLICT` / `CONCURRENT_INSERT_CONFLICT` 都是 `api-spec §3.2` 已定义的
   `data.reason`，只加异常类与 handler，不碰码表。

## 4. 踩坑（现象 → 根因 → 处理）

### 4.1 测试里断言"回滚"得到假的 `status=4`

- **现象**：`expectedVersion` 过期 → 断言报价仍是 `SENT(2)`，实际读到 `4`，测试红。
- **根因**：测试类 `@Transactional` 开了一个外层事务，服务的 `@Transactional` 以 `REQUIRED` **加入**它；
  异常只把外层标记 rollback-only，写入在方法返回前**仍然可见**。"回滚"要到测试结束才发生。
- **处理**：在测试事务内再开一个 `NESTED`（savepoint）边界发请求，服务失败后被标记 rollback-only，
  `TransactionTemplate` 提交时回滚到 savepoint，于是能观测到真实的 `2`；并在**边界内**补一条
  `status=4` 的中间断言，证明是"写了又回滚"而不是"从未写入"。
- **教训**：**在 `@Transactional` 测试里断言"没有副作用"是不可靠的**，除非副作用是在异常抛出**之前**
  就发生、且你能证明它"发生过又消失"。

### 4.2 提交夹具后报价删不掉

- **现象**：改用 `NOT_SUPPORTED` 真事务后，`cleanup` 报
  `quote_item frozen: parent quote_version is not DRAFT (delete rejected)`。
- **根因**：`trg_quote_item_bd` 要求父版本是草稿才允许删；而 `trg_quote_version_bu` 又禁止"回到草稿"。
  两条触发器合起来 = **非草稿报价永久不可删**（这正是"历史不可篡改"的设计）。
- **处理**：放弃 `NOT_SUPPORTED` 方案，回到 savepoint；并手工清理了那次误提交的夹具
  （先删 `quote_version` 再删 `quote_item`，因为父行不存在时触发器条件为 NULL 不触发）。
- **教训**：**带不可变触发器的表，夹具绝不能在测试事务外提交**。这类表只适合"事务内 + 回滚"。

### 4.3 `409` 分支是死代码（QA 第一轮 `P1-1`）

- **现象**：契约要求"并发撞业务唯一键 → 409 可重试"，但代码永远返回 422。
- **根因**：`catch (DataIntegrityViolationException)` 里用**普通 SELECT** 回读。MySQL 默认
  `REPEATABLE READ`，普通 SELECT 是一致性快照读，只能看到"本事务第一条读之前"已提交的数据；
  并发方是在本事务**进行中**才提交的，快照里根本没有它 → 回读必然 `null` → 误判为"异参" → 422。
  两条单测还用 `thenReturn(null, existing(...))` 伪造了第二次读，把这个缺陷**掩盖成绿**。
- **处理**：新增 `findTxnByBizKeyForUpdate`（`SELECT … FOR UPDATE`，当前读），catch 块改用它；
  单测拆成"预检桩 + 当前读桩"两段，不再伪造时序。QA 二轮用两个真实 MySQL 会话实测确认修复
  （普通 SELECT=0 行、`FOR UPDATE`=1 行）。
- **教训**：**"先查后判"在事务里必须区分快照读与当前读**。凡是判断"并发方是否已经写了"，一律当前读。

### 4.4 修好当前读后冒出死锁（QA 二轮 `P3-1`）

- **现象**：`1062` 之后 `FOR UPDATE` 要排他锁，而失败的 INSERT 已留下共享锁 → 两个并发重试互等 →
  MySQL `1213` → `DeadlockLoserDataAccessException` **不是** `DataIntegrityViolationException`，
  冒到兜底 handler 变 **500**。
- **处理**：在回读外面再包一层 `catch (PessimisticLockingFailureException)` → 抛
  `ConcurrentInsertConflictException`（409，可重试）；补一条单测钉住。
- **教训**：**把 1062 映射对了不等于并发路径就对了**——锁升级本身会引入新的失败模式。

### 4.5 `git status` 折叠目录导致数量口径偏差

- **现象**：上一轮报告写"120 项新增"，实测 `-uall` 展开是 151 项。
- **根因**：`git status` 默认把未跟踪**目录**折叠成一行；`backend/src/main/java/com/wxxm/domain/` 这种
  目录只算 1 项。
- **处理**：本轮所有清单一律用 `git status --porcelain=v1 -uall`。
- **教训**：**报数量必须声明口径**，否则"131 项"和"173 项"能同时"正确"。

## 5. 验证

| 项 | 结果 |
|---|---|
| 审计基线一致性 | 173 项 `git hash-object` 与上一轮审计清单 `IDENTICAL`（改动前后各一次） |
| 单测 | `mvn -o -B clean test` 全绿，数字见测试报告 |
| 集成 | `mvn -o -B -Pit test` 全绿，`Skipped=0`（证明不是环境缺失静默跳过） |
| 数据库 | 跑完 `wxxm_test` 无夹具残留，`part=3`/`part_stock=3` 为种子基线 |
| 独立 QA | 第一轮查出 1 条 P1 + 3 条 P2/P3；修复后第二轮实测确认，判定"有条件通过" |

## 6. 可复用结论

1. `@Transactional` 测试里，"无副作用"要靠 **savepoint 边界 + 边界内中间断言**证明，不能只看最终值。
2. 任何"并发是否已写入"的判断都必须用**当前读**；快照读只适合"本次事务之前"的稳定数据。
3. 有不可变触发器的表（`quote_version`/`quote_item`/`report_version`），**夹具只能在事务内造**。
4. 库层 `CHECK` 已经禁止的状态，不要为了"覆盖接口分支"去改约束；改为在库层做隔离验证并写明理由。
5. 汇报测试数字时同时给 **Tests/Failures/Errors/Skipped + 退出码 + 命令**，缺一项就可被质疑。
