package com.wxxm.it;

import com.wxxm.service.DevCredentialService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T-P112 开发口令置备的真库验收（wxxm_test，@Transactional 回滚）。
 *
 * <p>覆盖：合法账号可置备 / BCrypt 正确编码 / 幂等不产生重复行 / 占位口令被拒 / 不存在的账号不新建。
 * 口令为公开测试口令；执行摘要不含口令与哈希。
 */
@SpringBootTest(properties = {"wxxm.dev.provision.enabled=true"})
@ActiveProfiles("test")
@Transactional
@Tag("it")
@EnabledIfEnvironmentVariable(named = "DB_PASSWORD", matches = ".+", disabledReason = "未设置 DB_PASSWORD，跳过集成测试")
class DevProvisioningIT {

    private static final String TEST_PASSWORD = "ItTestPassw0rd!2026";

    @Autowired
    private DevCredentialService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder encoder;

    private void createFixture(long id, String username, String hash) {
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, real_name, branch_id, status, deleted_at,
                                      created_by, updated_by)
                VALUES (?, ?, ?, 'IT 置备账号', 1, 1, NULL, 'it', 'it')
                """, id, username, hash);
        Long roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE code = 'TECH'", Long.class);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id, created_by, updated_by) VALUES (?, ?, 'it', 'it')",
                id, roleId);
    }

    private String hashOf(String username) {
        return jdbc.queryForObject("SELECT password_hash FROM sys_user WHERE username = ?", String.class, username);
    }

    @Test
    @DisplayName("合法账号可置备：BCrypt(60) 保存且可校验；重复执行不产生重复用户/角色关联")
    void shouldProvisionAndBeIdempotent() {
        createFixture(9020L, "it_prov", "CHANGE_ME");

        DevCredentialService.ProvisionReport first = service.provision(List.of("it_prov"), TEST_PASSWORD);
        assertThat(first.totalRows()).isEqualTo(1);
        // 预期库跟随隔离 schema（P2-7）：写死 wxxm_test 会让本类在隔离库上必然失败
        assertThat(first.database())
                .isEqualTo(System.getenv().getOrDefault("WXXM_DB_NAME", "wxxm_it_local"));

        String hash1 = hashOf("it_prov");
        assertThat(hash1).isNotEqualTo("CHANGE_ME").startsWith("$2").hasSize(60);
        assertThat(encoder.matches(TEST_PASSWORD, hash1)).isTrue();
        assertThat(encoder.matches("WrongPassw0rd!", hash1)).isFalse();

        DevCredentialService.ProvisionReport second = service.provision(List.of("it_prov"), TEST_PASSWORD);
        assertThat(second.totalRows()).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'it_prov'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_user_role ur JOIN sys_user u ON u.id = ur.user_id
                 WHERE u.username = 'it_prov'
                """, Integer.class)).isEqualTo(1);
        assertThat(encoder.matches(TEST_PASSWORD, hashOf("it_prov"))).isTrue();
    }

    @Test
    @DisplayName("占位口令 CHANGE_ME 不得写入：拒绝且原值不变")
    void shouldRefusePlaceholderPassword() {
        createFixture(9021L, "it_prov2", "CHANGE_ME");

        assertThatThrownBy(() -> service.provision(List.of("it_prov2"), "CHANGE_ME"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(hashOf("it_prov2")).isEqualTo("CHANGE_ME");
    }

    @Test
    @DisplayName("不存在的账号：拒绝且不新建（种子行数不漂移）")
    void shouldNotCreateUnknownUser() {
        assertThatThrownBy(() -> service.provision(List.of("it_not_exist"), TEST_PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("it_not_exist");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'it_not_exist'", Integer.class))
                .isZero();
    }
}
