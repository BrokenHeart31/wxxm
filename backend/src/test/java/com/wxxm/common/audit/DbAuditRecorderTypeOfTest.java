package com.wxxm.common.audit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 审计目标类型映射（`P1-1`）。
 *
 * <p>被修复的缺陷：`typeOf` 只取一级前缀，`case "sys" -> "CONFIG"`，
 * 导致 `sys.user.*` / `sys.role.*` / `sys.branch.*` 全被记成 `CONFIG`，
 * 审计页按"账号/角色/网点"筛选恒为 0。
 *
 * <p>本类锁定两件事：
 * <ol>
 *   <li>**每个真实存在的动作码**都有明确归属（不是"落进某个大类"）；</li>
 *   <li>未知动作码归 `UNKNOWN`，而不是被悄悄算进 `CONFIG` 之类的桶里。</li>
 * </ol>
 */
@DisplayName("P1-1 审计 target_type 分类")
class DbAuditRecorderTypeOfTest {

    @Test
    @DisplayName("sys.user.* 归 USER（不是 CONFIG）")
    void mapsUserActions() {
        assertThat(DbAuditRecorder.typeOf("sys.user.create")).isEqualTo("USER");
        assertThat(DbAuditRecorder.typeOf("sys.user.update")).isEqualTo("USER");
        assertThat(DbAuditRecorder.typeOf("sys.user.roles")).isEqualTo("USER");
        assertThat(DbAuditRecorder.typeOf("sys.user.status")).isEqualTo("USER");
        assertThat(DbAuditRecorder.typeOf("sys.user.password_reset")).isEqualTo("USER");
        assertThat(DbAuditRecorder.typeOf("sys.user.revoke_sessions")).isEqualTo("USER");
    }

    @Test
    @DisplayName("sys.role / branch / config / audit 各自归类")
    void mapsAdminActions() {
        assertThat(DbAuditRecorder.typeOf("sys.role.permissions")).isEqualTo("ROLE");
        assertThat(DbAuditRecorder.typeOf("sys.branch.create")).isEqualTo("BRANCH");
        assertThat(DbAuditRecorder.typeOf("sys.branch.rename")).isEqualTo("BRANCH");
        assertThat(DbAuditRecorder.typeOf("sys.branch.status")).isEqualTo("BRANCH");
        assertThat(DbAuditRecorder.typeOf("sys.config.update")).isEqualTo("CONFIG");
        assertThat(DbAuditRecorder.typeOf("sys.config.rollback")).isEqualTo("CONFIG");
        assertThat(DbAuditRecorder.typeOf("sys.audit.export")).isEqualTo("AUDIT");
    }

    @Test
    @DisplayName("auth.* 归 SESSION；非认证/非系统动作归 UNKNOWN")
    void mapsNonSystemActions() {
        assertThat(DbAuditRecorder.typeOf("auth.login")).isEqualTo("SESSION");
        assertThat(DbAuditRecorder.typeOf("auth.logout")).isEqualTo("SESSION");
        assertThat(DbAuditRecorder.typeOf("auth.refresh")).isEqualTo("SESSION");
        // 未登记/无命名空间的动作不能被塞进任何业务大类
        assertThat(DbAuditRecorder.typeOf("dev.provision.password")).isEqualTo("UNKNOWN");
        assertThat(DbAuditRecorder.typeOf("weird")).isEqualTo("UNKNOWN");
        assertThat(DbAuditRecorder.typeOf("sys.unknown.action")).isEqualTo("UNKNOWN");
        assertThat(DbAuditRecorder.typeOf(null)).isNull();
    }

    @Test
    @DisplayName("同一前缀下的不同实体不得混为一类（P1-1 的回归点）")
    void doesNotCollapseDifferentEntities() {
        assertThat(DbAuditRecorder.typeOf("sys.user.create"))
                .isNotEqualTo(DbAuditRecorder.typeOf("sys.config.update"));
        assertThat(DbAuditRecorder.typeOf("sys.role.permissions"))
                .isNotEqualTo(DbAuditRecorder.typeOf("sys.branch.create"));
    }
}
