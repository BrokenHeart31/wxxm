package com.wxxm.it;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真并发下的乐观锁收敛（`T-P214`；契约 `api-spec §6.1` / `07 §3.6` 第 13 条）。
 *
 * <p>**为什么本类不用 `@Transactional`**：要验证的是"两个**独立事务**同时提交时的条件 UPDATE 收敛"。
 * 如果测试方法自带事务，两个线程的请求会跑在**同一个**未提交事务里 —— 一方面夹具对方看不见，
 * 另一方面根本不存在并发提交，测出来的"通过"是假绿。因此本类显式
 * `@Transactional(propagation = NOT_SUPPORTED)`，并在 {@link #cleanup()} 里逐表清理自建夹具
 * （只删本类自己造的行，全部用高位 id + 自建网点，不碰种子）。
 *
 * <p>**不是串行调两次**：用 `CountDownLatch` 让两个线程在**同一时刻**放行，两个请求各带**不同的**
 * `Idempotency-Key`（否则测的就不是乐观锁而是幂等回放）。
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ConcurrencyIT extends AbstractOrderItSupport {

    private static final long BRANCH_IT = 9_440_001L;
    private static final long USER_ID = 9_440_101L;
    private static final String USERNAME = "it_cc_tech";
    private static final long CUSTOMER_ID = 9_440_201L;
    private static final long DEVICE_ID = 9_440_301L;
    private static final long ORDER_ID = 9_440_401L;

    private final List<String> idemKeys = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (String key : idemKeys) {
            jdbc.update("DELETE FROM idempotency_record WHERE scope = 'order:action' AND idem_key = ?", key);
        }
        jdbc.update("DELETE FROM order_status_log WHERE order_id = ?", ORDER_ID);
        jdbc.update("DELETE FROM repair_order WHERE id = ?", ORDER_ID);
        jdbc.update("DELETE FROM device WHERE id = ?", DEVICE_ID);
        jdbc.update("DELETE FROM customer WHERE id = ?", CUSTOMER_ID);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM sys_user WHERE id = ?", USER_ID);
        jdbc.update("DELETE FROM branch WHERE id = ?", BRANCH_IT);
    }

    /** 一次请求的结果（HTTP 状态 + body.code）。 */
    private record Outcome(int httpStatus, int code) {
    }

    @Test
    @DisplayName("两线程真并发打同一 START_DIAGNOSIS（不同 Idempotency-Key）-> 恰一个成功，另一个 409/4106 或 400/4101")
    void shouldAllowExactlyOneConcurrentStartDiagnosis() throws Exception {
        // 自建网点 + 账号（不触碰种子 branch.id=1 的发号器状态）
        createBranch(BRANCH_IT, "ITCONC");
        createUser(USER_ID, USERNAME, BRANCH_IT, "TECH");
        createCustomer(CUSTOMER_ID, "IT 并发客户", "13940000001");
        createDevice(DEVICE_ID, CUSTOMER_ID, "SN-IT-CC-1", null, 12, "JD");
        createOrder(ORDER_ID, CUSTOMER_ID, DEVICE_ID, BRANCH_IT, 10, 0, 0, 0);
        String token = login(USERNAME);

        String key1 = newIdemKey();
        String key2 = newIdemKey();
        idemKeys.add(key1);
        idemKeys.add(key2);

        String body1 = "{\"action\":\"START_DIAGNOSIS\",\"expectedVersion\":0,\"payload\":{},"
                + "\"requestId\":\"req-cc-000001\"}";
        String body2 = "{\"action\":\"START_DIAGNOSIS\",\"expectedVersion\":0,\"payload\":{},"
                + "\"requestId\":\"req-cc-000002\"}";

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            futures.add(pool.submit(task(token, key1, body1, ready, go)));
            futures.add(pool.submit(task(token, key2, body2, ready, go)));
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("两个线程都就绪").isTrue();
            go.countDown();

            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }

            long success = outcomes.stream().filter(o -> o.code() == 0).count();
            assertThat(success).as("恰一个成功，实际结果=%s", outcomes).isEqualTo(1L);

            Outcome loser = outcomes.stream().filter(o -> o.code() != 0).findFirst().orElseThrow();
            boolean conflict = loser.httpStatus() == 409 && loser.code() == 4106;
            boolean illegal = loser.httpStatus() == 400 && loser.code() == 4101;
            assertThat(conflict || illegal)
                    .as("失败方必须是 409/4106（版本或状态已变）或 400/4101（边不再合法），实际=%s", loser)
                    .isTrue();
        } finally {
            pool.shutdownNow();
        }

        // 结果收敛：状态只前进一步，流水只多 1 行
        assertThat(statusOf(ORDER_ID)).isEqualTo(20);
        assertThat(versionOf(ORDER_ID)).isEqualTo(1);
        assertThat(countLogs(ORDER_ID)).isEqualTo(1L);
        assertThat(countLogsByEventType(ORDER_ID, 1)).isEqualTo(1L);
    }

    private Callable<Outcome> task(String token, String idemKey, String body,
                                   CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            MvcResult result = mvc.perform(postJson("/orders/" + ORDER_ID + "/actions", token, idemKey, body))
                    .andReturn();
            int httpStatus = result.getResponse().getStatus();
            String content = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            int code = 0;
            if (content != null && !content.isBlank()) {
                Integer parsed = com.jayway.jsonpath.JsonPath.read(content, "$.code");
                code = parsed == null ? -1 : parsed;
            }
            return new Outcome(httpStatus, code);
        };
    }

    @Test
    @DisplayName("同键并发（同一 Idempotency-Key）-> 第二个走幂等回放/处理中，最终只 1 单 1 流水")
    void shouldReplayWhenSameIdempotencyKeyArrivesConcurrently() throws Exception {
        createBranch(BRANCH_IT, "ITCONC");
        createUser(USER_ID, USERNAME, BRANCH_IT, "TECH");
        createCustomer(CUSTOMER_ID, "IT 并发客户", "13940000001");
        createDevice(DEVICE_ID, CUSTOMER_ID, "SN-IT-CC-1", null, 12, "JD");
        createOrder(ORDER_ID, CUSTOMER_ID, DEVICE_ID, BRANCH_IT, 10, 0, 0, 0);
        String token = login(USERNAME);

        String key = newIdemKey();
        idemKeys.add(key);
        String body = "{\"action\":\"START_DIAGNOSIS\",\"expectedVersion\":0,\"payload\":{},"
                + "\"requestId\":\"req-cc-000011\"}";

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            futures.add(pool.submit(task(token, key, body, ready, go)));
            futures.add(pool.submit(task(token, key, body, ready, go)));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            // 两个请求要么都成功（第二个回放），要么一个成功一个 409/4202（读到残留 PROCESSING）
            long success = outcomes.stream().filter(o -> o.code() == 0).count();
            assertThat(success).as("同键并发结果=%s", outcomes).isGreaterThanOrEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }

        assertThat(statusOf(ORDER_ID)).isEqualTo(20);
        assertThat(countLogs(ORDER_ID)).isEqualTo(1L);
    }

    @Test
    @DisplayName("同键并发前的健康检查：单线程同键重发 -> 回放首次响应（不写第二条流水）")
    void shouldReplaySameKeySequentially() throws Exception {
        createBranch(BRANCH_IT, "ITCONC");
        createUser(USER_ID, USERNAME, BRANCH_IT, "TECH");
        createCustomer(CUSTOMER_ID, "IT 并发客户", "13940000001");
        createDevice(DEVICE_ID, CUSTOMER_ID, "SN-IT-CC-1", null, 12, "JD");
        createOrder(ORDER_ID, CUSTOMER_ID, DEVICE_ID, BRANCH_IT, 10, 0, 0, 0);
        String token = login(USERNAME);

        String key = newIdemKey();
        idemKeys.add(key);
        String body = "{\"action\":\"START_DIAGNOSIS\",\"expectedVersion\":0,\"payload\":{},"
                + "\"requestId\":\"req-cc-000021\"}";

        mvc.perform(postJson("/orders/" + ORDER_ID + "/actions", token, key, body))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value(0));
        mvc.perform(postJson("/orders/" + ORDER_ID + "/actions", token, key, body))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value(0))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.statusCode").value(20));

        assertThat(countLogs(ORDER_ID)).isEqualTo(1L);
    }
}
