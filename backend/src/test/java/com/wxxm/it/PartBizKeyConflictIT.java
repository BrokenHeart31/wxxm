package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * `uk_pst_biz_key` 冲突的**接口级**语义（审计 `A-07` 的 HTTP 侧；契约 `api-spec §3.2`）。
 *
 * <p>修复前：客户端复用同一个 `requestId` 对同一单同一件做第二次释放时，MySQL `1062` 一路冒到
 * 兜底处理器变成 **HTTP 500**——库内没有脏数据（事务回滚），但客户端把"该换 requestId"
 * 误读成"服务端炸了"，还会触发无谓重试。
 *
 * <p>修复后按契约三分：同键同参 → 幂等跳过（服务层直接成功）；同键异参 → `422` + `4202` +
 * `BIZ_KEY_CONFLICT`（不可重试）；并发撞键 → `409` + `4202`（可重试）。本类验证最常被触发的第二类，
 * 并用"正常请求仍是 200 且只释放一次"作为回归护栏。
 *
 * <p>细分分支（同参跳过、并发撞键）在 `unit/ReservationReleaserTest` 用桩精确验证，
 * 因为它们在真实数据流里要求"既有同键流水 + 台账仍未结清"，靠集成夹具只能造出假绿。
 */
class PartBizKeyConflictIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_470_000L;
    private static final long BASE_PART = 9_471_000L;
    private static final long BASE_CUSTOMER = 9_472_200L;
    private static final long BASE_DEVICE = 9_472_300L;
    private static final long BASE_ORDER = 9_472_400L;

    @org.springframework.beans.factory.annotation.Autowired
    private javax.sql.DataSource dataSource;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.transaction.PlatformTransactionManager txManager;

    @org.springframework.beans.factory.annotation.Autowired
    private com.wxxm.service.order.ReservationReleaser reservationReleaser;

    /** 已预留 2.00 的 `S30` 单 + 独立配件（不碰种子 `part 1~3` 与它们的库存行）。 */
    private record Reserved(long orderId, long partId) {
    }

    private Reserved reservedOrder(long seq) {
        long partId = BASE_PART + seq;
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;

        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, created_by, updated_by)
                VALUES (?, ?, ?, '件', 0.00, 1, 'it', 'it')
                """, partId, "IT-PBC-" + seq, "IT 冲突配件" + seq);
        jdbc.update("""
                INSERT INTO part_stock (part_id, branch_id, qty_on_hand, qty_reserved, version,
                                        created_by, updated_by)
                VALUES (?, 1, 10.00, 2.00, 0, 'it', 'it')
                """, partId);
        createCustomer(customerId, "IT 冲突客户" + seq, String.format("1394%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-PBC-" + seq, null, 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, 30, 0, 1, 0);
        // 预留 2.00（txn_type=2）；biz_key 与释放路径的键空间不同，不会互相干扰
        jdbc.update("""
                INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                                            biz_key, operator, operated_at, created_by, created_at,
                                            updated_by, updated_at)
                VALUES (?, 1, ?, 2, 2.00, 10.00, 10.00, 0.00, 2.00, ?, 'it', NOW(3), 'it', NOW(3),
                        'it', NOW(3))
                """, partId, orderId, orderId + ":" + partId + ":2:it-seed-" + seq);
        return new Reserved(orderId, partId);
    }

    private String tokenOf(long seq, String role) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_pbc_" + role.toLowerCase(java.util.Locale.ROOT) + "_" + seq;
        createUser(userId, username, BRANCH_MAIN, role);
        return login(username);
    }

    private int countOf(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    @Test
    @DisplayName("同 requestId 异参释放 -> 422 + 4202 + BIZ_KEY_CONFLICT（不再 500），库存与流水均不变")
    void shouldMapBizKeyConflictTo422() throws Exception {
        Reserved f = reservedOrder(1);
        String cs = tokenOf(1, "CS");
        String requestId = "req-pbc-000001";
        // 预先占用同一业务键，但数量（0.50）、原因（1）与本次释放意图不一致；
        // 同时把预留调到 1.50，使台账未结 = 1.50（与既有 row 的 0.50 必然不同）
        jdbc.update("""
                INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                                            before_on_hand, after_on_hand, before_reserved, after_reserved,
                                            reason_code, biz_key, operator, operated_at, created_by,
                                            created_at, updated_by, updated_at)
                VALUES (?, 1, ?, 3, 0.50, 10.00, 10.00, 2.00, 1.50, 1, ?, 'it', NOW(3), 'it', NOW(3),
                        'it', NOW(3))
                """, f.partId(), f.orderId(), f.orderId() + ":" + f.partId() + ":3:" + requestId);
        jdbc.update("UPDATE part_stock SET qty_reserved = 1.50 WHERE part_id = ? AND branch_id = 1",
                f.partId());
        int version = versionOf(f.orderId());
        int txnsBefore = countOf("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ?", f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", cs, newIdemKey(),
                        """
                        {"action":"REFUSE_REPAIR","expectedVersion":%d,
                         "payload":{"reason":"客户放弃维修","cancelReasonCode":1},
                         "requestId":"%s"}
                        """.formatted(version, requestId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("BIZ_KEY_CONFLICT"));

        // 整单未推进、未写流水、未多写台账、预留未被二次扣减
        assertThat(statusOf(f.orderId())).isEqualTo(30);
        assertThat(countLogs(f.orderId())).isZero();
        assertThat(countOf("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ?", f.orderId()))
                .isEqualTo(txnsBefore);
        assertThat(jdbc.queryForObject(
                "SELECT qty_reserved FROM part_stock WHERE part_id = ? AND branch_id = 1",
                java.math.BigDecimal.class, f.partId())).isEqualByComparingTo("1.50");
    }

    @Test
    @DisplayName("回归：全新 requestId 的正常释放仍 200，预留清零且恰好 1 条 RELEASE 流水")
    void shouldReleaseNormallyWhenBizKeyIsFresh() throws Exception {
        Reserved f = reservedOrder(2);
        String cs = tokenOf(2, "CS");
        int version = versionOf(f.orderId());

        mvc.perform(postJson("/orders/" + f.orderId() + "/actions", cs, newIdemKey(),
                        """
                        {"action":"REFUSE_REPAIR","expectedVersion":%d,
                         "payload":{"reason":"客户放弃维修","cancelReasonCode":1},
                         "requestId":"req-pbc-000002"}
                        """.formatted(version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(80));

        assertThat(statusOf(f.orderId())).isEqualTo(80);
        assertThat(countOf("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ? AND txn_type = 3",
                f.orderId())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT qty_reserved FROM part_stock WHERE part_id = ? AND branch_id = 1",
                java.math.BigDecimal.class, f.partId())).isEqualByComparingTo("0.00");
        // 释放不碰在手量
        assertThat(jdbc.queryForObject(
                "SELECT qty_on_hand FROM part_stock WHERE part_id = ? AND branch_id = 1",
                java.math.BigDecimal.class, f.partId())).isEqualByComparingTo("10.00");
    }

    /**
     * **真实 `1062` 路径**（审计 `A-07` 的核心验收；QA `P1-1`/`P2-1` 指出的缺口）。
     *
     * <p>为什么普通夹具造不出来：`releaseAll` 会先做一次快照读预检，只要冲突行在事务开始前已提交，
     * 预检就命中，走不到 `INSERT`。要真正撞唯一键，必须让冲突行在**本事务取过快照之后**才由另一连接提交
     * ——这样预检看不见它、`INSERT` 却会撞上，才落到 `catch (DataIntegrityViolationException)`。
     *
     * <p>本用例因此关掉测试托管事务（`NOT_SUPPORTED`），用 `TransactionTemplate` 手工开一个真事务，
     * 并另开一条 autocommit 连接插入同键同参行。断言两点：
     * ① 抛出的是 `ConcurrentInsertConflictException`（→ `409` + `4202`，**可重试**），不是 500，也不是 422；
     * ② 事务整体回滚，`qty_reserved` 没有被扣第二次。
     */
    @Test
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    @DisplayName("真实 1062：并发同键同参 -> 409 + CONCURRENT_INSERT_CONFLICT，预留只扣一次")
    void shouldSurfaceRealUniqueKeyConflictAs409() throws Exception {
        Reserved f = reservedOrder(4);
        String requestId = "req-pbc-000004";
        String bizKey = f.orderId() + ":" + f.partId() + ":3:" + requestId;
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(txManager);

        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                // ① 先在事务内做一次一致读，建立 REPEATABLE READ 快照
                jdbc.queryForObject("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ?", Integer.class,
                        f.orderId());
                // ② 另一条 autocommit 连接插入同键同参行并提交（此刻本事务快照里没有它）
                insertCommittedRelease(f, bizKey, requestId);
                // ③ 本事务继续：预检看不见 → 扣预留 → INSERT 撞 1062 → FOR UPDATE 回读 → 409
                reservationReleaser.releaseAll(f.orderId(), 1L, 1, requestId);
            })).isInstanceOf(com.wxxm.common.exception.ConcurrentInsertConflictException.class)
                    .hasMessageContaining("并发");

            // 服务事务已回滚：预留仍是 2.00（没有被扣第二次）
            assertThat(jdbc.queryForObject(
                    "SELECT qty_reserved FROM part_stock WHERE part_id = ? AND branch_id = 1",
                    java.math.BigDecimal.class, f.partId())).isEqualByComparingTo("2.00");
            // 台账：1 条 RESERVE + 1 条外部 RELEASE，没有第三条
            assertThat(countOf("SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ?", f.orderId()))
                    .isEqualTo(2);
        } finally {
            cleanupCommitted(f, bizKey);
        }
    }

    /** 用独立 autocommit 连接写入一条**已提交**的 RELEASE 流水（qty=2.00、reason=1，与本次释放同参）。 */
    private void insertCommittedRelease(Reserved f, String bizKey, String requestId) {
        try (java.sql.Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(true);
            try (java.sql.PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty,
                                                before_on_hand, after_on_hand, before_reserved, after_reserved,
                                                reason_code, biz_key, operator, operated_at, created_by,
                                                created_at, updated_by, updated_at)
                    VALUES (?, 1, ?, 3, 2.00, 10.00, 10.00, 2.00, 0.00, 1, ?, 'it', NOW(3), 'it', NOW(3),
                            'it', NOW(3))
                    """)) {
                ps.setLong(1, f.partId());
                ps.setLong(2, f.orderId());
                ps.setString(3, bizKey);
                ps.executeUpdate();
            }
        } catch (java.sql.SQLException ex) {
            throw new IllegalStateException("夹具写入失败：" + requestId, ex);
        }
    }

    /** 清理本用例**已提交**的夹具（`NOT_SUPPORTED` 下不会自动回滚；库存表无删除触发器，可按 id 精确删）。 */
    private void cleanupCommitted(Reserved f, String bizKey) {
        long seq = f.orderId() - BASE_ORDER;
        jdbc.update("DELETE FROM part_stock_txn WHERE biz_key = ?", bizKey);
        jdbc.update("DELETE FROM part_stock_txn WHERE order_id = ?", f.orderId());
        jdbc.update("DELETE FROM order_status_log WHERE order_id = ?", f.orderId());
        // 只清本单的幂等记录，避免按 scope 全表删（并行执行时会误删别的用例）
        jdbc.update("DELETE FROM idempotency_record WHERE scope = 'order:action' AND resource_id = ?",
                f.orderId());
        jdbc.update("DELETE FROM repair_order WHERE id = ?", f.orderId());
        jdbc.update("DELETE FROM part_stock WHERE part_id = ?", f.partId());
        jdbc.update("DELETE FROM part WHERE id = ?", f.partId());
        jdbc.update("DELETE FROM device WHERE id = ?", BASE_DEVICE + seq);
        jdbc.update("DELETE FROM customer WHERE id = ?", BASE_CUSTOMER + seq);
    }
}
