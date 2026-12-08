package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.service.quote.QuoteSnapshotHasher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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
 * P2 并发门禁（`T-P215` 第二组：同版本双回退 / 同报价双确认 / 同键并发；第四组库存超卖见 `PartConcurrencyIT`）。
 *
 * <p>**为什么必须真并发**：这三条都不是"业务规则"问题，而是**两个独立事务在同一行上的收敛**问题。
 * 用 `@Transactional` 的测试会把两个请求并进同一个未提交事务，条件 UPDATE 变成串行，
 * 测出来的"通过"是假绿 —— 所以本类 `NOT_SUPPORTED`，`@AfterEach` 清理**已提交**夹具。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>两线程用**同一个 `expectedVersion`** 回退 → 恰一方成功，另一方 `409` + `4106`（不是 500、不是双成功）；</li>
 *   <li>两线程用**同一版本 + 同一快照哈希**确认报价 → 恰一方成功，另一方 `4105`/`409`（不会确认两次）；</li>
 *   <li>两线程用**同一 `Idempotency-Key` + 同一 body** 建单 → 两方都返回**同一个** `orderId`，库里只有 1 单。</li>
 * </ol>
 *
 * <p>第 3 条的语义与 1/2 不同（不是"恰一方成功"）：同键同体本就该回放首次响应（`api-spec §5.4`），
 * 两方都 `code=0` 是**正确**的，判据是"资源只有一个、且两边拿到同一个 id"。
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class P2ConcurrencyIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_960_000L;
    private static final long BASE_CUSTOMER = 9_970_000L;
    private static final long BASE_DEVICE = 9_980_000L;
    private static final long BASE_ORDER = 9_990_000L;
    private static final long BASE_QUOTE = 9_995_000L;

    private final List<String> idemKeys = new ArrayList<>();
    private long lastOrderId;
    private long lastQuoteId;
    private long lastCustomerId;
    private long lastDeviceId;

    @AfterEach
    void cleanup() {
        for (String key : idemKeys) {
            jdbc.update("DELETE FROM idempotency_record WHERE idem_key = ?", key);
        }
        idemKeys.clear();
        if (lastQuoteId > 0) {
            // quote_version 只有 BEFORE UPDATE 触发器（无 DELETE 触发器），夹具报价可物理删除；
            // 本类刻意不建 quote_item，避免撞 trg_quote_item_bd
            jdbc.update("DELETE FROM quote_version WHERE id = ?", lastQuoteId);
        }
        if (lastOrderId > 0) {
            jdbc.update("DELETE FROM order_status_log WHERE order_id = ?", lastOrderId);
            jdbc.update("DELETE FROM repair_order WHERE id = ?", lastOrderId);
        }
        if (lastDeviceId > 0) {
            jdbc.update("DELETE FROM device WHERE id = ?", lastDeviceId);
        }
        if (lastCustomerId > 0) {
            jdbc.update("DELETE FROM customer WHERE id = ?", lastCustomerId);
        }
        // 本类是 NOT_SUPPORTED：夹具账号也必须显式清理，否则二跑会撞 sys_user 主键
        jdbc.update("DELETE FROM sys_user_role WHERE user_id BETWEEN ? AND ?",
                BASE_USER + 1, BASE_USER + 3);
        jdbc.update("DELETE FROM sys_user WHERE id BETWEEN ? AND ?", BASE_USER + 1, BASE_USER + 3);
    }

    private record Outcome(int httpStatus, int code, Long orderId) {
    }

    /** `S{status}` + 一张指定状态的报价（`quoteStatus` 参数只写订单冗余列）。 */
    private String prepare(long seq, int status, int quoteStatus, int quoteVersionStatus) throws Exception {
        long userId = BASE_USER + seq;
        String username = "it_cq_admin_" + seq;
        createUser(userId, username, BRANCH_MAIN, "ADMIN");
        long customerId = BASE_CUSTOMER + seq;
        long deviceId = BASE_DEVICE + seq;
        long orderId = BASE_ORDER + seq;
        createCustomer(customerId, "IT 并发报价客户" + seq, String.format("1397%07d", seq));
        createDevice(deviceId, customerId, "SN-IT-CQ-" + seq, null, 12, "JD");
        createOrder(orderId, customerId, deviceId, BRANCH_MAIN, status, 0, 1, quoteStatus);
        lastOrderId = orderId;
        lastCustomerId = customerId;
        lastDeviceId = deviceId;

        if (quoteVersionStatus > 0) {
            long quoteId = BASE_QUOTE + seq;
            String snapshotJson = "{\"k\":\"v\"}";
            String hash = QuoteSnapshotHasher.hashOf(snapshotJson);
            jdbc.update("""
                    INSERT INTO quote_version (id, order_id, version_no, status, amount_net, tax_amount,
                                               amount_gross, tax_rate, snapshot_json, snapshot_hash,
                                               confirmed_by, confirmed_at, sent_at, created_by, updated_by)
                    VALUES (?, ?, 1, ?, 100.00, 13.00, 113.00, 0.1300, ?, ?,
                            IF(? = 3, 'it_cs', NULL), IF(? = 3, NOW(3), NULL), IF(? = 2, NOW(3), NULL),
                            'it_cs', 'it_cs')
                    """, quoteId, orderId, quoteVersionStatus, snapshotJson, hash,
                    quoteVersionStatus, quoteVersionStatus, quoteVersionStatus);
            jdbc.update("UPDATE repair_order SET current_quote_version_id = ? WHERE id = ?", quoteId, orderId);
            lastQuoteId = quoteId;
        }
        return login(username);
    }

    private String snapshotHashOf(long quoteId) {
        return jdbc.queryForObject("SELECT snapshot_hash FROM quote_version WHERE id = ?", String.class, quoteId);
    }

    private Callable<Outcome> task(String token, String path, String body, CountDownLatch ready,
                                   CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            String key = newIdemKey();
            synchronized (idemKeys) {
                idemKeys.add(key);
            }
            MvcResult result = mvc.perform(postJson(path, token, key, body)).andReturn();
            return outcome(result);
        };
    }

    private static Outcome outcome(MvcResult result) throws Exception {
        int http = result.getResponse().getStatus();
        String content = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int code = 0;
        Long orderId = null;
        if (content != null && !content.isBlank()) {
            Integer parsed = JsonPath.read(content, "$.code");
            code = parsed == null ? -1 : parsed;
            try {
                Number value = JsonPath.read(content, "$.data.orderId");
                orderId = value == null ? null : value.longValue();
            } catch (RuntimeException ignored) {
                // "失败/回放"响应不一定带 orderId（建单响应带）
            }
        }
        return new Outcome(http, code, orderId);
    }

    private List<Outcome> race(List<Callable<Outcome>> tasks, CountDownLatch ready, CountDownLatch go)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (Callable<Outcome> task : tasks) {
                futures.add(pool.submit(task));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("所有线程就绪").isTrue();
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

    @Test
    @DisplayName("同 expectedVersion 双回退 -> 恰一方成功，另一方 409/4106；报价只被作废一次")
    void shouldAllowOnlyOneConcurrentRollback() throws Exception {
        String token = prepare(1, 40, 3, 3);
        int version = versionOf(lastOrderId);
        String body = """
                {"action":"ROLLBACK_STEP","expectedVersion":%d,
                 "payload":{"reason":"并发回退测试"},"requestId":"req-cq-rb"}
                """.formatted(version);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Outcome> outcomes = race(List.of(
                task(token, "/orders/" + lastOrderId + "/actions", body, ready, go),
                task(token, "/orders/" + lastOrderId + "/actions", body, ready, go)), ready, go);

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.httpStatus()).as("版本冲突是 409，不是 500").isEqualTo(409);
        assertThat(loser.code()).isEqualTo(4106);
        assertThat(statusOf(lastOrderId)).isEqualTo(30);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, lastQuoteId))
                .isEqualTo(5);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM order_status_log WHERE order_id = ? AND action = 'ROLLBACK_STEP'",
                Long.class, lastOrderId)).as("只写 1 条回退流水").isEqualTo(1);
    }

    @Test
    @DisplayName("同报价双确认：报价确认一次，落后请求按当前阶段或版本拒绝")
    void shouldAllowOnlyOneConcurrentQuoteConfirm() throws Exception {
        String token = prepare(2, 30, 2, 2);
        int version = versionOf(lastOrderId);
        String hash = snapshotHashOf(lastQuoteId);
        String body = """
                {"action":"CONFIRM_QUOTE","expectedVersion":%d,
                 "payload":{"quoteVersionId":%d,"snapshotHash":"%s"},"requestId":"req-cq-cq"}
                """.formatted(version, lastQuoteId, hash);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Outcome> outcomes = race(List.of(
                task(token, "/orders/" + lastOrderId + "/actions", body, ready, go),
                task(token, "/orders/" + lastOrderId + "/actions", body, ready, go)), ready, go);

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.code()).isIn(4101, 4105, 4106);
        if (loser.code() == 4101) {
            assertThat(loser.httpStatus()).isEqualTo(400);
        }
        assertThat(statusOf(lastOrderId)).isEqualTo(40);
        assertThat(jdbc.queryForObject("SELECT status FROM quote_version WHERE id = ?", Integer.class, lastQuoteId))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM order_status_log WHERE order_id = ? AND action = 'CONFIRM_QUOTE'",
                Long.class, lastOrderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("同 Idempotency-Key 同 body 并发建单 -> 两方拿到同一个 orderId，库里只有 1 单")
    void shouldReplaySameKeyConcurrentCreate() throws Exception {
        long userId = BASE_USER + 3;
        String username = "it_cq_admin_3";
        createUser(userId, username, BRANCH_MAIN, "ADMIN");
        long customerId = BASE_CUSTOMER + 3;
        long deviceId = BASE_DEVICE + 3;
        createCustomer(customerId, "IT 并发建单客户", "13970000003");
        createDevice(deviceId, customerId, "SN-IT-CQ-3", null, 12, "JD");
        lastCustomerId = customerId;
        lastDeviceId = deviceId;
        String token = login(username);
        String key = newIdemKey();
        synchronized (idemKeys) {
            idemKeys.add(key);
        }
        String body = """
                {"customerId":%d,"device":{"brand":"ITBRAND","model":"ITMODEL","sn":"SN-IT-CQ-3"},
                 "faultDesc":"并发同键建单","requestId":"req-cq-idem"}
                """.formatted(customerId);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(10, TimeUnit.SECONDS);
                    // 同键同体：走同一 key（不是 newIdemKey）
                    MvcResult result = mvc.perform(postJson("/orders", token, key, body)).andReturn();
                    return outcome(result);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            assertThat(countSuccess(outcomes)).as("同键同体应两方都成功（回放）：%s", outcomes).isEqualTo(2);
            Long first = outcomes.get(0).orderId();
            Long second = outcomes.get(1).orderId();
            assertThat(first).isNotNull().isEqualTo(second);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM repair_order WHERE customer_id = ?", Long.class, customerId))
                    .as("同键同体只允许 1 单").isEqualTo(1);
            lastOrderId = first;
        } finally {
            pool.shutdownNow();
        }
    }
}
