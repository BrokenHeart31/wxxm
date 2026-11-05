package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.config.AssistantProperties;
import com.wxxm.it.support.TestCloudStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 预算原子预留集成测试（`P5 四轮` / `ADR-0078`）。
 *
 * <p><b>复现审测 P1-1</b>：限额只够一次调用，5 个请求并发。
 * 旧实现 5 个全部放行、花费达限额 163%；现在必须"最多 1 个拿到预留、其余在出站前拒绝"。
 *
 * <p><b>为什么用独立 JDBC 连接读数</b>：本类继承的基类是 `@Transactional`（用例结束回滚），
 * 但预算预留是 `REQUIRES_NEW`（生产语义要求它在业务事务之外独立提交）。
 * 测试事务的快照看不到另一个连接刚提交的行，因此账本断言必须走**事务外连接**，
 * 否则会得到"预留不存在"的假阴性。
 */
@DisplayName("P5 四轮：预算原子预留与并发")
@org.springframework.transaction.annotation.Transactional(
        propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
class AssistantBudgetConcurrencyIT extends AbstractOrderItSupport {

    private static TestCloudStub stub;

    private static final String MANUAL = """
            # ITBRAND ITMODEL 预算并发手册
            ## 显示异常
            屏幕出现彩色竖线时，先断电重压排线座；仍存在则更换屏幕总成。
            """;

    @BeforeAll
    static void startStub() throws IOException {
        if (stub == null) {
            stub = TestCloudStub.start();
        }
    }

    @AfterAll
    static void stopStub() {
        if (stub != null) {
            stub.stop();
            stub = null;
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) throws IOException {
        startStub();
        registry.add("wxxm.assistant.provider.cloud.chat", () -> "openai");
        registry.add("wxxm.assistant.provider.cloud.enabled", () -> "true");
        registry.add("wxxm.assistant.provider.cloud.base-url", stub::baseUrl);
        registry.add("wxxm.assistant.provider.cloud.model", () -> "stub-model");
        registry.add("wxxm.assistant.provider.cloud.api-key", () -> "it-stub-key");
        registry.add("wxxm.assistant.provider.cloud.allowed-models", () -> "stub-model");
        registry.add("wxxm.assistant.provider.cloud.structured-output", () -> "json_object");
        registry.add("wxxm.assistant.provider.cloud.price.input-per-1k-micros", () -> "2000");
        registry.add("wxxm.assistant.provider.cloud.price.output-per-1k-micros", () -> "6000");
        registry.add("wxxm.assistant.provider.cloud.price.version", () -> "it-v1");
        registry.add("wxxm.assistant.routing.allowed-modes", () -> "LOCAL_ONLY,CLOUD_ONLY,AUTO");
        registry.add("wxxm.assistant.limits.daily-cloud-budget-micros", () -> "5000000");
        registry.add("wxxm.assistant.limits.monthly-cloud-budget-micros", () -> "50000000");
    }

    @Autowired
    private AssistantProperties properties;
    @Autowired
    private com.wxxm.service.assistant.CloudBudgetService budgetService;
    @Autowired
    private DataSource dataSource;

    @AfterEach
    void reset() {
        stub.reset();
        cleanupBusinessRows();
        properties.getLimits().setDailyCloudBudgetMicros(5_000_000L);
        properties.getLimits().setMonthlyCloudBudgetMicros(50_000_000L);
        // 预算账本是 REQUIRES_NEW 写入的，不会随测试事务回滚 → 显式清理今天的两张表
        exec("DELETE FROM assistant_budget_reservation WHERE day_key = ?", dayKey());
        exec("DELETE FROM assistant_budget_account WHERE account_key IN (?, ?)", dayKey(), monthKey());
    }

    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    @Test
    @DisplayName("限额只够 1 次：5 个并发请求至多 1 个放行，stub 只收到 1 次")
    void onlyOneOfFiveConcurrentCallsWins() throws Exception {
        createUser(9_787_001L, "it_bud_mgr", BRANCH_MAIN, "MGR");
        createUser(9_787_002L, "it_bud_tech", BRANCH_MAIN, "TECH");
        String manager = login("it_bud_mgr");
        String tech = login("it_bud_tech");
        importManual(manager);
        long orderId = fixture(1);

        // ---- 1) 探针：跑一次，读它在途预留额（= 估算上限） ----
        stub.delay(2500);
        long cidProbe = conversation(tech, orderId);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        Future<Integer> probe = pool.submit(() -> askCode(tech, cidProbe));
        long reservedUpper = waitForReserved();
        assertThat(probe.get(60, TimeUnit.SECONDS)).isZero();
        long baseline = queryLong("""
                SELECT COALESCE(MAX(used_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey());
        assertThat(baseline).isGreaterThan(0L);
        assertThat(queryLong("""
                SELECT COALESCE(MAX(reserved_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey())).isZero();

        // ---- 2) 只留一次预留的额度 ----
        properties.getLimits().setDailyCloudBudgetMicros(baseline + reservedUpper + 1);
        stub.reset();
        stub.delay(1500);

        List<Long> convs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            convs.add(conversation(tech, orderId));
        }
        CountDownLatch ready = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (Long cid : convs) {
            futures.add(pool.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                return askCode(tech, cid);
            }));
        }
        ready.countDown();
        List<Integer> codes = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            codes.add(futures.get(i).get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        long success = codes.stream().filter(c -> c == 0).count();
        long rejected = codes.stream().filter(c -> c == 4704).count();
        assertThat(success).as("只应有 1 个请求拿到云端额度，实际 %s", codes).isEqualTo(1);
        assertThat(rejected).as("其余必须 4704（预算拒绝），实际 %s", codes).isEqualTo(4);
        assertThat(stub.calls()).as("HTTP stub 实际收到的云端请求数").isEqualTo(1);
        assertThat(queryLong("""
                SELECT COALESCE(SUM(reserved_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey())).as("结算后不得残留预留").isZero();

        // 账本只增加一次真实花费（stub usage 100/50 → 200+300=500 micros）
        assertThat(queryLong("""
                SELECT COALESCE(MAX(used_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey())).isEqualTo(baseline + 500L);
    }

    @Test
    @DisplayName("Provider 4xx：预留必须释放，不产生花费")
    void releasesReservationWhenProviderRejects() throws Exception {
        createUser(9_787_011L, "it_bud_mgr2", BRANCH_MAIN, "MGR");
        createUser(9_787_012L, "it_bud_tech2", BRANCH_MAIN, "TECH");
        String manager = login("it_bud_mgr2");
        String tech = login("it_bud_tech2");
        importManual(manager);
        long orderId = fixture(2);
        long cid = conversation(tech, orderId);

        long before = queryLong("""
                SELECT COALESCE(MAX(used_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey());
        stub.failWith(400);
        MvcResult result = mvc.perform(post("/assistant/conversations/" + cid + "/messages")
                        .contentType("application/json")
                        .content("{\"question\":\"屏幕出现彩色竖线时，先断电重压排线座吗\",\"mode\":\"CLOUD_ONLY\"}")
                        .header("Authorization", "Bearer " + tech))
                .andReturn();
        // 云端 4xx → Blocked → 生成失败 503+4701（既有语义：不伪装成正常回答）
        assertThat(result.getResponse().getStatus()).isEqualTo(503);

        assertThat(stub.calls()).isEqualTo(1);
        assertThat(queryLong("""
                SELECT COALESCE(SUM(reserved_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey())).as("4xx 后不得残留预留").isZero();
        assertThat(queryLong("""
                SELECT COALESCE(MAX(used_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey())).as("服务端拒绝不产生花费").isEqualTo(before);
    }

    @Test
    @DisplayName("结算幂等：同一预留重复 settle 只扣一次费")
    void settleIsIdempotent() {
        exec("INSERT INTO assistant_budget_account (account_key, used_micros, reserved_micros) "
                        + "VALUES (?, 0, 1000) "
                        + "ON DUPLICATE KEY UPDATE reserved_micros = reserved_micros + 1000", dayKey());
        exec("INSERT INTO assistant_budget_reservation (reservation_no, request_id, attempt_no, provider, model,"
                        + " day_key, month_key, reserved_micros, price_version, currency, status, expires_at) "
                        + "VALUES (?, 'it-idem', 1, 'stub', 'stub-model', ?, ?, 1000, 'it-v1', 'CNY', 1,"
                        + " DATE_ADD(NOW(3), INTERVAL 5 MINUTE))",
                java.util.UUID.randomUUID().toString(), dayKey(), monthKey());
        long id = queryLong(
                "SELECT id FROM assistant_budget_reservation WHERE request_id = 'it-idem' ORDER BY id DESC LIMIT 1");
        long before = queryLong("""
                SELECT COALESCE(MAX(used_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey());

        var reservation = new com.wxxm.service.assistant.CloudBudgetService.Reservation(
                id, "it-idem", 1000, dayKey(), monthKey());
        budgetService.settle(reservation, 300, false);
        budgetService.settle(reservation, 300, false);

        assertThat(queryLong("""
                SELECT COALESCE(MAX(used_micros), 0) FROM assistant_budget_account WHERE account_key = ?
                """, dayKey())).as("重复结算只能扣一次").isEqualTo(before + 300);
        assertThat(queryLong("SELECT status FROM assistant_budget_reservation WHERE id = ?", id))
                .isEqualTo(2);
    }

    // ------------------------------------------------------------------
    // 夹具与事务外读写
    // ------------------------------------------------------------------

    /**
     * 清掉本类写入的业务行（类级 NOT_SUPPORTED，不会自动回滚）。
     *
     * <p>用固定高位 id 精确删除，不碰种子数据；顺序按"子表 → 主表"。
     */
    private void cleanupBusinessRows() {
        String orders = "9786001,9786002";
        exec("DELETE m FROM assistant_message m JOIN assistant_conversation c ON c.id = m.conversation_id "
                + "WHERE c.order_id IN (" + orders + ")");
        exec("DELETE FROM assistant_adoption WHERE order_id IN (" + orders + ")");
        exec("DELETE FROM assistant_conversation WHERE order_id IN (" + orders + ")");
        exec("DELETE FROM model_call_log WHERE order_id IN (" + orders + ")");
        exec("DELETE FROM repair_order WHERE id IN (" + orders + ")");
        exec("DELETE FROM device WHERE id IN (9785001,9785002)");
        exec("DELETE FROM customer WHERE id IN (9784001,9784002)");
        exec("DELETE FROM sys_user_role WHERE user_id IN (9787001,9787002,9787011,9787012)");
        exec("DELETE FROM sys_user WHERE id IN (9787001,9787002,9787011,9787012)");
        exec("DELETE FROM kb_chunk WHERE document_id IN "
                + "(SELECT id FROM kb_document WHERE title = 'IT 预算并发手册')");
        exec("DELETE FROM kb_document WHERE title = 'IT 预算并发手册'");
    }

    private void importManual(String managerToken) throws Exception {
        MvcResult result = mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "it-budget-manual.md", "text/markdown",
                                MANUAL.getBytes(StandardCharsets.UTF_8)))
                        .param("title", "IT 预算并发手册")
                        .param("docType", "1")
                        .param("source", "IT 样本（自制）")
                        .param("docVersion", "v1")
                        .param("brand", "ITBRAND")
                        .param("deviceModel", "ITMODEL")
                        .header("Authorization", "Bearer " + managerToken))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    private long fixture(long seq) {
        long customerId = createCustomer(9_784_000L + seq, "IT 预算客户" + seq, "1390000" + (1000 + seq));
        long deviceId = createDevice(9_785_000L + seq, customerId, "ITSN-BUD-" + seq, null, null, null);
        return createOrder(9_786_000L + seq, customerId, deviceId, BRANCH_MAIN, 10, 1, 0, 0);
    }

    private long conversation(String token, long orderId) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/orders/" + orderId + "/conversations")
                        .contentType("application/json").content("{}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id")).longValue();
    }

    private int askCode(String token, long cid) throws Exception {
        MvcResult result = mvc.perform(post("/assistant/conversations/" + cid + "/messages")
                        .contentType("application/json")
                        .content("{\"question\":\"屏幕出现彩色竖线时，先断电重压排线座吗\",\"mode\":\"CLOUD_ONLY\"}")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return (Integer) JsonPath.read(body, "$.code");
    }

    /** 轮询在途预留（stub 延迟期间一定有一条 status=1）。 */
    private long waitForReserved() throws InterruptedException {
        for (int i = 0; i < 120; i++) {
            Long reserved = queryLong("""
                    SELECT COALESCE(MAX(reserved_micros), 0) FROM assistant_budget_reservation WHERE status = 1
                    """);
            if (reserved != null && reserved > 0) {
                return reserved;
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("未观察到在途预留（探针请求可能未走云端）");
    }

    private String dayKey() {
        return queryString("SELECT CONCAT('CLOUD:D:', DATE_FORMAT(CURDATE(), '%Y-%m-%d'))");
    }

    private String monthKey() {
        return queryString("SELECT CONCAT('CLOUD:M:', DATE_FORMAT(CURDATE(), '%Y-%m'))");
    }

    private long queryLong(String sql, Object... args) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("查询失败：" + sql, ex);
        }
    }

    private String queryString(String sql, Object... args) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("查询失败：" + sql, ex);
        }
    }

    private void exec(String sql, Object... args) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            statement.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("执行失败：" + sql, ex);
        }
    }

    private static void bind(PreparedStatement statement, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            statement.setObject(i + 1, args[i]);
        }
    }
}
