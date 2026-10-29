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

}
