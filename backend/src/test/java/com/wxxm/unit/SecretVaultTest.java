package com.wxxm.unit;

import com.wxxm.common.secret.SecretException;
import com.wxxm.common.secret.SecretVault;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 密钥保险箱（`ROUND-2` / 三 / `ADR-0088`）。
 *
 * <p>这一组断言守的是"密钥只写不读"的边界：
 * <ol>
 *   <li>密文能解回原文（否则保存完就用不了）；</li>
 *   <li>换个密钥名就解不开（AAD 绑定，防止密文被挪用到别的名字下）；</li>
 *   <li>改一个字节就解不开（GCM 完整性）；</li>
 *   <li>掩码不足以还原原文。</li>
 * </ol>
 */
class SecretVaultTest {

    private static final String MASTER = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private SecretVault vault(Path dir) {
        return new SecretVault(MASTER, dir.resolve("master.key").toString());
    }

    @Test
    @DisplayName("加密后能解回原文，且密文不含明文片段")
    void roundTrip(@TempDir Path dir) {
        SecretVault vault = vault(dir);
        String plain = "sk-abcdef0123456789abcdef0123456789";

        String cipher = vault.encrypt("ai.deepseek.api-key", plain);

        assertThat(cipher).startsWith("v1:");
        assertThat(cipher).doesNotContain(plain);
        assertThat(vault.decrypt("ai.deepseek.api-key", cipher)).isEqualTo(plain);
    }

    @Test
    @DisplayName("同一明文两次加密得到不同密文（随机 IV）")
    void randomIv(@TempDir Path dir) {
        SecretVault vault = vault(dir);
        String a = vault.encrypt("k", "same-secret-value");
        String b = vault.encrypt("k", "same-secret-value");
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    @DisplayName("换个密钥名解不开（AAD 绑定）")
    void aadBinding(@TempDir Path dir) {
        SecretVault vault = vault(dir);
        String cipher = vault.encrypt("ai.deepseek.api-key", "sk-secret");

        assertThatThrownBy(() -> vault.decrypt("ai.other.api-key", cipher))
                .isInstanceOf(SecretException.class)
                .hasMessageContaining("请重新填写 API Key");
    }

    @Test
    @DisplayName("密文被改动一个字符即解密失败（GCM 完整性）")
    void tamperDetected(@TempDir Path dir) {
        SecretVault vault = vault(dir);
        String cipher = vault.encrypt("k", "sk-secret");
        char last = cipher.charAt(cipher.length() - 1);
        String tampered = cipher.substring(0, cipher.length() - 1) + (last == 'A' ? 'B' : 'A');

        assertThatThrownBy(() -> vault.decrypt("k", tampered)).isInstanceOf(SecretException.class);
    }

    @Test
    @DisplayName("主密钥更换后旧密文不可解，且不返回空串冒充未配置")
    void masterKeyChanged(@TempDir Path dir) {
        SecretVault first = vault(dir);
        String cipher = first.encrypt("k", "sk-secret");
        SecretVault second = new SecretVault(
                Base64.getEncoder().encodeToString("ffffffffffffffffffffffffffffffff".getBytes()),
                dir.resolve("other.key").toString());

        assertThatThrownBy(() -> second.decrypt("k", cipher)).isInstanceOf(SecretException.class);
    }

    @Test
    @DisplayName("掩码只暴露首尾各 4 位，不能拼回原文")
    void hintMasking(@TempDir Path dir) {
        SecretVault vault = vault(dir);
        String plain = "sk-1234567890abcdef";

        String hint = vault.hintOf(plain);

        assertThat(hint).isEqualTo("sk-1…cdef");
        assertThat(hint).doesNotContain("234567890ab");
        assertThat(vault.hintOf("short")).isEqualTo("…");
        assertThat(vault.hintOf(null)).isNull();
    }

    @Test
    @DisplayName("空明文拒绝加密（不允许存一个空密钥）")
    void rejectEmpty(@TempDir Path dir) {
        SecretVault vault = vault(dir);
        assertThatThrownBy(() -> vault.encrypt("k", "  ")).isInstanceOf(IllegalArgumentException.class);
    }
}
