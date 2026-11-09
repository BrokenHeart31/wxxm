package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 网点生命周期（`T-P616` / 5.1）。
 *
 * <p>三条业务不变量：
 * <ol>
 *   <li>**编码不可复用**：停用的网点仍占用编码（`uk_branch_code` 是硬唯一键）；</li>
 *   <li>**停用有前置**：未结束工单 / 在用员工 任一非零即拒绝；</li>
 *   <li>**改名不改历史**：工单只存 `branch_id`，改名后历史归属不变。</li>
 * </ol>
 */
@Tag("it")
@DisplayName("T-P616 网点生命周期")
class AdminBranchLifecycleIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_483_000L;
    private static final long BASE_CUSTOMER = 9_483_100L;
    private static final long BASE_DEVICE = 9_483_200L;
    private static final long BASE_ORDER = 9_483_300L;

    @Test
    @DisplayName("创建网点：编码规则、唯一性、创建后可读")
    void shouldCreateBranchWithUniqueCode() throws Exception {
        String admin = adminToken(1);
        String code = "ITBA" + System.nanoTime() % 100000;
        MvcResult created = mvc.perform(post("/admin/branches")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"IT 网点 " + code + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1))
                .andReturn();
        Number createdId = JsonPath.read(created.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.id");
        long branchId = createdId.longValue();

        // 编码重复（大小写归一后仍算重复）
        mvc.perform(post("/admin/branches")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code.toLowerCase(Locale.ROOT) + "\",\"name\":\"重复编码\"}"))
                .andExpect(status().isBadRequest());

        // 非法编码
        mvc.perform(post("/admin/branches")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"1bad-code\",\"name\":\"非法编码\"}"))
                .andExpect(status().isBadRequest());

        // 新建网点是可用状态（V18 起单号由**全局**计数器发号，
        // branch.seq_value 不再参与编号，因此这里不再断言该列）
        Integer status = jdbc.queryForObject("SELECT status FROM branch WHERE id = ?", Integer.class, branchId);
        assertThat(status).isEqualTo(1);
        Integer orders = jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_order WHERE branch_id = ?", Integer.class, branchId);
        assertThat(orders).isZero();
    }

    @Test
    @DisplayName("改名不改历史：工单 branch_id 不变")
    void shouldNotChangeHistoricalOwnershipOnRename() throws Exception {
        String admin = adminToken(2);
        String code = "ITRB" + System.nanoTime() % 100000;
        long branchId = createBranch(admin, code, "IT 改名网点");

        long customerId = BASE_CUSTOMER + 2;
        long deviceId = BASE_DEVICE + 2;
        long orderId = BASE_ORDER + 2;
        createCustomer(customerId, "IT 改名客户", "1397" + String.format("%07d", 2));
        createDevice(deviceId, customerId, "SN-IT-BR-2", LocalDate.now().minusMonths(1), 12, "JD");
        createOrder(orderId, customerId, deviceId, branchId, 10, 0, 1, 0);

        mvc.perform(patch("/admin/branches/" + branchId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"IT 改名后\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("IT 改名后"));

        Long orderBranch = jdbc.queryForObject("SELECT branch_id FROM repair_order WHERE id = ?",
                Long.class, orderId);
        assertThat(orderBranch).isEqualTo(branchId);
        String name = jdbc.queryForObject("SELECT name FROM branch WHERE id = ?", String.class, branchId);
        assertThat(name).isEqualTo("IT 改名后");
    }

    @Test
    @DisplayName("停用前置：有未结束工单 / 有在用员工 / 空网点")
    void shouldGuardDisableByPendingOrdersAndStaff() throws Exception {
        String admin = adminToken(3);

        // ① 有未结束工单 → 拒绝
        String code1 = "ITP1" + System.nanoTime() % 100000;
        long busy = createBranch(admin, code1, "IT 在途网点");
        createCustomer(BASE_CUSTOMER + 3, "IT 在途客户", "1397" + String.format("%07d", 3));
        createDevice(BASE_DEVICE + 3, BASE_CUSTOMER + 3, "SN-IT-BR-3", LocalDate.now().minusMonths(1), 12, "JD");
        createOrder(BASE_ORDER + 3, BASE_CUSTOMER + 3, BASE_DEVICE + 3, busy, 20, 0, 1, 0);
        mvc.perform(put("/admin/branches/" + busy + "/status")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"reason\":\"IT 在途工单阻断\"}"))
                .andExpect(status().isBadRequest());

        // ② 有在用员工 → 拒绝
        String code2 = "ITS2" + System.nanoTime() % 100000;
        long staffed = createBranch(admin, code2, "IT 有人网点");
        long userId = BASE_USER + 4;
        createUser(userId, "it_br_staff_4", staffed, "TECH");
        mvc.perform(put("/admin/branches/" + staffed + "/status")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"reason\":\"IT 员工阻断\"}"))
                .andExpect(status().isBadRequest());

        // ③ 空网点 → 成功；停用后编码仍不可复用
        String code3 = "ITE3" + System.nanoTime() % 100000;
        long empty = createBranch(admin, code3, "IT 空网点");
        mvc.perform(put("/admin/branches/" + empty + "/status")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"reason\":\"IT 合并至 MAIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(0));

        mvc.perform(post("/admin/branches")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code3 + "\",\"name\":\"复用编码\"}"))
                .andExpect(status().isBadRequest());

        // ④ 重新启用
        mvc.perform(put("/admin/branches/" + empty + "/status")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(1));
    }

    // ------------------------------------------------------------------ 辅助

    private String adminToken(long seq) throws Exception {
        long id = BASE_USER + seq;
        String username = "it_br_admin_" + seq;
        createUser(id, username, BRANCH_MAIN, "ADMIN");
        return login(username);
    }

    private long createBranch(String admin, String code, String name) throws Exception {
        MvcResult result = mvc.perform(post("/admin/branches")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Number id = JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.id");
        return id.longValue();
    }
}
