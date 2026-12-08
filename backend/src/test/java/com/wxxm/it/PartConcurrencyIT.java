package com.wxxm.it;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 配件台账的**真并发**验收（`T-P204`/`T-P210`；契约矩阵 `M-CC-04`/`M-CC-05`/`M-PRT-14`）。
 *
 * <p>**为什么不用 `@Transactional`**：要验证的是两个**独立事务**在条件 UPDATE 上的收敛；
 * 测试自带事务会把两个线程的请求并进同一个未提交事务，测出来的"通过"是假绿。
 * 因此类级 `NOT_SUPPORTED`，`@AfterEach` 按固定 id 清理**已提交**夹具。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>两线程抢同一可用量：恰一方成功，另一方 `4201`（不是 500）；</li>
 *   <li>两线程释放同一未结预留：恰一方成功；`qty_reserved` 不为负；</li>
 *   <li>两线程消耗同一预留：恰一方成功；`qty_on_hand` 不为负，成功方只写 1 条 `CONSUME` 流水。</li>
 * </ol>
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PartConcurrencyIT extends AbstractOrderItSupport {

    private static final long USER_ID = 9_460_001L;
    private static final String USERNAME = "it_pc_wh";
    private static final long TECH_ID = 9_460_002L;
    private static final String TECH_NAME = "it_pc_tech";
    private static final long CS_ID = 9_460_003L;
    private static final long CUSTOMER_ID = 9_460_101L;
    private static final long DEVICE_ID = 9_460_201L;
    private static final long ORDER_ID = 9_460_301L;
    private static final long PART_ID = 9_460_401L;
    private static final long STOCK_ID = 9_460_501L;

    private final List<String> idemKeys = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (String key : idemKeys) {
            jdbc.update("DELETE FROM idempotency_record WHERE idem_key = ?", key);
        }
        idemKeys.clear();
        jdbc.update("DELETE FROM part_stock_txn WHERE order_id = ?", ORDER_ID);
        jdbc.update("DELETE FROM part_usage WHERE order_id = ?", ORDER_ID);
        jdbc.update("DELETE FROM part_stock WHERE part_id = ?", PART_ID);
        jdbc.update("DELETE FROM part WHERE id = ?", PART_ID);
        jdbc.update("DELETE FROM order_status_log WHERE order_id = ?", ORDER_ID);
        jdbc.update("DELETE FROM repair_order WHERE id = ?", ORDER_ID);
        jdbc.update("DELETE FROM device WHERE id = ?", DEVICE_ID);
        jdbc.update("DELETE FROM customer WHERE id = ?", CUSTOMER_ID);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id IN (?, ?, ?)", USER_ID, TECH_ID, CS_ID);
        jdbc.update("DELETE FROM sys_user WHERE id IN (?, ?, ?)", USER_ID, TECH_ID, CS_ID);
    }

    private record Outcome(int httpStatus, int code) {
    }

    private String prepare(int status, String onHand, String reserved) throws Exception {
        createUser(USER_ID, USERNAME, BRANCH_MAIN, "WH");
        createUser(TECH_ID, TECH_NAME, BRANCH_MAIN, "TECH");
        createCustomer(CUSTOMER_ID, "IT 并发配件客户", "13960000001");
        createDevice(DEVICE_ID, CUSTOMER_ID, "SN-IT-PC-1", LocalDate.now().minusMonths(2), 12, "JD");
        jdbc.update("""
                INSERT INTO part (id, code, name, unit, ref_price, status, deleted_at, created_by, updated_by)
                VALUES (?, 'IT-PC-1', 'IT 并发配件', '件', 100.00, 1, NULL, 'it', 'it')
                """, PART_ID);
        jdbc.update("""
                INSERT INTO part_stock (id, part_id, branch_id, qty_on_hand, qty_reserved, version,
                                        created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, 0, 'it', 'it')
                """, STOCK_ID, PART_ID, BRANCH_MAIN, new BigDecimal(onHand), new BigDecimal(reserved));
        createOrder(ORDER_ID, CUSTOMER_ID, DEVICE_ID, BRANCH_MAIN, status, 0, 2, status >= 40 ? 3 : 0);
        // 预留/消耗类用例需要 part_usage 累计行（直接夹具，等价于此前一次合法 RESERVE 的结果）
        jdbc.update("""
                INSERT INTO part_usage (order_id, part_id, branch_id, reserved_qty, consumed_qty, returned_qty,
                                        unit_price_snapshot, created_by, updated_by)
                VALUES (?, ?, ?, ?, 0.00, 0.00, 100.00, 'it', 'it')
                """, ORDER_ID, PART_ID, BRANCH_MAIN, new BigDecimal(reserved));
        return login(USERNAME);
    }

    private Callable<Outcome> task(String token, String path, String idemKey, String body,
                                   CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            MvcResult result = mvc.perform(postJson(path, token, idemKey, body)).andReturn();
            int http = result.getResponse().getStatus();
            String content = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            int code = 0;
            if (content != null && !content.isBlank()) {
                Integer parsed = com.jayway.jsonpath.JsonPath.read(content, "$.code");
                code = parsed == null ? -1 : parsed;
            }
            return new Outcome(http, code);
        };
    }

    private List<Outcome> race(String token, String path, List<String> bodies) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (String body : bodies) {
                String key = newIdemKey();
                idemKeys.add(key);
                futures.add(pool.submit(task(token, path, key, body, ready, go)));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("两个线程都就绪").isTrue();
            go.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static long countSuccess(List<Outcome> outcomes) {
        return outcomes.stream().filter(outcome -> outcome.code() == 0).count();
    }

    private BigDecimal stock(String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM part_stock WHERE part_id = ?", BigDecimal.class, PART_ID);
    }

    private long txnCount(int type) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM part_stock_txn WHERE order_id = ? AND txn_type = ?", Long.class,
                ORDER_ID, type);
        return value == null ? 0 : value;
    }

    @Test
    void cancellingWhileReservingLeavesNoOutstandingReservation() throws Exception {
        String warehouse = prepare(30, "1.00", "0.00");
        createUser(CS_ID, "it_pc_cs", BRANCH_MAIN, "CS");
        String intake = login("it_pc_cs");
        String reserve = """
                {"items":[{"partId":%d,"qty":"1.00"}],"requestId":"req-pc-race-reserve"}
                """.formatted(PART_ID);
        String cancel = """
                {"action":"REFUSE_REPAIR","expectedVersion":0,"requestId":"req-pc-race-cancel",
                 "payload":{"reason":"客户终止维修","cancelReasonCode":1}}
                """;
        String reserveKey = newIdemKey();
        String cancelKey = newIdemKey();
        idemKeys.addAll(List.of(reserveKey, cancelKey));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        String orderPath = "/orders/" + ORDER_ID;
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Outcome> reservation = pool.submit(task(warehouse, orderPath + "/parts/reservations",
                    reserveKey, reserve, ready, go));
            Future<Outcome> cancellation = pool.submit(task(intake, orderPath + "/actions",
                    cancelKey, cancel, ready, go));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(cancellation.get(30, TimeUnit.SECONDS).code()).isZero();
            assertThat(reservation.get(30, TimeUnit.SECONDS).httpStatus()).isEqualTo(200);
            assertThat(statusOf(ORDER_ID)).isEqualTo(80);
            assertThat(stock("qty_reserved")).isEqualByComparingTo("0.00");
            assertThat(txnCount(2)).isEqualTo(txnCount(3));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("并发预留抢 1 件可用量 -> 恰一方成功，另一方 4201；只 1 条 RESERVE 流水")
    void shouldAllowOnlyOneConcurrentReserve() throws Exception {
        String token = prepare(30, "1.00", "0.00");
        String path = "/orders/" + ORDER_ID + "/parts/reservations";
        List<Outcome> outcomes = race(token, path, List.of(
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"1.00\"}],\"requestId\":\"req-pc-000001\"}",
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"1.00\"}],\"requestId\":\"req-pc-000002\"}"
        ));

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.httpStatus()).isEqualTo(200);
        assertThat(loser.code()).isEqualTo(4201);
        assertThat(stock("qty_reserved")).isEqualByComparingTo("1.00");
        assertThat(txnCount(2)).isEqualTo(1);
    }

    @Test
    @DisplayName("并发释放同一未结预留 -> 恰一方成功，另一方 4201；qty_reserved 不为负")
    void shouldAllowOnlyOneConcurrentRelease() throws Exception {
        String token = prepare(40, "10.00", "1.00");
        jdbc.update("""
                INSERT INTO part_stock_txn (part_id, branch_id, order_id, txn_type, qty, before_on_hand,
                    after_on_hand, before_reserved, after_reserved, biz_key, operator, operated_at,
                    created_by, updated_by)
                VALUES (?, ?, ?, 2, 1.00, 10.00, 10.00, 0.00, 1.00, ?, 'it', NOW(3), 'it', 'it')
                """, PART_ID, BRANCH_MAIN, ORDER_ID, ORDER_ID + ":" + PART_ID + ":2:req-pc-seed01");
        String path = "/orders/" + ORDER_ID + "/parts/releases";
        List<Outcome> outcomes = race(token, path, List.of(
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"1.00\"}],\"reasonCode\":1,\"requestId\":\"req-pc-000011\"}",
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"1.00\"}],\"reasonCode\":1,\"requestId\":\"req-pc-000012\"}"
        ));

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.httpStatus()).isEqualTo(200);
        assertThat(loser.code()).isEqualTo(4201);
        assertThat(stock("qty_reserved")).isEqualByComparingTo("0.00");
        assertThat(stock("qty_on_hand")).isEqualByComparingTo("10.00");
        assertThat(txnCount(3)).isEqualTo(1);
    }

    @Test
    @DisplayName("并发消耗同一预留 -> 恰一方成功；qty_on_hand 不为负，成功方只 1 条 CONSUME 流水")
    void shouldAllowOnlyOneConcurrentConsume() throws Exception {
        String wh = prepare(40, "10.00", "10.00");
        String path = "/orders/" + ORDER_ID + "/parts/consumptions";
        // 两线程各消耗 6，合计 12 > 10：必须只成功一方
        String tech = login(TECH_NAME);
        List<Outcome> outcomes = race(tech, path, List.of(
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"6.00\"}],\"requestId\":\"req-pc-000021\"}",
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"6.00\"}],\"requestId\":\"req-pc-000022\"}"
        ));

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.httpStatus()).isEqualTo(200);
        assertThat(loser.code()).isIn(4201, 4103);
        assertThat(stock("qty_on_hand")).isEqualByComparingTo("4.00");
        assertThat(stock("qty_reserved")).isEqualByComparingTo("4.00");
        assertThat(txnCount(4)).isEqualTo(1);
        BigDecimal consumed = jdbc.queryForObject(
                "SELECT consumed_qty FROM part_usage WHERE order_id = ? AND part_id = ?", BigDecimal.class,
                ORDER_ID, PART_ID);
        assertThat(consumed).isEqualByComparingTo("6.00");
        assertThat(wh).isNotBlank();
    }

    @Test
    @DisplayName("并发退回（各自 1 件，累计消耗 2）-> 两方都成功；不因快照读重试误报 409")
    void shouldAllowConcurrentReturnsWithinConsumed() throws Exception {
        String wh = prepare(50, "10.00", "0.00");
        jdbc.update("UPDATE part_usage SET consumed_qty = 2.00 WHERE order_id = ? AND part_id = ?",
                ORDER_ID, PART_ID);
        String path = "/orders/" + ORDER_ID + "/parts/returns";
        List<Outcome> outcomes = race(wh, path, List.of(
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"1.00\"}],\"reasonCode\":1,"
                        + "\"requestId\":\"req-pc-000031\"}",
                "{\"items\":[{\"partId\":" + PART_ID + ",\"qty\":\"1.00\"}],\"reasonCode\":1,"
                        + "\"requestId\":\"req-pc-000032\"}"
        ));

        assertThat(countSuccess(outcomes)).as("两方都应成功：%s", outcomes).isEqualTo(2);
        assertThat(stock("qty_on_hand")).isEqualByComparingTo("12.00");
        assertThat(stock("qty_reserved")).isEqualByComparingTo("0.00");
        assertThat(txnCount(5)).isEqualTo(2);
        BigDecimal returned = jdbc.queryForObject(
                "SELECT returned_qty FROM part_usage WHERE order_id = ? AND part_id = ?", BigDecimal.class,
                ORDER_ID, PART_ID);
        assertThat(returned).isEqualByComparingTo("2.00");
    }
}
