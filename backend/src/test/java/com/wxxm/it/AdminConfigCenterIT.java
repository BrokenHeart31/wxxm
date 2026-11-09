package com.wxxm.it;

import com.jayway.jsonpath.JsonPath;
import com.wxxm.config.AssistantProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 配置中心（`T-P616` / 5.2）。
 *
 * <p>验证四件事：**能改、即时生效、有历史、可回滚**，以及三条不能做的事：
 * 密钥不许进来、类型/范围必须校验、版本冲突必须拦住。
 */
@Tag("it")
@DisplayName("T-P616 配置中心")
class AdminConfigCenterIT extends AbstractOrderItSupport {

    private static final long BASE_USER = 9_484_000L;
    private static final String KEY_CLOUD = "assistant.cloud.enabled";
    private static final String KEY_ROUTING = "assistant.routing.mode";

    @Autowired
    private AssistantProperties assistant;

    @AfterEach
    void restoreDefaults() {
        assistant.getProvider().getCloud().setEnabled(false);
        assistant.getRouting().setMode("LOCAL_ONLY");
    }

    @Test
    @DisplayName("列表：5 个可管理项；来源标注与接管状态一致，且都不需要重启")
    void shouldListManagedConfigs() throws Exception {
        String admin = adminToken(1);
        MvcResult result = mvc.perform(get("/admin/config").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5))
                .andExpect(jsonPath("$.data[0].restartRequired").value(false))
                .andReturn();
        List<Map<String, Object>> items = JsonPath.read(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data");
        for (Map<String, Object> item : items) {
            int version = ((Number) item.get("version")).intValue();
            String source = String.valueOf(item.get("source"));
            // 口径（ADR-0087）：管理员没接管过（v1）→ 部署配置；改过（v2+）→ 配置中心
            if (version > 1) {
                assertThat(source).as("已接管的键必须是 DB：%s", item.get("key")).isEqualTo("DB");
            } else {
                assertThat(source).as("未接管的键必须标部署配置：%s", item.get("key"))
                        .isIn("ENV", "DEFAULT");
            }
            assertThat(item.get("deploymentValue")).as("必须暴露部署值以便解释生效来源").isNotNull();
        }
    }

    @Test
    @DisplayName("修改：版本递增、即时应用到内存、写历史")
    void shouldUpdateAndApplyImmediately() throws Exception {
        String admin = adminToken(2);
        int version = currentVersion(admin, KEY_CLOUD);
        assertThat(assistant.getProvider().getCloud().isEnabled()).isFalse();

        mvc.perform(put("/admin/config/" + KEY_CLOUD)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"true\",\"expectedVersion\":" + version + ",\"reason\":\"IT 开启云端授权\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.value").value("true"))
                .andExpect(jsonPath("$.data.version").value(version + 1));

        assertThat(assistant.getProvider().getCloud().isEnabled()).isTrue();

        mvc.perform(get("/admin/config/" + KEY_CLOUD + "/history")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].action").value("UPDATE"))
                .andExpect(jsonPath("$.data[0].newValue").value("true"));

        // 回滚到上一个值（v 版本对应的历史行 = 修改前）
        mvc.perform(post("/admin/config/" + KEY_CLOUD + "/rollback")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetVersion\":" + version + ",\"reason\":\"IT 回滚验证\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.value").value("false"));

        assertThat(assistant.getProvider().getCloud().isEnabled()).isFalse();
        mvc.perform(get("/admin/config/" + KEY_CLOUD + "/history")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(jsonPath("$.data[0].action").value("ROLLBACK"));
    }

    @Test
    @DisplayName("类型与范围：ENUM 只接受闭集，INT 越界拒绝")
    void shouldValidateValueByType() throws Exception {
        String admin = adminToken(3);
        int routingVersion = currentVersion(admin, KEY_ROUTING);
        mvc.perform(put("/admin/config/" + KEY_ROUTING)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"SOMETHING\",\"expectedVersion\":" + routingVersion + ",\"reason\":\"IT 非法枚举\"}"))
                .andExpect(status().isBadRequest());

        int rateVersion = currentVersion(admin, "assistant.limits.per-user-per-minute");
        mvc.perform(put("/admin/config/assistant.limits.per-user-per-minute")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"0\",\"expectedVersion\":" + rateVersion + ",\"reason\":\"IT 越界\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("密钥类配置不允许进入配置中心")
    void shouldRejectSecretKeys() throws Exception {
        String admin = adminToken(4);
        mvc.perform(put("/admin/config/assistant.cloud.api-key")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"sk-test\",\"expectedVersion\":1,\"reason\":\"IT 尝试写密钥\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("并发：expectedVersion 不符返回 409")
    void shouldRejectStaleVersion() throws Exception {
        String admin = adminToken(5);
        int version = currentVersion(admin, KEY_CLOUD);
        mvc.perform(put("/admin/config/" + KEY_CLOUD)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":\"true\",\"expectedVersion\":" + (version + 5) + ",\"reason\":\"IT 过期版本\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("历史表只追加：UPDATE / DELETE 被数据库拒绝")
    void shouldKeepHistoryAppendOnly() {
        // 先造一行历史：BEFORE UPDATE 触发器是逐行触发的，空表上的 UPDATE 不会触发
        jdbc.update("""
                INSERT INTO sys_config_history
                    (config_key, action, old_value, new_value, old_version, new_version, changed_by, changed_at, reason)
                VALUES ('assistant.cloud.enabled', 'UPDATE', 'false', 'true', 1, 2, 'it', NOW(3), 'append-only probe')
                """);
        assertThatThrownBy(() -> jdbc.update("UPDATE sys_config_history SET reason = 'tamper' WHERE id > 0"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM sys_config_history WHERE id > 0"))
                .hasMessageContaining("append-only");
    }

    // ------------------------------------------------------------------ 辅助

    private String adminToken(long seq) throws Exception {
        long id = BASE_USER + seq;
        String username = "it_cfg_admin_" + seq;
        createUser(id, username, BRANCH_MAIN, "ADMIN");
        return login(username);
    }

    private int currentVersion(String admin, String key) throws Exception {
        MvcResult result = mvc.perform(get("/admin/config").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andReturn();
        List<Integer> versions = JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data[?(@.key == '" + key + "')].version");
        assertThat(versions).hasSize(1);
        return versions.get(0);
    }
}
