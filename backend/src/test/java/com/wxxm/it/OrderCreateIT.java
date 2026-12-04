package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 建单与参数类 400 的接口级验收（`T-P202`；契约 `docs/api/endpoints-order.md §1` / `§10 ④`）。
 *
 * <p>六个断言点：
 * <ol>
 *   <li>建单落 `S10`、`version=0`、`allowedActions=[START_DIAGNOSIS,CANCEL_EARLY]`，且写 **1 行**
 *       `order_status_log(event_type=1, action=ORDER_CREATE, from_status=NULL, to_status=10)`；</li>
 *   <li>同 `Idempotency-Key` 同体重放**不建第二单**；</li>
 *   <li>同键异体 → **422 + 4202 + IDEMPOTENCY_KEY_REUSED**；</li>
 *   <li>缺 `action` / 带 `targetStatus` → **400 + code=400**（参数类，**不是** `4101`）；</li>
 *   <li>`customerId` 与 `customer{}` 同传 → 400；</li>
 *   <li>契约禁止字段（`orderNo`/`status`/`branchId`/`deviceId`/`operator`）→ 400。</li>
 * </ol>
 */
class OrderCreateIT extends AbstractOrderItSupport {

    private static final long USER_CS = 9_400_101L;
    private static final String USERNAME_CS = "it_oc_cs";
    /** 夹具客户/设备 id（避开种子）。 */
    private static final long CUSTOMER_ID = 9_400_201L;
    private static final long DEVICE_ID = 9_400_301L;
    private static final long ORDER_ID = 9_400_401L;

    private String csToken() throws Exception {
        createUser(USER_CS, USERNAME_CS, BRANCH_MAIN, "CS");
        return login(USERNAME_CS);
    }

    @Test
    void duplicateAtAnotherBranchReturnsOnlyConflictReason() throws Exception {
        String intake = csToken();
        String request = createBody("13900010008", "SN-IT-OC-8");
        mvc.perform(postJson("/orders", intake, newIdemKey(), request))
                .andExpect(jsonPath("$.code").value(0));
        createUser(USER_CS + 1, "it_oc_cs_other", 2L, "CS");
        mvc.perform(postJson("/orders", login("it_oc_cs_other"), newIdemKey(), request))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.reason").value("ACTIVE_ORDER_EXISTS"))
                .andExpect(jsonPath("$.data.orderId").doesNotExist())
                .andExpect(jsonPath("$.data.orderNo").doesNotExist())
                .andExpect(jsonPath("$.data.statusCode").doesNotExist());
    }

    private static String createBody(String phone, String sn) {
        return """
                {
                  "customer": {"name": "IT 客户甲", "phone": "%s", "type": 1},
                  "device": {"brand": "ITBRAND", "model": "ITMODEL", "sn": "%s",
                             "purchaseDate": "2026-01-01", "purchaseChannel": "JD", "warrantyMonths": 12},
                  "faultDesc": "无法开机",
                  "requestId": "req-oc-000001"
                }
                """.formatted(phone, sn);
    }

    @Test
    void legacyDeviceStructureUsesUniqueCatalogMatchWithoutConfirmingType() throws Exception {
        String token = csToken();
        String sn = "SN-IT-OC-LEGACY-STRUCTURE";
        MvcResult created = mvc.perform(postJson("/orders", token, newIdemKey(), createBody("13900010009", sn)))
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        Number orderId = body(created, "$.data.orderId");
        jdbc.update("UPDATE device SET brand = 'Apple', model = 'iPad Pro 11' WHERE sn = ?", sn);

        mvc.perform(getJson("/orders/" + orderId, token))
                .andExpect(jsonPath("$.data.device.deviceKind").value(nullValue()))
                .andExpect(jsonPath("$.data.device.structureKind").value("TABLET"));
        mvc.perform(getJson("/devices", token).param("sn", sn))
                .andExpect(jsonPath("$.data.records[0].deviceKind").value(nullValue()))
                .andExpect(jsonPath("$.data.records[0].structureKind").value("TABLET"));
        assertThat(jdbc.queryForObject("SELECT device_kind FROM device WHERE sn = ?", String.class, sn)).isNull();
        createUser(USER_CS + 2, "it_oc_warehouse", BRANCH_MAIN, "WH");
        String warehouse = login("it_oc_warehouse");
        mvc.perform(getJson("/orders/" + orderId, warehouse))
                .andExpect(jsonPath("$.data.device.structureKind").value(nullValue()));
        mvc.perform(getJson("/devices", warehouse).param("sn", sn)).andExpect(status().isForbidden());

        jdbc.update("UPDATE device SET brand = 'Microsoft', model = 'Surface Pro' WHERE sn = ?", sn);
        mvc.perform(getJson("/devices", token).param("sn", sn))
                .andExpect(jsonPath("$.data.records[0].structureKind").value(nullValue()));

        jdbc.update("UPDATE device SET device_kind = 'LAPTOP' WHERE sn = ?", sn);
        mvc.perform(getJson("/orders/" + orderId, token))
                .andExpect(jsonPath("$.data.device.structureKind").value("LAPTOP"));
    }

    @Test
    @DisplayName("建单 -> S10 + version 0 + allowedActions 正确 + 首条流水 from_status=NULL")
    void shouldCreateOrderAtS10() throws Exception {
        String token = csToken();
        String key = newIdemKey();

        MvcResult result = mvc.perform(postJson("/orders", token, key, createBody("13900010001", "SN-IT-OC-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.statusCode").value(10))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.orderNo").isNotEmpty())
                .andExpect(jsonPath("$.data.allowedActions", hasItem("START_DIAGNOSIS")))
                .andExpect(jsonPath("$.data.allowedActions", hasItem("CANCEL_EARLY")))
                .andReturn();

        Number orderId = body(result, "$.data.orderId");
        long id = orderId.longValue();
        assertThat(statusOf(id)).isEqualTo(10);
        assertThat(versionOf(id)).isEqualTo(0);
        // 恰恰 1 行流水，且是"建单流水"（from_status=NULL 是它区别于动作流水的事实）
        assertThat(countLogs(id)).isEqualTo(1);
        assertThat(countLogsByEventType(id, 1)).isEqualTo(1);
        Integer fromStatus = jdbc.queryForObject(
                "SELECT from_status FROM order_status_log WHERE order_id = ?", Integer.class, id);
        String action = jdbc.queryForObject(
                "SELECT action FROM order_status_log WHERE order_id = ?", String.class, id);
        Integer toStatus = jdbc.queryForObject(
                "SELECT to_status FROM order_status_log WHERE order_id = ?", Integer.class, id);
        assertThat(fromStatus).isNull();
        assertThat(action).isEqualTo("ORDER_CREATE");
        assertThat(toStatus).isEqualTo(10);
    }

    @Test
    @DisplayName("同 Idempotency-Key 同体重放 -> 回放首次响应，不建第二单")
    void shouldReplaySameIdempotencyKeyWithoutSecondOrder() throws Exception {
        String token = csToken();
        String key = newIdemKey();
        String body = createBody("13900010002", "SN-IT-OC-2");

        MvcResult first = mvc.perform(postJson("/orders", token, key, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        MvcResult second = mvc.perform(postJson("/orders", token, key, body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();

        Number firstId = body(first, "$.data.orderId");
        Number secondId = body(second, "$.data.orderId");
        assertThat(secondId.longValue()).isEqualTo(firstId.longValue());

        Long orders = jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_order WHERE customer_id = (SELECT id FROM customer WHERE phone = ?)",
                Long.class, "13900010002");
        assertThat(orders).isEqualTo(1L);
    }

    @Test
    @DisplayName("同键异体 -> 422 + 4202 + data.reason=IDEMPOTENCY_KEY_REUSED，且不执行业务")
    void shouldRejectSameKeyDifferentBodyWith422() throws Exception {
        String token = csToken();
        String key = newIdemKey();

        mvc.perform(postJson("/orders", token, key, createBody("13900010003", "SN-IT-OC-3")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mvc.perform(postJson("/orders", token, key, createBody("13900010003", "SN-IT-OC-3")
                        .replace("无法开机", "屏幕不亮")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(4202))
                .andExpect(jsonPath("$.data.reason").value("IDEMPOTENCY_KEY_REUSED"));

        Long orders = jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_order WHERE customer_id = (SELECT id FROM customer WHERE phone = ?)",
                Long.class, "13900010003");
        assertThat(orders).isEqualTo(1L);
    }

    @Test
    @DisplayName("缺 action -> 400 + code=400（参数类，不是 4101）")
    void shouldRejectMissingAction() throws Exception {
        String token = csToken();
        long orderId = prepareOrder();
        long logsBefore = countLogs(orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        "{\"expectedVersion\":0,\"requestId\":\"req-oc-000002\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(statusOf(orderId)).isEqualTo(10);
        assertThat(countLogs(orderId)).isEqualTo(logsBefore);
    }

    @Test
    @DisplayName("携带 targetStatus -> 400 + code=400（参数类，不是 4101）")
    void shouldRejectTargetStatusPayload() throws Exception {
        String token = csToken();
        long orderId = prepareOrder();
        long logsBefore = countLogs(orderId);

        mvc.perform(postJson("/orders/" + orderId + "/actions", token, newIdemKey(),
                        "{\"targetStatus\":20,\"expectedVersion\":0,\"requestId\":\"req-oc-000003\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        assertThat(statusOf(orderId)).isEqualTo(10);
        assertThat(countLogs(orderId)).isEqualTo(logsBefore);
    }

    @Test
    @DisplayName("customerId 与 customer{} 同传 -> 400")
    void shouldRejectCustomerIdAndCustomerObjectTogether() throws Exception {
        String token = csToken();
        createCustomer(CUSTOMER_ID, "IT 冲突客户", "13900010004");

        String body = """
                {
                  "customerId": %d,
                  "customer": {"name": "IT 客户甲", "phone": "13900010004", "type": 1},
                  "device": {"brand": "ITBRAND", "model": "ITMODEL", "sn": "SN-IT-OC-4"},
                  "faultDesc": "无法开机",
                  "requestId": "req-oc-000004"
                }
                """.formatted(CUSTOMER_ID);

        mvc.perform(postJson("/orders", token, newIdemKey(), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("契约禁止字段（orderNo / status / branchId / deviceId / operator）-> 400")
    void shouldRejectForbiddenFields() throws Exception {
        String token = csToken();
        String base = """
                {
                  "customer": {"name": "IT 客户乙", "phone": "13900010005", "type": 1},
                  "device": {"brand": "ITBRAND", "model": "ITMODEL", "sn": "SN-IT-OC-5"},
                  "faultDesc": "无法开机",
                  "requestId": "req-oc-000005"%s
                }
                """;
        for (String forbidden : new String[]{
                ",\"orderNo\":\"WX20260101000001\"",
                ",\"status\":10",
                ",\"branchId\":2",
                ",\"deviceId\":1",
                ",\"operator\":\"hacker\""}) {
            mvc.perform(postJson("/orders", token, newIdemKey(), base.formatted(forbidden)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(400));
        }
    }

    /** 夹具：一个 `S10` 的空单，供参数类测试使用（不需要走建单接口）。 */
    private long prepareOrder() {
        createCustomer(CUSTOMER_ID + 1, "IT 客户丙", "13900010011");
        createDevice(DEVICE_ID + 1, CUSTOMER_ID + 1, "SN-IT-OC-9", null, 12, "JD");
        return createOrder(ORDER_ID + 1, CUSTOMER_ID + 1, DEVICE_ID + 1, BRANCH_MAIN, 10, 0, 0, 0);
    }

    // ---------------------------------------------------------------- 查询与 PATCH

    @Test
    @DisplayName("列表 / 详情 / 时间线：手机号脱敏、allowedActions 按状态、时间线 eventType=1")
    void shouldReadListDetailAndTimeline() throws Exception {
        String token = csToken();
        MvcResult created = mvc.perform(postJson("/orders", token, newIdemKey(),
                        createBody("13900010021", "SN-IT-OC-21")))
                .andExpect(status().isOk())
                .andReturn();
        long orderId = ((Number) body(created, "$.data.orderId")).longValue();
        String orderNo = body(created, "$.data.orderNo");

        // 列表：按单号精确过滤（排序固定 created_at DESC, id DESC）
        mvc.perform(getJson("/orders", token).param("orderNo", orderNo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].orderId").value((int) orderId))
                .andExpect(jsonPath("$.data.records[0].statusCode").value(10))
                .andExpect(jsonPath("$.data.records[0].statusLabel").value("RECEIVED"))
                .andExpect(jsonPath("$.data.records[0].customerPhoneMasked").value("139****0021"));

        // 排序参数不被接受（契约 §2 ④）
        mvc.perform(getJson("/orders", token).param("sort", "created_at"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 详情：聚合字段 + allowedActions + 手机号脱敏
        mvc.perform(getJson("/orders/" + orderId, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderNo").value(orderNo))
                .andExpect(jsonPath("$.data.statusCode").value(10))
                .andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.customer.phoneMasked").value("139****0021"))
                .andExpect(jsonPath("$.data.device.sn").value("SN-IT-OC-21"))
                .andExpect(jsonPath("$.data.allowedActions", hasItem("START_DIAGNOSIS")))
                .andExpect(jsonPath("$.data.receivableAmount").value("0.00"));

        // 时间线：恰 1 行，eventType=1、action=ORDER_CREATE、fromStatus 缺失
        mvc.perform(getJson("/orders/" + orderId + "/timeline", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].eventType").value(1))
                .andExpect(jsonPath("$.data.records[0].action").value("ORDER_CREATE"))
                .andExpect(jsonPath("$.data.records[0].toStatus").value(10));
    }

    @Test
    @DisplayName("PATCH 改 2 个字段 -> 写 2 行 event_type=6 流水，version+1")
    void shouldPatchTwoFieldsWritingTwoLogRows() throws Exception {
        String token = csToken();
        MvcResult created = mvc.perform(postJson("/orders", token, newIdemKey(),
                        createBody("13900010031", "SN-IT-OC-31")))
                .andExpect(status().isOk())
                .andReturn();
        long orderId = ((Number) body(created, "$.data.orderId")).longValue();

        String patchBody = """
                {"expectedVersion":0,"faultDesc":"补录：进水后无法开机",
                 "device":{"model":"ITMODEL-V2"},"requestId":"req-oc-000031"}
                """;
        mvc.perform(patchJson("/orders/" + orderId, token, patchBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.changedFields", hasItem("faultDesc")))
                .andExpect(jsonPath("$.data.changedFields", hasItem("device.model")));

        assertThat(versionOf(orderId)).isEqualTo(1);
        assertThat(countLogsByEventType(orderId, 6)).isEqualTo(2);
        // 字段变更流水的 from_status = to_status = 当前状态
        Integer fromStatus = jdbc.queryForObject(
                "SELECT from_status FROM order_status_log WHERE order_id = ? AND event_type = 6 LIMIT 1",
                Integer.class, orderId);
        Integer toStatus = jdbc.queryForObject(
                "SELECT to_status FROM order_status_log WHERE order_id = ? AND event_type = 6 LIMIT 1",
                Integer.class, orderId);
        assertThat(fromStatus).isEqualTo(10);
        assertThat(toStatus).isEqualTo(10);

        // 过期版本 -> 409 + 4106
        mvc.perform(patchJson("/orders/" + orderId, token, patchBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4106));
    }

    @Test
    @DisplayName("GET /orders/{id}/diagnoses 按 revision_no 升序（契约 §7 尾注「排序例外（第二处）」）")
    void shouldListDiagnosesInAscendingRevisionOrder() throws Exception {
        String token = csToken();
        long orderId = prepareOrder();
        jdbc.update("UPDATE repair_order SET status = 20 WHERE id = ?", orderId);
        createDiagnosisRevision(ORDER_ID + 101, orderId, 1, "POWER", 1, true, USERNAME_CS);
        createDiagnosisRevision(ORDER_ID + 102, orderId, 2, "POWER", 1, true, USERNAME_CS);

        mvc.perform(getJson("/orders/" + orderId + "/diagnoses", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(2))
                // 升序：第 1 条必须是 revisionNo=1（若实现回退成 DESC，这两条断言必红）
                .andExpect(jsonPath("$.data.records[0].revisionNo").value(1))
                .andExpect(jsonPath("$.data.records[1].revisionNo").value(2))
                // isCurrent 指向 current_diagnosis_revision_id（= 第 2 版），不受排序方向影响
                .andExpect(jsonPath("$.data.records[0].isCurrent").value(false))
                .andExpect(jsonPath("$.data.records[1].isCurrent").value(true));
    }

    @Test
    @DisplayName("PATCH 打在 S30 -> 200 + 4103（非迁移端点，ADR-0052 不把 4103 变 400）")
    void shouldRejectPatchAtS30() throws Exception {
        String token = csToken();
        long orderId = prepareOrder();
        jdbc.update("UPDATE repair_order SET status = 30 WHERE id = ?", orderId);

        mvc.perform(patchJson("/orders/" + orderId, token,
                        "{\"expectedVersion\":0,\"faultDesc\":\"x\",\"requestId\":\"req-oc-000041\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(4103));

        assertThat(statusOf(orderId)).isEqualTo(30);
        assertThat(countLogsByEventType(orderId, 6)).isZero();
    }
}
