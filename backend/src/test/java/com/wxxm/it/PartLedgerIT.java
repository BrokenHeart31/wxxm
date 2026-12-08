package com.wxxm.it;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 配件台账四条端点的**真库**验收（`T-P204`/`T-P210`；契约 `endpoints-quote-part §5~§7、§12`）。
 *
 * <p>覆盖五类判据：
 * <ol>
 *   <li>**数量正确性**：预留只加 `qty_reserved`；消耗同减 `on_hand`/`reserved`；退回只加 `on_hand`；
 *       释放只减 `reserved`（**`on_hand` 不变**，防"用 RETURN 冒充 RELEASE"的虚增）；</li>
 *   <li>**条件更新与回滚**：库存不足 `4201`、未预留消耗 `4103`、超退 `4103`、超释放 `4201`，
 *       且失败时 `part_stock_txn` **0 行**、库存与 `part_usage` 均未变；</li>
 *   <li>**双层幂等**：同 `requestId` 换 `Idempotency-Key` 重放 → `200` + `replayed=true` + 仍只 1 条流水；</li>
 *   <li>**状态与权限**：S10 → `4101`、S70 → `4102`；缺权限 `403`、跨网点 `403`；</li>
 *   <li>**参数闭集**：重复 `partId` / `qty` 越界 / `reasonCode` 越界 / `reasonCode=4` 缺说明 → `400`。</li>
 * </ol>
 *
 * <p>夹具全部自建高位 id，`@Transactional` 结束回滚，不碰种子 `part`/`part_stock` 行。
 */
class PartLedgerIT extends AbstractOrderItSupport {

    private static final long BASE_PART = 9_450_100L;
    private static final long BASE_STOCK = 9_450_200L;
    private static final long BASE_CUSTOMER = 9_451_000L;
    private static final long BASE_DEVICE = 9_452_000L;
    private static final long BASE_ORDER = 9_453_000L;
    /** 唯一一个**不参与测试事务**的用例的固定 id 段（原子性必须真提交/真回滚才能断言）。 */
    private static final long NON_TX_SEQ = 99L;
    private static final long NON_TX_PART = BASE_PART + NON_TX_SEQ;
    private static final long NON_TX_STOCK = BASE_STOCK + NON_TX_SEQ;
    private static final long NON_TX_ORDER = BASE_ORDER + NON_TX_SEQ;
    private static final long NON_TX_CUSTOMER = BASE_CUSTOMER + NON_TX_SEQ;
    private static final long NON_TX_DEVICE = BASE_DEVICE + NON_TX_SEQ;
    private static final long NON_TX_USER = 9_449_000L + NON_TX_SEQ;

    private final List<String> committedIdemKeys = new ArrayList<>();

    /**
     * 只为 {@link #shouldRollbackWholeRequestWhenOneLineInsufficient()} 清理**已提交**夹具。
     * 其余用例走测试事务回滚，这里按固定 id 删除是幂等的 no-op。
     */
    @AfterEach
    void cleanupCommittedFixture() {
        for (String key : committedIdemKeys) {
            jdbc.update("DELETE FROM idempotency_record WHERE scope = 'part:reserve' AND idem_key = ?", key);
        }
        committedIdemKeys.clear();
        jdbc.update("DELETE FROM part_stock_txn WHERE order_id = ? OR part_id IN (?, ?)",
                NON_TX_ORDER, NON_TX_PART, NON_TX_PART + 1);
        jdbc.update("DELETE FROM part_usage WHERE order_id = ?", NON_TX_ORDER);
        jdbc.update("DELETE FROM part_stock WHERE part_id IN (?, ?)", NON_TX_PART, NON_TX_PART + 1);
        jdbc.update("DELETE FROM part WHERE id IN (?, ?)", NON_TX_PART, NON_TX_PART + 1);
        jdbc.update("DELETE FROM repair_order WHERE id = ?", NON_TX_ORDER);
        jdbc.update("DELETE FROM device WHERE id = ?", NON_TX_DEVICE);
        jdbc.update("DELETE FROM customer WHERE id = ?", NON_TX_CUSTOMER);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", NON_TX_USER);
        jdbc.update("DELETE FROM sys_user WHERE id = ?", NON_TX_USER);
    }

    // ------------------------------------------------------------------ 夹具

    private String token(String role, long seq) throws Exception {
        long userId = 9_449_000L + seq;
        String username = "it_pl_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    private long part(long seq, String price) {
        long id = BASE_PART + seq;
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
                VALUES (?, ?, ?, '件', ?, 1, NULL, 'it', 'it')
                """, id, "IT-PL-" + seq, "IT 配件" + seq, new BigDecimal(price));
        return id;
    }

    private void stock(long seq, long partId, String onHand, String reserved) {
        jdbc.update("""
                INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                                        created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, 0, 'it', 'it')
                """, BASE_STOCK + seq, partId, BRANCH_MAIN, new BigDecimal(onHand), new BigDecimal(reserved));
    }

    private long orderAt(long seq, int status) {
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 配件客户" + seq, String.format("1394%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-PL-" + seq, LocalDate.now().minusMonths(2), 12, "JD");
        return createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, status >= 30 ? 2 : 0,
                status >= 40 ? 3 : 0);
    }

    private static String items(long partId, String qty) {
        return "{\"items\":[{\"partId\":" + partId + ",\"qty\":\"" + qty + "\"}]";
    }

    private static String reserveBody(long partId, String qty, String requestId) {
        return items(partId, qty) + ",\"requestId\":\"" + requestId + "\"}";
    }

    private static String consumeBody(long partId, String qty, String requestId) {
        return reserveBody(partId, qty, requestId);
    }

    private static String returnBody(long partId, String qty, int reasonCode, String note, String requestId) {
        String base = items(partId, qty) + ",\"reasonCode\":" + reasonCode
                + ",\"requestId\":\"" + requestId + "\"";
        return note == null ? base + "}" : base + ",\"reasonNote\":\"" + note + "\"}";
    }

    private static String releaseBody(long partId, String qty, Integer reasonCode, String note,
                                      String requestId) {
        String base = items(partId, qty);
        if (reasonCode != null) {
            base += ",\"reasonCode\":" + reasonCode;
        }
        if (note != null) {
            base += ",\"reasonNote\":\"" + note + "\"";
        }
        return base + ",\"requestId\":\"" + requestId + "\"}";
    }

    private BigDecimal stock(long partId, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM part_stock WHERE part_id = ? AND branch_id = ?",
                BigDecimal.class, partId, BRANCH_MAIN);
    }

    private long txnCount(long orderId, int type) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ? AND txn_type = ?", Long.class,
                orderId, type);
        return value == null ? 0 : value;
    }

    private long txnCountByRequest(long orderId, int type, String requestId) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ? AND txn_type = ? "
                        + "AND biz_key LIKE ?", Long.class, orderId, type,
                orderId + ":%:3:" + requestId);
        return value == null ? 0 : value;
    }

    private BigDecimal usage(long orderId, long partId, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM part_usage WHERE order_id = ? AND part_id = ?",
                BigDecimal.class, orderId, partId);
    }

    // ------------------------------------------------------------------ RESERVE

    @Test
    @DisplayName("预留：只加 qty_reserved，写 RESERVE(2) 五列快照 + part_usage 累计，响应可用量由服务端算")
    void shouldReservePartsAndWriteTxnWithSnapshot() throws Exception {
        String wh = token("WH", 1);
        long partId = part(1, "899.00");
        stock(1, partId, "10.00", "0.00");
        long orderId = orderAt(1, 30);

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "2.00", "req-pl-000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.reserved[0].qty").value("2.00"))
                .andExpect(jsonPath("$.data.reserved[0].qtyOnHand").value("10.00"))
                .andExpect(jsonPath("$.data.reserved[0].qtyReserved").value("2.00"))
                .andExpect(jsonPath("$.data.reserved[0].available").value("8.00"))
                .andExpect(jsonPath("$.data.reserved[0].replayed").value(false))
                .andExpect(jsonPath("$.data.partUsage[0].reservedQty").value("2.00"));

        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("10.00");
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("2.00");
        assertThat(txnCount(orderId, 2)).isEqualTo(1);
        assertThat(usage(orderId, partId, "reserved_qty")).isEqualByComparingTo("2.00");
        assertThat(usage(orderId, partId, "unit_price_snapshot")).isEqualByComparingTo("899.00");
        // 快照五列：before_on_hand/after_on_hand/before_reserved/after_reserved 必须与余额一致
        var txn = jdbc.queryForMap("SELECT before_on_hand, after_on_hand, before_reserved, after_reserved, biz_key, "
                + "operator FROM part_stock_txn WHERE order_id = ? AND txn_type = 2", orderId);
        assertThat((BigDecimal) txn.get("before_on_hand")).isEqualByComparingTo("10.00");
        assertThat((BigDecimal) txn.get("after_on_hand")).isEqualByComparingTo("10.00");
        assertThat((BigDecimal) txn.get("before_reserved")).isEqualByComparingTo("0.00");
        assertThat((BigDecimal) txn.get("after_reserved")).isEqualByComparingTo("2.00");
        assertThat(txn.get("biz_key")).isEqualTo(orderId + ":" + partId + ":2:req-pl-000001");
        assertThat(txn.get("operator")).isNotNull();
    }

    @Test
    @DisplayName("预留幂等：同 requestId 换 Idempotency-Key 重放 -> 200 + replayed=true，仍只 1 条流水、预留不再增加")
    void shouldBeIdempotentByBizKeyOnReserve() throws Exception {
        String wh = token("WH", 2);
        long partId = part(2, "299.00");
        stock(2, partId, "10.00", "0.00");
        long orderId = orderAt(2, 30);
        String body = reserveBody(partId, "2.00", "req-pl-000011");

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(), body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(), body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.reserved[0].replayed").value(true));

        assertThat(txnCount(orderId, 2)).isEqualTo(1);
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("2.00");
    }

    @Test
    @DisplayName("幂等回放绑定主体：另一账号持同一 Idempotency-Key -> 403，不泄露首次响应")
    void shouldRejectReplayFromDifferentActor() throws Exception {
        String wh1 = token("WH", 30);
        String wh2 = token("WH", 31);
        long partId = part(30, "899.00");
        stock(30, partId, "10.00", "0.00");
        long orderId = orderAt(30, 30);
        String key = newIdemKey();
        String body = reserveBody(partId, "1.00", "req-pl-000301");

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh1, key, body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh2, key, body))
                .andExpect(status().isForbidden());
    }

    @Test
    void reservationReplayRequiresCurrentBranchAccess() throws Exception {
        long userId = 9_449_032L;
        createUser(userId, "it_pl_wh_32", BRANCH_MAIN, "WH");
        String token = login("it_pl_wh_32");
        long partId = part(32, "899.00");
        stock(32, partId, "10.00", "0.00");
        long orderId = orderAt(32, 30);
        String url = "/orders/" + orderId + "/parts/reservations";
        String key = newIdemKey();
        String body = reserveBody(partId, "1.00", "req-pl-000321");

        mvc.perform(postJson(url, token, key, body)).andExpect(jsonPath("$.code").value(0));
        jdbc.update("UPDATE sys_user SET branch_id = 2, auth_version = auth_version + 1 WHERE id = ?", userId);
        mvc.perform(postJson(url, login("it_pl_wh_32"), key, body)).andExpect(status().isForbidden());
        assertThat(txnCount(orderId, 2)).isEqualTo(1);
    }

    @Test
    @DisplayName("预留不足 -> 200 + 4201，且 part_stock_txn 0 行")
    void shouldRejectReserveWhenAvailableInsufficient() throws Exception {
        String wh = token("WH", 3);
        long partId = part(3, "129.00");
        stock(3, partId, "10.00", "9.00");
        long orderId = orderAt(3, 30);

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "2.00", "req-pl-000021")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4201));

        assertThat(txnCount(orderId, 2)).isZero();
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("9.00");
    }

    @Test
    @DisplayName("整请求回滚：第 1 行够、第 2 行不足 -> 4201，两条流水都不存在、第 1 行库存也不变")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRollbackWholeRequestWhenOneLineInsufficient() throws Exception {
        // 本方法必须**不加入**测试事务：@Transactional 测试会把服务事务并入测试事务，
        // 服务层抛异常只是把外层标记 rollback-only，写入在断言时仍然可见 —— 那样测不出"整请求回滚"。
        long userId = NON_TX_USER;
        createUser(userId, "it_pl_wh_99", BRANCH_MAIN, "WH");
        String wh = login("it_pl_wh_99");
        createCustomer(NON_TX_CUSTOMER, "IT 原子性客户", "13949999999");
        createDevice(NON_TX_DEVICE, NON_TX_CUSTOMER, "SN-IT-PL-99", LocalDate.now().minusMonths(2), 12, "JD");
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
                VALUES (?, 'IT-PL-99A', 'IT 原子性配件 A', '件', 899.00, 1, NULL, 'it', 'it')
                """, NON_TX_PART);
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
                VALUES (?, 'IT-PL-99B', 'IT 原子性配件 B', '件', 299.00, 1, NULL, 'it', 'it')
                """, NON_TX_PART + 1);
        jdbc.update("""
                INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                                        created_by, updated_by)
                VALUES (?, ?, ?, 10.00, 0.00, 0, 'it', 'it')
                """, NON_TX_STOCK, NON_TX_PART, BRANCH_MAIN);
        jdbc.update("""
                INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                                        created_by, updated_by)
                VALUES (?, ?, ?, 1.00, 1.00, 0, 'it', 'it')
                """, NON_TX_STOCK + 1, NON_TX_PART + 1, BRANCH_MAIN);
        long orderId = createOrder(NON_TX_ORDER, NON_TX_CUSTOMER, NON_TX_DEVICE, BRANCH_MAIN, 30, 0, 2, 0);
        long enough = NON_TX_PART;
        long shortPart = NON_TX_PART + 1;

        String body = "{\"items\":[{\"partId\":" + enough + ",\"qty\":\"2.00\"},"
                + "{\"partId\":" + shortPart + ",\"qty\":\"1.00\"}],"
                + "\"requestId\":\"req-pl-000031\"}";
        String idemKey = newIdemKey();
        committedIdemKeys.add(idemKey);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, idemKey, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4201));

        assertThat(txnCount(orderId, 2)).isZero();
        assertThat(stock(enough, "qty_reserved")).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM part_usage WHERE order_id = ?", Long.class, orderId))
                .isZero();
    }

    @Test
    @DisplayName("预留状态前置：S10 -> 4101；S70 -> 4102，库存均不动")
    void shouldRejectReserveAtIllegalStatus() throws Exception {
        String wh = token("WH", 5);
        long partId = part(6, "899.00");
        stock(6, partId, "10.00", "0.00");
        long early = orderAt(5, 10);
        long delivered = orderAt(6, 70);

        mvc.perform(postJson("/orders/" + early + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "1.00", "req-pl-000041")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(4101));
        mvc.perform(postJson("/orders/" + delivered + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "1.00", "req-pl-000042")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(4102));

        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("0.00");
        assertThat(txnCount(early, 2)).isZero();
    }

    @Test
    @DisplayName("参数闸门：重复 partId / qty=0 / qty 超上限 / 缺 requestId -> 400")
    void shouldRejectDuplicatePartIdAndInvalidQty() throws Exception {
        String wh = token("WH", 6);
        long partId = part(7, "899.00");
        stock(7, partId, "10.00", "0.00");
        long orderId = orderAt(7, 30);

        String duplicate = "{\"items\":[{\"partId\":" + partId + ",\"qty\":\"1.00\"},"
                + "{\"partId\":" + partId + ",\"qty\":\"1.00\"}],\"requestId\":\"req-pl-000051\"}";
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(), duplicate))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "0", "req-pl-000052")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "10000.00", "req-pl-000053")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        "{\"items\":[{\"partId\":" + partId + ",\"qty\":\"1.00\"}]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("权限：TECH 无 part:issue -> 403；跨网点 WH -> 403（真 HTTP 状态码）")
    void shouldRejectReserveWithoutPermissionOrCrossBranch() throws Exception {
        long partId = part(8, "899.00");
        stock(8, partId, "10.00", "0.00");
        long orderId = orderAt(8, 30);

        String tech = token("TECH", 7);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", tech, newIdemKey(),
                        reserveBody(partId, "1.00", "req-pl-000061")))
                .andExpect(status().isForbidden());

        // 跨网点 WH：账号在 branch 9_449_9xx，工单在 BRANCH_MAIN
        long otherBranch = 9_449_900L;
        createBranch(otherBranch, "ITPL2");
        long whId = 9_449_107L;
        createUser(whId, "it_pl_wh_x", otherBranch, "WH");
        String crossWh = login("it_pl_wh_x");
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", crossWh, newIdemKey(),
                        reserveBody(partId, "1.00", "req-pl-000062")))
                .andExpect(status().isForbidden());

        assertThat(txnCount(orderId, 2)).isZero();
    }

    // ------------------------------------------------------------------ CONSUME

    @Test
    @DisplayName("消耗：on_hand 与 reserved 同减、part_usage 累加，写 CONSUME(4) 流水")
    void shouldConsumeDecrementsOnHandAndReserved() throws Exception {
        String wh = token("WH", 8);
        String tech = token("TECH", 9);
        long partId = part(9, "899.00");
        stock(9, partId, "10.00", "0.00");
        long orderId = orderAt(9, 40);

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "2.00", "req-pl-000071")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(),
                        consumeBody(partId, "2.00", "req-pl-000072")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.consumed[0].qtyOnHand").value("8.00"))
                .andExpect(jsonPath("$.data.consumed[0].qtyReserved").value("0.00"))
                .andExpect(jsonPath("$.data.allReservedSettled").value(true));

        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("8.00");
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("0.00");
        assertThat(txnCount(orderId, 4)).isEqualTo(1);
        assertThat(usage(orderId, partId, "consumed_qty")).isEqualByComparingTo("2.00");
    }

    @Test
    @DisplayName("未预留不能消耗 -> 200 + 4103，0 条 CONSUME 流水")
    void shouldRejectConsumeWithoutReservation() throws Exception {
        String tech = token("TECH", 10);
        long partId = part(10, "299.00");
        stock(10, partId, "10.00", "2.00");
        long orderId = orderAt(10, 40);

        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(),
                        consumeBody(partId, "2.00", "req-pl-000081")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));

        assertThat(txnCount(orderId, 4)).isZero();
        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("10.00");
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("2.00");
    }

    @Test
    @DisplayName("库存不足 -> 200 + 4201；part_usage 的累加随事务回滚")
    void shouldRejectConsumeWithInsufficientOnHand() throws Exception {
        String wh = token("WH", 11);
        String tech = token("TECH", 12);
        long partId = part(11, "899.00");
        stock(11, partId, "10.00", "0.00");
        long orderId = orderAt(11, 40);

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                        reserveBody(partId, "2.00", "req-pl-000091")))
                .andExpect(jsonPath("$.code").value(0));
        // ck_ps_balance 要求 reserved <= on_hand：把两者一起压到 1（累计预留仍是 2，足以走到 4201 分支）
        jdbc.update("UPDATE part_stock SET qty_on_hand = 1.00, qty_reserved = 1.00 WHERE part_id = ?", partId);

        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(),
                        consumeBody(partId, "2.00", "req-pl-000092")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4201));

        assertThat(txnCount(orderId, 4)).isZero();
        assertThat(usage(orderId, partId, "consumed_qty")).isEqualByComparingTo("0.00");
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("1.00");
    }

    @Test
    @DisplayName("消耗幂等：同 requestId 重放 -> replayed=true，仍只 1 条 CONSUME 流水")
    void shouldBeIdempotentByBizKeyOnConsume() throws Exception {
        String wh = token("WH", 13);
        String tech = token("TECH", 14);
        long partId = part(12, "899.00");
        stock(12, partId, "10.00", "0.00");
        long orderId = orderAt(12, 40);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "2.00", "req-pl-000101"))).andExpect(jsonPath("$.code").value(0));
        String body = consumeBody(partId, "2.00", "req-pl-000102");

        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(), body))
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(), body))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.consumed[0].replayed").value(true));

        assertThat(txnCount(orderId, 4)).isEqualTo(1);
        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("8.00");
    }

    // ------------------------------------------------------------------ RETURN

    @Test
    @DisplayName("退回：on_hand 增加、reserved 不变、写 RETURN(5) + reason_code，part_usage.returned 累加")
    void shouldReturnConsumedPartIncrementingOnHand() throws Exception {
        String wh = token("WH", 15);
        String tech = token("TECH", 16);
        long partId = part(13, "129.00");
        stock(13, partId, "10.00", "0.00");
        long orderId = orderAt(13, 40);

        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "2.00", "req-pl-000111"))).andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(),
                consumeBody(partId, "2.00", "req-pl-000112"))).andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders/" + orderId + "/parts/returns", wh, newIdemKey(),
                        returnBody(partId, "1.00", 1, null, "req-pl-000113")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.returned[0].qtyOnHand").value("9.00"))
                .andExpect(jsonPath("$.data.returned[0].qtyReserved").value("0.00"))
                .andExpect(jsonPath("$.data.partUsage[0].returnedQty").value("1.00"));

        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("9.00");
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("0.00");
        assertThat(txnCount(orderId, 5)).isEqualTo(1);
        Integer reason = jdbc.queryForObject(
                "SELECT reason_code FROM part_stock_txn WHERE order_id = ? AND txn_type = 5", Integer.class,
                orderId);
        assertThat(reason).isEqualTo(1);
        assertThat(usage(orderId, partId, "returned_qty")).isEqualByComparingTo("1.00");
    }

    @Test
    @DisplayName("超退 -> 200 + 4103，0 条 RETURN 流水、库存不变")
    void shouldRejectReturnOverConsumed() throws Exception {
        String wh = token("WH", 17);
        String tech = token("TECH", 18);
        long partId = part(14, "129.00");
        stock(14, partId, "10.00", "0.00");
        long orderId = orderAt(14, 40);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "2.00", "req-pl-000121"))).andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + orderId + "/parts/consumptions", tech, newIdemKey(),
                consumeBody(partId, "2.00", "req-pl-000122"))).andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders/" + orderId + "/parts/returns", wh, newIdemKey(),
                        returnBody(partId, "3.00", 1, null, "req-pl-000123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));

        assertThat(txnCount(orderId, 5)).isZero();
        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("8.00");
    }

    @Test
    @DisplayName("退回参数：缺 reasonCode -> 400；reasonCode=4 缺 reasonNote -> 400；reasonCode=9 -> 400")
    void shouldRequireReasonCodeOnReturn() throws Exception {
        String wh = token("WH", 19);
        long partId = part(15, "129.00");
        stock(15, partId, "10.00", "0.00");
        long orderId = orderAt(15, 50);

        mvc.perform(postJson("/orders/" + orderId + "/parts/returns", wh, newIdemKey(),
                        items(partId, "1.00") + ",\"requestId\":\"req-pl-000131\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(postJson("/orders/" + orderId + "/parts/returns", wh, newIdemKey(),
                        returnBody(partId, "1.00", 4, null, "req-pl-000132")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(postJson("/orders/" + orderId + "/parts/returns", wh, newIdemKey(),
                        returnBody(partId, "1.00", 9, "x", "req-pl-000133")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
    }

    // ------------------------------------------------------------------ RELEASE

    @Test
    @DisplayName("释放：只减 qty_reserved、on_hand 不变；写 RELEASE(3) + reason_code；outstanding 递减")
    void shouldReleaseReservationDecreasingReservedOnly() throws Exception {
        String wh = token("WH", 20);
        long partId = part(16, "899.00");
        stock(16, partId, "10.00", "0.00");
        long orderId = orderAt(16, 40);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "3.00", "req-pl-000141"))).andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "2.00", 1, null, "req-pl-000142")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.released[0].qtyReserved").value("1.00"))
                .andExpect(jsonPath("$.data.released[0].qtyOnHand").value("10.00"))
                .andExpect(jsonPath("$.data.outstanding[0].outstanding").value("1.00"));

        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("10.00");
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("1.00");
        assertThat(txnCount(orderId, 3)).isEqualTo(1);
        // part_usage 不计释放（V9-3）
        assertThat(usage(orderId, partId, "reserved_qty")).isEqualByComparingTo("3.00");
    }

    @Test
    @DisplayName("超释放（超过本单未结预留）-> 200 + 4201，0 条 RELEASE 流水")
    void shouldRejectReleaseOverReserved() throws Exception {
        String wh = token("WH", 21);
        long partId = part(17, "899.00");
        stock(17, partId, "10.00", "0.00");
        long orderId = orderAt(17, 40);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "3.00", "req-pl-000151"))).andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "4.00", 1, null, "req-pl-000152")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4201));

        assertThat(txnCount(orderId, 3)).isZero();
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("3.00");
    }

    @Test
    @DisplayName("释放状态前置：S10 -> 4101；S70 -> 4102；S80 允许（终态例外由契约 §12 明确）")
    void shouldEnforceReleaseStatusRulesIncludingS80() throws Exception {
        String wh = token("WH", 22);
        long partId = part(18, "899.00");
        stock(18, partId, "10.00", "0.00");
        long early = orderAt(18, 10);
        long delivered = orderAt(19, 70);

        mvc.perform(postJson("/orders/" + early + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "1.00", 1, null, "req-pl-000161")))
                .andExpect(jsonPath("$.code").value(4101));
        mvc.perform(postJson("/orders/" + delivered + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "1.00", 1, null, "req-pl-000162")))
                .andExpect(jsonPath("$.code").value(4102));

        // S80：先以合法 RESERVE 夹具造 1 条未结预留，再释放
        long cancelled = orderAt(20, 80);
        jdbc.update("UPDATE part_stock SET qty_reserved = 1.00 WHERE part_id = ?", partId);
        jdbc.update("""
                INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                    before_on_hand, after_on_hand, before_reserved, after_reserved, biz_key,
                    operator, operated_at, created_by, updated_by)
                VALUES (?, ?, ?, 2, 1.00, 10.00, 10.00, 0.00, 1.00, ?, 'it', NOW(3), 'it', 'it')
                """, partId, BRANCH_MAIN, cancelled, cancelled + ":" + partId + ":2:req-pl-seed01");
        mvc.perform(postJson("/orders/" + cancelled + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "1.00", 2, null, "req-pl-000163")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.outstanding").isEmpty());
        assertThat(stock(partId, "qty_on_hand")).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("释放 reasonCode 省略按 4 且需 reasonNote；越界 9 -> 400")
    void shouldApplyReleaseReasonDefaultsAndBounds() throws Exception {
        String wh = token("WH", 23);
        long partId = part(19, "899.00");
        stock(19, partId, "10.00", "0.00");
        long orderId = orderAt(21, 30);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "1.00", "req-pl-000171"))).andExpect(jsonPath("$.code").value(0));

        // 省略 reasonCode 但缺 reasonNote -> 400（默认 4 仍要求说明）
        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "1.00", null, null, "req-pl-000172")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        // 越界
        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "1.00", 9, "x", "req-pl-000173")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        // 省略 reasonCode + 有说明 -> 200，落 reason_code=4
        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(),
                        releaseBody(partId, "1.00", null, "客户取消备件", "req-pl-000174")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));
        Integer reason = jdbc.queryForObject(
                "SELECT reason_code FROM part_stock_txn WHERE order_id = ? AND txn_type = 3", Integer.class,
                orderId);
        assertThat(reason).isEqualTo(4);
    }

    @Test
    @DisplayName("释放幂等：同 requestId 重放 -> replayed=true，仍只 1 条 RELEASE 流水")
    void shouldBeIdempotentByBizKeyOnRelease() throws Exception {
        String wh = token("WH", 24);
        long partId = part(20, "899.00");
        stock(20, partId, "10.00", "0.00");
        long orderId = orderAt(22, 40);
        mvc.perform(postJson("/orders/" + orderId + "/parts/reservations", wh, newIdemKey(),
                reserveBody(partId, "2.00", "req-pl-000181"))).andExpect(jsonPath("$.code").value(0));
        String body = releaseBody(partId, "1.00", 1, null, "req-pl-000182");

        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(), body))
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + orderId + "/parts/releases", wh, newIdemKey(), body))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.released[0].replayed").value(true));

        assertThat(txnCount(orderId, 3)).isEqualTo(1);
        assertThat(stock(partId, "qty_reserved")).isEqualByComparingTo("1.00");
    }
}
