package com.wxxm.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 分页与查询参数口径的接口级验收（顺带修掉 `QA115R2-D04` / `QA115R2-D05` 的同一根因）。
 *
 * <p>两个缺陷的根因是一个：**每个端点手工列举"要拒绝什么"**，于是漏一个就静默 200，
 * 以及"极端页码干脆把 `total` 写成 0"。本类把它们收敛成两条**可机械验证**的规则：
 * <ol>
 *   <li>**查询参数白名单**：该端点没声明的参数一律 `400`（`sort` / `includeStock` / `includeOrders`）；</li>
 *   <li>**`total` 必须真实**：极端页码只让当前页为空，不得把 `total` 谎报成 0；
 *       `offset` 由 {@code PageQuery} 限幅到 `Integer.MAX_VALUE`。</li>
 * </ol>
 *
 * <p>为什么这三条断言写在新类而不是改 `DataScopeIT`：后者是 QA 的验收资产，不动它，
 * 避免把"被审计对象"和"审计时状态"混在一起。
 */
class PageAndQueryGuardIT extends AbstractOrderItSupport {

    private static final long USER_ID = 9_450_101L;
    private static final String USERNAME = "it_pq_cs";

    private String token() throws Exception {
        createUser(USER_ID, USERNAME, BRANCH_MAIN, "CS");
        return login(USERNAME);
    }

    @Test
    @DisplayName("QA115R2-D04：GET /parts 的未声明参数（sort / includeStock）-> 400，不再静默 200")
    void shouldRejectForbiddenQueryParamOnPartsList() throws Exception {
        String token = token();

        mvc.perform(getJson("/parts", token).param("sort", "created_at"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(getJson("/parts", token).param("includeStock", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        // 对照：声明内的参数仍然 200
        mvc.perform(getJson("/parts", token).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("QA115R2-D05：极端页码下 total 必须真实（只让当前页为空，不谎报 0）")
    void shouldKeepTruthfulTotalOnExtremePage() throws Exception {
        String token = token();

        // 先拿真实 total（种子至少有 3 个配件）
        Number total = body(mvc.perform(getJson("/parts", token).param("size", "100"))
                .andExpect(status().isOk())
                .andReturn(), "$.data.total");
        long realTotal = total.longValue();

        // size=100 且 current 极大 -> (current-1)*100 溢出 long 之外/超过 int 上限
        mvc.perform(getJson("/parts", token)
                        .param("current", "9223372036854775807")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value((int) realTotal))
                .andExpect(jsonPath("$.data.records").isEmpty())
                .andExpect(jsonPath("$.data.current", lessThanOrEqualTo(Long.MAX_VALUE)));
    }

    @Test
    @DisplayName("QA115R2-D04 同类：GET /customers、GET /devices 的未声明参数 -> 400")
    void shouldRejectForbiddenQueryParamOnMasterData() throws Exception {
        String token = token();

        mvc.perform(getJson("/customers", token).param("includeOrders", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(getJson("/devices", token).param("includeOrders", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(getJson("/devices", token).param("sn", "IT-NOT-EXIST"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("分页边界：size=101 / current=0 -> 400；size=100 / current=1 -> 200")
    void shouldValidatePageParams() throws Exception {
        String token = token();

        mvc.perform(getJson("/parts", token).param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(getJson("/parts", token).param("current", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(getJson("/parts", token).param("current", "1").param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        // 订单与时间线也走同一口径
        mvc.perform(getJson("/orders", token).param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(getJson("/orders", token).param("orderBy", "status"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }
}
