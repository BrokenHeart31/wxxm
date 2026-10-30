package com.wxxm.unit;

import com.wxxm.common.exception.BadRequestException;
import com.wxxm.service.attachment.FileSignature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 附件校验纯函数测试（`T-P310`）。
 *
 * <p>覆盖"攻击面"而不是"快乐路径"：伪造类型、超限、路径穿越文件名、双向覆盖字符。
 * 这些判定必须是纯函数（不查库、不起 Spring），否则无法证明"拦截发生在写库之前"。
 */
class FileSignatureTest {

    /** 1×1 真实 PNG（仅用于取文件头，不参与解码）。 */
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private static final byte[] JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};
    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] WEBP = new byte[]{'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P'};
    private static final byte[] HTML = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

    @Test
    @DisplayName("四种白名单格式都能被正确嗅探")
    void shouldSniffWhitelistedTypes() {
        assertThat(FileSignature.sniff(PNG)).isEqualTo(FileSignature.Kind.PNG);
        assertThat(FileSignature.sniff(JPEG)).isEqualTo(FileSignature.Kind.JPEG);
        assertThat(FileSignature.sniff(PDF)).isEqualTo(FileSignature.Kind.PDF);
        assertThat(FileSignature.sniff(WEBP)).isEqualTo(FileSignature.Kind.WEBP);
    }

    @Test
    @DisplayName("HTML / 空内容一律拒绝，不做「大概像图片」的猜测")
    void shouldRejectNonWhitelistedContent() {
        assertThatThrownBy(() -> FileSignature.sniff(HTML)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FileSignature.sniff(new byte[]{1, 2})).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FileSignature.sniff(new byte[0])).isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("声明与内容不一致时拒绝（声明 PDF 实为 HTML）")
    void shouldRejectDeclaredMimeMismatch() {
        assertThatThrownBy(() -> FileSignature.requireDeclaredMatches("application/pdf", FileSignature.Kind.PNG))
                .isInstanceOf(BadRequestException.class);
        // 常见别名 image/jpg 归一化后应与 image/jpeg 一致
        FileSignature.requireDeclaredMatches("image/jpg", FileSignature.Kind.JPEG);
        // 带参数（charset）也只比较主类型
        FileSignature.requireDeclaredMatches("image/png; charset=binary", FileSignature.Kind.PNG);
        // 未声明不误伤
        FileSignature.requireDeclaredMatches(null, FileSignature.Kind.PDF);
        FileSignature.requireDeclaredMatches("  ", FileSignature.Kind.PDF);
    }

    @Test
    @DisplayName("尺寸边界：0 与超过 10MB 都在写库前拦掉")
    void shouldEnforceSizeBoundaries() {
        FileSignature.requireAllowedSize(1);
        FileSignature.requireAllowedSize(FileSignature.MAX_SIZE_BYTES);
        assertThatThrownBy(() -> FileSignature.requireAllowedSize(0)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FileSignature.requireAllowedSize(-1)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FileSignature.requireAllowedSize(FileSignature.MAX_SIZE_BYTES + 1))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("文件名消毒：去路径、去控制字符、超长保留扩展名")
    void shouldSanitizeFileName() {
        assertThat(FileSignature.sanitizeFileName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(FileSignature.sanitizeFileName("C:\\Windows\\win.ini")).isEqualTo("win.ini");
        assertThat(FileSignature.sanitizeFileName("a\u0000b.png")).isEqualTo("ab.png");
        // 双向覆盖字符（U+202E）可伪装扩展名，必须剥掉
        assertThat(FileSignature.sanitizeFileName("invoice\u202Etxt.exe")).isEqualTo("invoicetxt.exe");
        assertThat(FileSignature.sanitizeFileName(null)).isEqualTo("attachment");
        assertThat(FileSignature.sanitizeFileName("   ")).isEqualTo("attachment");
        assertThat(FileSignature.sanitizeFileName("..")).isEqualTo("attachment");

        String longName = "x".repeat(300) + ".png";
        String sanitized = FileSignature.sanitizeFileName(longName);
        assertThat(sanitized).hasSize(255).endsWith(".png");
    }

    @Test
    @DisplayName("存储键由日期 + 内容哈希 + 嗅探扩展名组成，不含用户文件名")
    void shouldBuildStorageKeyFromHash() {
        assertThat(FileSignature.storageKey("20261030", "a".repeat(64), FileSignature.Kind.PNG))
                .isEqualTo("att/20261030/" + "a".repeat(64) + ".png");
    }

    @Test
    @DisplayName("SHA-256 与已知向量一致")
    void shouldComputeSha256() {
        assertThat(com.wxxm.service.attachment.AttachmentStorage.sha256Hex("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
