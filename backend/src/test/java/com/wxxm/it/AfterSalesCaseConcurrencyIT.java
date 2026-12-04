package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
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
 * 售后事件的**真并发**验收（`T-P211`；`uk_asc_active` 与条件更新）。
 *
 * <p>**为什么不用 `@Transactional`**：要验证的是两个**独立事务**在唯一键与条件 UPDATE 上的收敛；
 * 测试自带事务会把两个线程的请求并进同一个未提交事务，测出来的"通过"是假绿。
 * 因此类级 `NOT_SUPPORTED`，`@AfterEach` 按固定 id 清理**已提交**夹具。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>并发创建同单同类型事件 → 恰一方成功，另一方 `4402`（不是 500、不是 409）；</li>
 *   <li>并发关闭同一事件 → 恰一方成功，另一方 `4402`；事件只被关闭一次；</li>
 *   <li>并发关闭返修事件 → 只派生**一张**新单（失败方的新单随事务回滚，不留孤儿）。</li>
 * </ol>
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AfterSalesCaseConcurrencyIT extends AbstractOrderItSupport {

    private static final long USER_ID = 9_800_001L;
    private static final String USERNAME = "it_as_cs";
    private static final long CUSTOMER_ID = 9_800_101L;
    private static final long DEVICE_ID = 9_800_201L;
    private static final long ORDER_ID = 9_800_301L;

    private final List<String> idemKeys = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (String key : idemKeys) {
            jdbc.update("DELETE FROM idempotency_record WHERE idem_key = ?", key);
        }
        idemKeys.clear();
        jdbc.update("""
                DELETE FROM order_status_log
                 WHERE order_id = ?
                    OR order_id IN (SELECT id FROM repair_order WHERE device_id = ?)
                """, ORDER_ID, DEVICE_ID);
        jdbc.update("DELETE FROM after_sales_case WHERE order_id = ?", ORDER_ID);
        jdbc.update("DELETE FROM repair_order WHERE device_id = ?", DEVICE_ID);
        jdbc.update("DELETE FROM device WHERE id = ?", DEVICE_ID);
        jdbc.update("DELETE FROM customer WHERE id = ?", CUSTOMER_ID);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM sys_user WHERE id = ?", USER_ID);
    }

    private record Outcome(int httpStatus, int code, Long caseId, Long newOrderId) {
    }

    /** 已交付工单 + CS 令牌。 */
    private String prepare() throws Exception {
        createUser(USER_ID, USERNAME, BRANCH_MAIN, "CS");
        createCustomer(CUSTOMER_ID, "IT 售后并发客户", "13950000001");
        createDevice(DEVICE_ID, CUSTOMER_ID, "SN-IT-AS-CONC-1", null, 12, "JD");
        createOrder(ORDER_ID, CUSTOMER_ID, DEVICE_ID, BRANCH_MAIN, 70, 0, 1, 3);
        return login(USERNAME);
    }

    private long openCase(String token, String type) throws Exception {
        String key = newIdemKey();
        MvcResult result = mvc.perform(postJson("/after-sales-cases", token, key,
                        "{\"orderId\":" + ORDER_ID + ",\"type\":\"" + type + "\",\"reason\":\"并发用例\","
                                + "\"requestId\":\"req-as-conc-open\"}"))
                .andReturn();
        return ((Number) body(result, "$.data.caseId")).longValue();
    }

    private Callable<Outcome> createTask(String token, String body, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            String key = newIdemKey();
            synchronized (idemKeys) {
                idemKeys.add(key);
            }
            MvcResult result = mvc.perform(postJson("/after-sales-cases", token, key, body)).andReturn();
            return outcome(result);
        };
    }

    private Callable<Outcome> actionTask(String token, long caseId, String body,
                                         CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            String key = newIdemKey();
            synchronized (idemKeys) {
                idemKeys.add(key);
            }
            MvcResult result = mvc.perform(
                    postJson("/after-sales-cases/" + caseId + "/actions", token, key, body)).andReturn();
            return outcome(result);
        };
    }

    private static Outcome outcome(MvcResult result) throws Exception {
        int http = result.getResponse().getStatus();
        String content = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int code = 0;
        Long caseId = null;
        Long newOrderId = null;
        if (content != null && !content.isBlank()) {
            Integer parsed = JsonPath.read(content, "$.code");
            code = parsed == null ? -1 : parsed;
            try {
                Number value = JsonPath.read(content, "$.data.caseId");
                caseId = value == null ? null : value.longValue();
            } catch (RuntimeException ignored) {
                // 失败响应没有 caseId
            }
            try {
                Number value = JsonPath.read(content, "$.data.newOrderId");
                newOrderId = value == null ? null : value.longValue();
            } catch (RuntimeException ignored) {
                // 失败响应没有 newOrderId
            }
        }
        return new Outcome(http, code, caseId, newOrderId);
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
    void regularIntakeAndReworkShareTheDeviceLock() throws Exception {
        String token = prepare();
        long caseId = openCase(token, "REWORK");
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", token, newIdemKey(),
                "{\"action\":\"START\",\"requestId\":\"req-as-race-start\"}")).andReturn();
        String body = """
                {"customerId":%d,"device":{"brand":"IT","model":"IT","sn":"SN-IT-AS-CONC-1"},
                 "faultDesc":"同一设备普通报修","requestId":"req-as-race-order"}
                """.formatted(CUSTOMER_ID);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        String key = newIdemKey();
        idemKeys.add(key);
        Callable<Outcome> intake = () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            return outcome(mvc.perform(postJson("/orders", token, key, body)).andReturn());
        };
        List<Outcome> outcomes = race(List.of(intake, actionTask(token, caseId,
                "{\"action\":\"CLOSE\",\"closeNote\":\"确认返修\",\"requestId\":\"req-as-race-rework\"}", ready, go)), ready, go);
        assertThat(countSuccess(outcomes)).as("并发写入结果：%s", outcomes).isEqualTo(1);
        assertThat(outcomes).anyMatch(result -> result.httpStatus() == 409 && result.code() == 4202);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_order WHERE device_id = ? AND status NOT IN (70,80)",
                Long.class, DEVICE_ID)).isEqualTo(1);
    }

    @Test
    @DisplayName("并发创建同单同类型事件 -> 恰一方成功，另一方 4402；只 1 行")
    void shouldAllowOnlyOneConcurrentCreate() throws Exception {
        String token = prepare();
        String body1 = "{\"orderId\":" + ORDER_ID + ",\"type\":\"COMPLAINT\",\"reason\":\"并发投诉 A\","
                + "\"requestId\":\"req-as-conc-c1\"}";
        String body2 = "{\"orderId\":" + ORDER_ID + ",\"type\":\"COMPLAINT\",\"reason\":\"并发投诉 B\","
                + "\"requestId\":\"req-as-conc-c2\"}";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Outcome> outcomes = race(List.of(
                createTask(token, body1, ready, go), createTask(token, body2, ready, go)), ready, go);

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.httpStatus()).isEqualTo(200);
        assertThat(loser.code()).isEqualTo(4402);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM after_sales_case WHERE order_id = ?",
                Long.class, ORDER_ID)).isEqualTo(1);
    }

    @Test
    @DisplayName("并发关闭同一事件 -> 恰一方成功，另一方 4402；closed_at 只落一次")
    void shouldAllowOnlyOneConcurrentClose() throws Exception {
        String token = prepare();
        long caseId = openCase(token, "COMPLAINT");
        // CLOSE 只允许 PROCESSING|WAIT_CUSTOMER，先推进到 PROCESSING 再并发关闭
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", token, newIdemKey(),
                        "{\"action\":\"START\",\"requestId\":\"req-as-conc-cstart\"}"))
                .andReturn();
        String body1 = "{\"action\":\"CLOSE\",\"closeNote\":\"并发结案 A\",\"requestId\":\"req-as-conc-x1\"}";
        String body2 = "{\"action\":\"CLOSE\",\"closeNote\":\"并发结案 B\",\"requestId\":\"req-as-conc-x2\"}";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Outcome> outcomes = race(List.of(
                actionTask(token, caseId, body1, ready, go), actionTask(token, caseId, body2, ready, go)),
                ready, go);

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Outcome loser = outcomes.stream().filter(outcome -> outcome.code() != 0).findFirst().orElseThrow();
        assertThat(loser.httpStatus()).isEqualTo(200);
        assertThat(loser.code()).isEqualTo(4402);
        assertThat(jdbc.queryForObject("SELECT status FROM after_sales_case WHERE id = ?",
                Integer.class, caseId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT close_note FROM after_sales_case WHERE id = ?",
                String.class, caseId)).isIn("并发结案 A", "并发结案 B");
    }

    @Test
    @DisplayName("并发关闭返修事件 -> 只派生 1 张新单（失败方的新单随事务回滚）")
    void shouldCreateOnlyOneReworkOrderUnderConcurrentClose() throws Exception {
        String token = prepare();
        long caseId = openCase(token, "REWORK");
        mvc.perform(postJson("/after-sales-cases/" + caseId + "/actions", token, newIdemKey(),
                        "{\"action\":\"START\",\"requestId\":\"req-as-conc-start\"}"))
                .andReturn();
        String body1 = "{\"action\":\"CLOSE\",\"closeNote\":\"并发返修 A\",\"requestId\":\"req-as-conc-r1\"}";
        String body2 = "{\"action\":\"CLOSE\",\"closeNote\":\"并发返修 B\",\"requestId\":\"req-as-conc-r2\"}";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Outcome> outcomes = race(List.of(
                actionTask(token, caseId, body1, ready, go), actionTask(token, caseId, body2, ready, go)),
                ready, go);

        assertThat(countSuccess(outcomes)).as("恰一方成功：%s", outcomes).isEqualTo(1);
        Long derived = jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_order WHERE related_order_id = ?", Long.class, ORDER_ID);
        assertThat(derived).as("只允许 1 张派生单").isEqualTo(1);
        Long linked = jdbc.queryForObject("SELECT new_order_id FROM after_sales_case WHERE id = ?",
                Long.class, caseId);
        assertThat(linked).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM repair_order WHERE id = ?", Long.class, linked))
                .isEqualTo(1);
    }
}
