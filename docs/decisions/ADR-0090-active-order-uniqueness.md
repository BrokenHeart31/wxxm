# ADR-0090 · 同一设备只允许一张未结束工单：设备行锁 + 事务内断言

- **Status**: Accepted
- **Date**: 2026-11-13
- **Round**: Round-3（业务异常治理）
- **关闭风险**: `R115`
- **实施**: `OrderService#requireNoActiveOrder`、`DeviceMapper#lockActiveById`、`RepairOrderMapper#findActiveByDeviceId`、`ActiveOrderExistsException`

## 1. Context（问题是什么）

建单 `POST /api/orders` 只校验"设备是否存在"（`device.sn` 有唯一键），**没有校验"这台设备是否已经有一张在修的工单"**。
结果是同一台平板可以同时挂 3 张单，分别停在检测、维修、待交付：

- 库存会对同一台机器重复预留，配件被算两次；
- 两名技师各自推进，谁也不知道对方在改同一台机器；
- 客户会收到两份报价；
- 售后追溯时"这台机器修过几次"变成一笔糊涂账。

历史数据已经出现了这种情况（见 §5 审计），所以这不是理论风险。

## 2. Decision（选择什么方案）

**同一台设备（`device.id`）在同一时刻最多只有一张"未结束"工单**；"未结束" = `status NOT IN (70, 80)`。
约束由**后端**在建单事务内保证，实现方式是**对设备行加悲观写锁，再查活动工单**：

```
BEGIN
  ... resolveOrCreate(device)            -- 不存在则插入，sn 唯一键兜住并发插入
  SELECT ... FROM device WHERE id=? FOR UPDATE   -- ① 串行化同一设备的并发建单
  SELECT ... FROM repair_order WHERE device_id=? AND status NOT IN (70,80) LIMIT 1  -- ②
  IF 命中 -> 抛 ActiveOrderExistsException（409 + 4202 + reason=ACTIVE_ORDER_EXISTS）
  INSERT repair_order ...
COMMIT
```

### 为什么这样就够（并发正确性论证）

关键在于**两个并发请求必然指向同一行 `device`**。先到者持有该行的写锁直到提交；
后到者的 ① 会阻塞，等先到者提交后才返回，此时 ② 一定能看到刚插入的工单，从而被拒绝。

这排除了经典的 check-then-insert 竞态：

```
T1: SELECT count(*) = 0        T2: SELECT count(*) = 0
T1: INSERT ok                  T2: INSERT ok      ← 两张活动工单
```

`sn` 唯一键另外保证"同一 SN 不会变成两条 device 行"，所以锁的对象是稳定的：
不会出现 A 锁 device#10、B 却插入了 device#11 的情况（若两请求同时新建同 SN 设备，
其中一方会先撞 `uk_device_sn`，由 `ConcurrentInsertConflictException` 转为 409 可重试）。

## 3. Alternatives（评估过什么，为什么没选）

| 方案 | 为什么没选 |
|---|---|
| **A. 只做应用层 `SELECT COUNT(*)` 再插入** | 并发下两请求都能查到 0 行，双双插入成功。这正是要修的问题。 |
| **B. 生成列 + 唯一索引**（`active_device_id = status 活动时取 device_id`，`UNIQUE`） | 语义最漂亮、DB 层兜底最强，**但当前库里有 2 台设备已存在两条活动工单**（§5），`ALTER TABLE` 会直接失败。唯一能让它上线的前提是"迁移时自动撤掉一张"，那等于用 DDL 改业务事实——本项目禁止自动改历史数据。因此把它作为**目标态**保留，等数据治理完成后再上（见 §7）。 |
| **C. 设备身份锁表**（`device_lock(device_id)` 插一行再锁） | 多一张表 + 一套清理逻辑（崩溃残留行），收益与 A 相同。锁已有的 `device` 行更简单。 |
| **D. 分布式锁 / Redis** | 引入新中间件，`ADR-0035` 明确禁止；且单库场景用 DB 行锁已足够。 |
| **E. 前端先查再拦** | 前端拦是提示不是边界：绕开页面直接调接口就失效。且并发窗口依旧存在。 |

## 4. 语义词：重复单 vs 再次送修

"同一设备只能一张活动单"**不是**"同一 SN 永远只能建一次"：

- 旧单进入终态（**70 已交付 / 80 已取消**）后，可以正常再建新单 → 这就是"再次送修"；
- 新单可用 `sourceOrderId` 关联历史工单（售后/返修派生），这是既有的合法路径；
- 售后单（`after_sales_case`）与维修单是两张表：售后按原单派生，**不因 SN 相同被判非法**。

因此约束只作用于"活动窗口"，不阻断返修与售后。

## 5. 历史数据审计（本轮真实执行）

```sql
SELECT device_id, COUNT(*) c, GROUP_CONCAT(CONCAT(id, ':', status) ORDER BY id)
FROM repair_order
WHERE status IN (10,20,30,40,50,60)
GROUP BY device_id HAVING c > 1;
```

`wxxm_test`（本地演示库，893 张单）实际输出：

| device_id | 活动单数 | 明细 |
|---|---:|---|
| 8100003 | 2 | `8200003:30`、`8200009:30` |
| 8100005 | 2 | `8200005:50`、`8200010:60` |

两处都是**同一设备的两张活动单**，属于方案 B 的阻塞项，也是 §2 方案能直接上线的原因（行锁不要求历史数据干净）。

**处理建议（不由本 ADR 自动执行）**：逐条人工判定——若确为重复录入，把其中一张以
`CANCEL_DIAGNOSING/REFUSE_REPAIR`（取消原因码 2「重复报修」）走正式撤单流程，保留状态更靠前的一张；
若确为真实并行（例如客户同时送修两台同型号但登记成了同一设备），则修 `device` 数据而不是撤单。
两条都必须留 `order_status_log` 与审计，不允许直接 `UPDATE repair_order SET status=80`。

## 6. Consequences

- 建单多一次 `SELECT ... FOR UPDATE`：同设备并发时会排队，不同设备互不影响（行锁粒度）。
- 冲突响应是 **409 + 4202 + `reason=ACTIVE_ORDER_EXISTS`**，`data` 只含 `orderId/orderNo/statusCode/statusLabel`，
  **不含客户、设备、金额**——跨网点账号撞到冲突时也不该借此读到别人单子的内容。
- 与 `4106`（版本过期）刻意区分：4106 的处置是"刷新重试"，这里的是"去处理那张已有单"。
- 失败请求整体回滚：`ActionGuard` 的幂等记录、设备行、工单行都不会留下半条。

## 7. 后续（未做，明确挂账）

1. 数据治理完成后补 **方案 B** 的 DDL（`V21`），让 DB 层也兜住；草稿：

   ```sql
   ALTER TABLE repair_order
     ADD COLUMN active_device_id BIGINT GENERATED ALWAYS AS (
       CASE WHEN status NOT IN (70, 80) THEN device_id END) STORED,
     ADD UNIQUE KEY uk_repair_order_active_device (active_device_id);
   ```

2. 建单页把 409 做成"去处理已有工单"的跳转（当前只提示单号）。
3. 设备身份规范化（SN 大小写/空格）另立 ADR：`sn` 现状区分大小写，本轮未改。

## 8. 验证

见 `docs/maintenance/ROUND-3-REPORT.md` §3：单元测试覆盖"冲突构造与 reason"，
集成测试 `ActiveOrderConflictIT` 覆盖"同 SN 并发建单恰好一张成功"；
本机双实例实测状态见报告（`wxxm_test` 缺 V19 表，启动失败，未执行）。

## 9. Round-4 修订（2026-11-16，双实例实测之后）

### 9.1 结论修正：只加行锁**不够**，必须把建单事务降到 READ_COMMITTED

Round-4 用两个独立 JVM（8091/8092）连同一个隔离库跑了 30 轮同 SN 并发建单，
**两个请求都返回 200、库里出现两张活动单**。锁定生效（两条 `created_at` 相差 20~40ms，
`sys.innodb_lock_waits` 抓到 `SELECT ... FOR UPDATE` 等 `INSERT INTO repair_order` 的行锁），
但 §2 里"后到者一定能看到先到者插入的工单"这句**在本项目默认隔离级别下是错的**：

1. `create()` 的第一条一致性读（`findActiveBySn` 查设备）就打开了快照；
2. `SELECT ... FOR UPDATE` 是**当前读**，拿到最新行，但**不会刷新快照**；
3. 随后的 `findActiveByDeviceId` 是普通一致性读，用的仍是第 1 步的旧快照 → 看不到对方刚提交的工单；
4. 于是两边都通过断言，双双插入。

**修正**（`OrderService#create`）：`@Transactional(isolation = Isolation.READ_COMMITTED)`。
互斥仍由设备行锁提供（所有建单路径都先锁同一行），READ_COMMITTED 只保证"拿到锁之后的查询能看到最新已提交数据"。
不需要给活动工单查询加 `FOR UPDATE`（那会引入间隙锁与额外死锁面）。

### 9.2 另一个必须记的坑：文本块吞掉了 `SELECT` 后的空格

`findActiveByDeviceId` 原来写成：

```java
@Select("""
        SELECT """ + COLUMNS + """
        FROM repair_order ...
        """)
```

Java 文本块会**去掉每行尾部空格**，`"SELECT "` 变成 `"SELECT"`，拼出来是 `SELECTid, order_no, ...`，
MySQL 直接 `1062` 语法错误 → 500。这条 SQL 在 Round-3 只有单测（mock mapper），**从未在真实请求下执行过**，
所以"编译通过 + 4/4 单测"没有暴露它。已改为普通字符串拼接。

### 9.3 实测结果（Round-4）

| 场景 | 轮次 | 结果 |
|---|---:|---|
| 同设备并发建单（设备已存在） | 30 | 30/30：一成一败（409+`ACTIVE_ORDER_EXISTS`） |
| 同 SN 并发建档+建单（设备不存在） | 10 | 10/10：一成一败 |
| 外部会话持锁 6s，请求等待 | 1 | 阻塞 4670ms 后成功（真等锁，不是穿透） |
| A 事务回滚（附件越权）→ B 建单 | 20 | 20/20（12 轮走真回滚、8 轮退化为 409，均无重复单） |
| 不同设备并发 | 10 | 10/10 双成功，无排队 |
| 旧单已交付(70) / 已取消(80) → 再送修 | 5+5 | 10/10 |
| 两个网点同时建同一设备 | 10 | 10/10 一成一败 |

数据库终态：`ACTIVE_DUP = 0`（按 device_id 分组，活动单数 >1 的组合为 0）。
证据：`docs/maintenance/ROUND-4-REPORT.md` §2、`_logs/r4/conc-*.jsonl`、`_logs/r4/lock-waits-*.txt`。

### 9.4 仍然挂账

- 方案 B（生成列 + 唯一索引）仍未上：需要先治理历史库里 2 处同设备双活动单。
- 设备 SN 归一化：`uk_device_sn` 的排序规则是 `utf8mb4_0900_ai_ci`（大小写不敏感），
  所以 `ABC` 与 `abc` 实际是**同一台设备**——`ROUND-3-REPORT.md` 里"SN 区分大小写"的说法不成立，本轮已核实并更正。
