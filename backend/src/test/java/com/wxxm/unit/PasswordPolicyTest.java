package com.wxxm.unit;

import com.wxxm.service.PasswordPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 开发口令策略：占位值与弱口令必须被拒。 */
class PasswordPolicyTest {

    @Test
    @DisplayName("CHANGE_ME 占位值被拒（大小写不敏感）")
    void shouldRejectPlaceholder() {
        assertThatThrownBy(() -> PasswordPolicy.validate("CHANGE_ME")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate("change_me")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("过短 / 过长 / 空白被拒")
    void shouldRejectBadLength() {
        assertThatThrownBy(() -> PasswordPolicy.validate("short")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate("x".repeat(73))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("常见弱口令被拒")
    void shouldRejectCommonWeakPasswords() {
        assertThatThrownBy(() -> PasswordPolicy.validate("password")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PasswordPolicy.validate("12345678")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("合规口令通过")
    void shouldAcceptStrongPassword() {
        assertThatCode(() -> PasswordPolicy.validate("DevOnly#2026abc")).doesNotThrowAnyException();
    }
}
