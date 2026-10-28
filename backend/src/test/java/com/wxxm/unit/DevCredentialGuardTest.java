package com.wxxm.unit;

import com.wxxm.common.audit.AuditRecorder;
import com.wxxm.config.WxxmDevProperties;
import com.wxxm.mapper.SysUserMapper;
import com.wxxm.service.DevCredentialService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** T-P112 七道闸门中的纯闸门测试（不连库）。 */
class DevCredentialGuardTest {

    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AuditRecorder audit = mock(AuditRecorder.class);

    private DevCredentialService service(Environment env, boolean enabled, String expectedDb) {
        WxxmDevProperties props = new WxxmDevProperties();
        props.setEnabled(enabled);
        props.setExpectedDatabase(expectedDb);
        return new DevCredentialService(userMapper, jdbcTemplate, encoder, env, props, audit);
    }

    private static Environment env(boolean prodActive) {
        Environment env = mock(Environment.class);
        when(env.acceptsProfiles(any(Profiles.class))).thenReturn(prodActive);
        return env;
    }

    @Test
    @DisplayName("prod profile 活跃 -> 拒绝（且不触库）")
    void shouldRefuseOnProdProfile() {
        DevCredentialService svc = service(env(true), true, "wxxm_test");
        assertThatThrownBy(() -> svc.provision(List.of("admin"), "DevOnly#2026abc"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prod");
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("未显式启用 -> 拒绝（默认关闭）")
    void shouldRefuseWhenDisabled() {
        DevCredentialService svc = service(env(false), false, "wxxm_test");
        assertThatThrownBy(() -> svc.provision(List.of("admin"), "DevOnly#2026abc"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未启用");
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("目标库不是允许的库 -> 拒绝（不写入）")
    void shouldRefuseOnWrongDatabase() {
        when(jdbcTemplate.queryForObject(anyString(), eq(String.class))).thenReturn("lims");
        DevCredentialService svc = service(env(false), true, "wxxm_test");
        assertThatThrownBy(() -> svc.provision(List.of("admin"), "DevOnly#2026abc"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("lims");
        verifyNoInteractions(userMapper);
    }

    @Test
    @DisplayName("占位口令 CHANGE_ME -> 拒绝，且不触库")
    void shouldRefusePlaceholderPassword() {
        DevCredentialService svc = service(env(false), true, "wxxm_test");
        assertThatThrownBy(() -> svc.provision(List.of("admin"), "CHANGE_ME"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbcTemplate);
    }
}
