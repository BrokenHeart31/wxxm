# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。上一轮次：**P2 稳定化（建基线 + 补 A-01/A-02/A-07 + 两轮独立 QA，2026-10-29）**。

---

## 0. 三十秒版

P2 核心闭环（`T-P214`→`T-P201`→`T-P202`→`T-P106`→`T-P203`→`T-P205`→`T-P212`→`T-P206`）已实现并**固化成本地检查点**：
`2f32059`（文档）→ `bea1fa1`（后端 156 文件）→ `4bba53b`（补 A-01/A-02/A-07）→ `b353380`（修 QA `P1-1`）→ **`375b53d`（最终代码：处置二轮 QA 的 P3）**。
审计指出的三条实质缺口（NFF 六前置零测试、拒绝报价零测试、业务键冲突落 500）**已关闭**，
测试从 96/103 增至 **106 单测 + 132 集成，全绿、Skipped=0**。

**但 P2 未冻结**：`T-P215`（全链路验收门禁）尚未执行，`T-P204`/`T-P210`/`T-P211`/`T-P207` 未开工，
`T-P209`/`T-P213` 只有实现没有独立验收。

**下一轮唯一入口：`T-P113`（迁移专用账号）**——在 `T-P207` 之前必须先做，理由见 §4。

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | 173 项成果按"文档 / 后端 / 治理状态"拆成检查点，**治理状态组因含矛盾而延后提交** | `2f32059`、`bea1fa1` |
| 2 | `A-01`：`NffCloseIT` 15 条（1 正例走真实审批端点 + 六前置逐条 + 审批 3 + 权限 2 + 状态 1 + 参数 1） | `backend/src/test/java/com/wxxm/it/NffCloseIT.java` |
| 3 | `A-02`：`QuoteRejectIT` 11 条（历史保留 / 权限 / 状态 / 幂等 / savepoint 回滚证明） | `.../it/QuoteRejectIT.java` |
| 4 | `A-07`：`ReservationReleaser` 三分业务键冲突；新增 `BizKeyConflictException`（复用 `4202`，**不新增码**） | `.../service/order/ReservationReleaser.java`、`.../common/exception/BizKeyConflictException.java` |
| 5 | 真实 `1062` 集成用例（手工真事务 + 事务内取快照 + 另一连接插入提交） | `.../it/PartBizKeyConflictIT.java` |
| 6 | 单测覆盖四分类语义 + 死锁映射 | `.../unit/ReservationReleaserTest.java`（8 条） |
| 7 | `TODO.md` P2 台账按证据重写；`STATUS`/`HANDOFF` 三方对齐；契约哈希订正；`docs/api/README` 删失真陈述 | `TODO.md`、`STATUS.md`、`docs/api/README.md` |
| 8 | 机器绝对路径 2 处改占位 | `backend/README.md`、`docs/test/2026-10-28-t-p104-backend-skeleton.md` |
| 9 | 两轮独立 QA（实现者未自任审核者） | `docs/test/2026-10-29-p2-stabilization.md §8` |

## 2. 工作区 vs 已提交

| 项 | 状态 |
|---|---|
| 分支 | `feat/p1-exit-p2-core`（基于 `b6e9809`；**无 upstream，从未推送**） |
| 代码 | 已提交至 **`375b53d`**（A-01/A-02/A-07 + 两轮 QA 处置；`b353380` 为二轮 QA 复核对象） |
| 文档/状态 | 本轮收口提交（`STATUS`/`HANDOFF`/`TODO`/`docs/api/README`/测试报告/日记/`t-p104` 路径） |
| `db/**` | **三轮零改动**（LF 归一化哈希与 R1 一致） |
| `_reference/**` | 零改动 |
| `_logs/**`、`_qa115/**` | gitignored，**不入库** |

## 3. 测试真实运行情况

| 命令 | 结果 |
|---|---|
| `cd backend && mvn -o -B clean test` | ✅ **106/106**，exit 0（P2 首段 96 → 本轮 +10） |
| `cd backend && mvn -o -B -Pit test` | ✅ **132/132**，exit 0（P2 首段 103 → 本轮 +29） |
| `wxxm_test` 跑完残留 | `repair_order/customer/quote_version/part_stock_txn/part_usage/report_version/idempotency_record` 全 **0**；`part=3`/`part_stock=3` 为种子 |
| 独立 QA | R1（`4bba53b`）查 1 条 P1；R2（`b353380`）判定"有条件通过"；R2 后 3 条 P3 已修 2 条、补测 1 条 |

> **数字纪律（`QA115R2-D08` 教训）**：只报自己命令的原文数字，**禁止推算**；报数必须带命令、五项计数与退出码。

## 4. 未解决问题与风险（按优先级）

1. **`R16` → `T-P113` 是下一轮唯一入口**：迁移账号仍是 `root@localhost` + `ON *.*`，隔离只靠脚本内的库名断言；
   而 `T-P207` 的演示数据脚本要删数据。两者叠加会放大误伤面，故**必须先做 `T-P113`**。
2. **`T-P215` 是 P2 的结论性门禁**：仍未覆盖 17 条边逐条流水断言、`T-P213`/`T-P209` 的独立验收、
   `T-P108b` 层 3 判定。**在此之前不得宣称 P2 完成或冻结**。
3. **`R26` 台账与实测不符**：`T-P108b` 记"未执行"，但 `WarrantyFlowIT` 已用真 HTTP 跑通含 TECH 提交诊断的链路
   ——`T-P215` 时要**重新判定**，不要继续挂账。
4. **`R30` 幂等口径**：`sameRelease` 比较的是"服务端按当前台账算出的 qty"，两次之间若有部分消耗，
   同 `requestId` 重试会判 422 而非幂等成功。`T-P210` 设计三段流水时需重新确认。
5. **`R31` 死锁**：`1062` 后的 `FOR UPDATE` 仍可能死锁（已映射 409，不落 500），压测时观察 `1213` 频率。
6. **`R24` 探针可删但先别删**：`AuthFlowIT`/`AuthLiveHttpIT` 仍依赖 `/api/probe/diagnosis-write`。
7. **`R27` 前端未开工**：P2 门禁只认 HTTP+DB，UI 顺延到 `T-P105` 之后。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `T-P204`/`T-P210`（配件消耗/台账） | 任务明确不在本轮；`ReservationReleaser` 只承担 `/actions` 的 RELEASE 副作用 |
| `T-P211`（售后事件） | 同上；表与 Mapper 在，无 Service/端点 |
| `T-P207`（演示数据） | 依赖 `T-P113` 先做 |
| `T-P113`（迁移账号） | **任务明确"不要提前开始下一轮的数据库权限工作"** |
| `T-P215`（全链路验收） | 下一轮门禁；本轮只关掉它清单里的 A-01/A-02 两项 |
| 修改 `wxxm` / `lims` 库 | 只操作 `wxxm_test` |
| `git push` / 改 `main` | 用户未授权；分支保持无 upstream |

## 6. 下一轮从哪开始（唯一入口）

```
T-P113 迁移专用账号（wxxm_migrator，只授 wxxm_test.*）
   |
   v
T-P207 演示数据（db/seed/demo/ + scripts/reset-demo.sh，ADR-0054）
   |
   v
T-P215 全链路验收门禁（17 边流水断言 / T-P213 / T-P209 / T-P108b 复核）
   |
   v
P2 冻结判定
```

配件线（`T-P204` → `T-P210`）可与上述并行，但**必须复用** `PartLedgerMapper.releaseStock` 与
`ReservationReleaser` 的三分语义，**不得另写第二套释放 SQL**。

### 6.1 启动前必读（按序，≤30 分钟）

1. `docs/test/2026-10-29-p2-stabilization.md`（本轮全部证据 + `T-P215` 剩余项清单）
2. `docs/journal/2026-10-29-qi-p2-stabilization.md` §4（四个坑：事务回滚不可观测 / 不可删夹具 / 快照读 / 死锁）
3. `docs/api/api-spec.md` §3.2（`data.reason` 四值）与 §6（并发协议）
4. `docs/design/11-p2-core-loop-arch.md` §2（17 边 → `event_type` 权威表）、§5.5（400 落点三条禁令）
5. `DECISIONS.md`：`ADR-0049`、`0050`、`0052`、`0053`、`ADR-0054`（演示数据不进 Flyway 链）
6. `TODO.md` §P2 稳定化表（A-01/A-02/A-07 的处置与证据）

### 6.2 启动门禁（任一不满足不得宣称"P2 完成"）

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 单测 | `mvn -o -B clean test` **≥106** 且全绿 |
| 2 | 集成 | `mvn -o -B -Pit test` **≥132** 且全绿 |
| 3 | 库卫生 | 跑完 `wxxm_test` 无夹具残留（`part`/`part_stock` 为 3/3 种子） |
| 4 | 400 语义 | `grep -rn "illegalTransition" backend/src/main/java` = **0** |
| 5 | 无 Controller 私设 400 | `grep -rn "badRequest()" backend/src/main/java/com/wxxm/controller` = **0** |
| 6 | 流水 | 每条成功迁移恰好 1 行 `order_status_log`，`event_type` 由 action 唯一确定 |
| 7 | 业务键冲突 | 同键异参 **422** + `BIZ_KEY_CONFLICT`、并发 **409**；不得出现 500 |

## 7. 下一轮开工前必须知道的约束

1. **迁移唯一入口** `db/scripts/migrate.sh`；后端 `spring.flyway.enabled=false`，启动不迁库。
2. **`wxxm_test` 独占**：`-Pit` 与 `db/verify` **不得同时跑**。
3. **凭据三件套**只走环境变量；本地用 `source _logs/env.sh`（gitignored）。
4. **权限码只来自服务端**；`branchId` 只从 `AuthPrincipal` 推导，客户端传的一律走 `DataScope.resolveBranch` 校验。
5. **动作只走 action 码**；金额、状态机、幂等口径照契约，不自行发明。
6. **`event_type` 只能是 1~6**；`/actions` 只产生 1/2/3/4（`5` 售后、`6` 字段变更另有触发点）。
7. 切片夹具要 `@Profile("slice")` 隔离；集成夹具用 `@Transactional` 回滚 + 自建行（**不改种子行**）。
8. **带不可变触发器的表（`quote_version`/`quote_item`/`report_version`）夹具只能在事务内造**——
   一旦提交，非草稿报价**永久不可删**（本轮实测踩过，见 journal §4.2）。
9. **判断"并发是否已写入"必须用当前读**（`FOR UPDATE`）；快照读在 `REPEATABLE READ` 下看不到并发提交。
