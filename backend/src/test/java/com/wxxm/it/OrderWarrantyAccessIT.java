package com.wxxm.it;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OrderWarrantyAccessIT extends AbstractOrderItSupport {

    @Test
    void enforcesBranchScopeWithoutWritingAndKeepsAuthorizedReplay() throws Exception {
        long otherBranch = 9_721_001L;
        createBranch(otherBranch, "ITW72");
        createUser(9_721_002L, "it_warranty_local", BRANCH_MAIN, "TECH");
        createUser(9_721_003L, "it_warranty_other", otherBranch, "TECH");
        String local = login("it_warranty_local");
        String other = login("it_warranty_other");
        long order = order(9_721_010L, 10);
        String endpoint = "/orders/" + order + "/actions";
        String body = """
                {"action":"START_DIAGNOSIS","expectedVersion":0,"payload":{},"requestId":"warranty-scope-001"}
                """;
        long logs = countLogs(order);

        mvc.perform(postJson(endpoint, other, newIdemKey(), body))
                .andExpect(status().isForbidden());
        assertThat(statusOf(order)).isEqualTo(10);
        assertThat(versionOf(order)).isZero();
        assertThat(countLogs(order)).isEqualTo(logs);

        String key = newIdemKey();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(postJson(endpoint, local, key, body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.statusCode").value(20));
        }
        assertThat(versionOf(order)).isEqualTo(1);
        assertThat(countLogs(order)).isEqualTo(logs + 1);
    }

    @Test
    void persistsDecisionBasisAndHistoryOnceAndRejectsStaleOrUnauthorizedWrite() throws Exception {
        createUser(9_721_102L, "it_warranty_manager", BRANCH_MAIN, "MGR");
        createUser(9_721_103L, "it_warranty_technician", BRANCH_MAIN, "TECH");
        String manager = login("it_warranty_manager");
        String technician = login("it_warranty_technician");
        long order = order(9_721_110L, 20);
        String endpoint = "/orders/" + order + "/warranty-decisions";
        String reason = "核对购机凭证与设备序列号后确认符合保修条件";
        String body = """
                {"decision":"IN_WARRANTY","reason":"%s","expectedVersion":0,"requestId":"warranty-decision-001"}
                """.formatted(reason);

        mvc.perform(postJson(endpoint, technician, newIdemKey(), body))
                .andExpect(status().isForbidden());
        String key = newIdemKey();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(postJson(endpoint, manager, key, body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data.warrantyOriginalValue").value(0));
        }
        mvc.perform(postJson(endpoint, manager, newIdemKey(), body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(4106));
        mvc.perform(getJson("/orders/" + order + "/timeline", technician).param("action", "WARRANTY_DECISION"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].reason").value(reason))
                .andExpect(jsonPath("$.data.records[0].warrantyChange.from").value(0))
                .andExpect(jsonPath("$.data.records[0].warrantyChange.to").value(1));
        assertThat(versionOf(order)).isEqualTo(1);
        assertThat(countLogs(order)).isEqualTo(1L);
    }

    @Test
    void loadsSystemHomeWithCanonicalAuditTarget() throws Exception {
        createUser(9_721_202L, "it_home_admin", BRANCH_MAIN, "ADMIN");
        String administrator = login("it_home_admin");
        mvc.perform(getJson("/admin/system/home", administrator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        jdbc.update("""
                INSERT INTO sys_audit_log (actor, action, target_type, target_id)
                VALUES ('system', 'sys.user.create', 'USER', 'it_home_staff')
                """);
        mvc.perform(getJson("/admin/system/home", administrator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.manage[*].detail", hasItem(org.hamcrest.Matchers.containsString("it_home_staff"))));
    }

    private long order(long id, int status) {
        long customer = createCustomer(id + 1, "IT 保修客户", "137" + String.format("%08d", id));
        long device = createDevice(id + 2, customer, "IT-WARRANTY-" + id, LocalDate.now(), 12, "JD");
        return createOrder(id, customer, device, BRANCH_MAIN, status, 0, 0, 0);
    }
}
