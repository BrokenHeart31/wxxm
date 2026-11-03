package com.wxxm.unit;

import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.LocalAttachmentStorage;
import com.wxxm.service.attachment.StorageException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link LocalAttachmentStorage} 的契约实现 + **本地实现专属**的边界用例。
 *
 * <p>契约部分继承 {@link AbstractAttachmentStorageContract}（15 项，未来 MinIO/S3 复用同一套）；
 * 本地专属部分只测"本地文件系统才有的东西"：目录布局、临时文件残留、符号链接逃逸、错误消息不含绝对路径。
 *
 * <p>目录布局那条不是为了好看：`e2e/security-attachments.spec.ts` 与
 * `tools/verify-attachments.sh` 都按 `<root>/att/yyyyMMdd/{sha256}{ext}` 定位文件，
 * 布局一变，对账与"文件被移走"用例会同时失效。
 */
@DisplayName("T-P317 LocalStorageProvider")
class LocalAttachmentStorageContractTest extends AbstractAttachmentStorageContract {

    @Override
    protected AttachmentStorage newStorage(Path root) {
        return new LocalAttachmentStorage(root.toString());
    }

    @Override
    protected String providerUnderTest() {
        return "local";
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    @DisplayName("目录布局与历史完全一致：<root>/att/yyyyMMdd/{sha256}{ext}")
    void shouldKeepLegacyDirectoryLayout(@TempDir Path root) throws IOException {
        LocalAttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        storage.verifyAvailable();
        byte[] content = "legacy-layout".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String key = "att/20261103/" + sha256(content) + ".png";

        storage.store(key, new ByteArrayInputStream(content), content.length, sha256(content));

        Path expected = root.resolve("att").resolve("20261103").resolve(sha256(content) + ".png");
        assertThat(Files.isRegularFile(expected)).as("必须落在与历史一致的位置：%s", expected).isTrue();
        assertThat(Files.size(expected)).isEqualTo(content.length);
    }

    @Test
    @DisplayName("写入成功后不残留 .upload- 临时文件")
    void shouldNotLeaveTempFiles(@TempDir Path root) throws IOException {
        LocalAttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        storage.verifyAvailable();
        byte[] content = "no-temp".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String key = "att/20261103/" + sha256(content) + ".png";

        storage.store(key, new ByteArrayInputStream(content), content.length, sha256(content));

        try (Stream<Path> files = Files.walk(root)) {
            List<Path> temps = files.filter(p -> p.getFileName().toString().startsWith(".upload-"))
                    .filter(p -> !p.getFileName().toString().equals(".upload-"))
                    .toList();
            assertThat(temps).as("临时文件必须清理").isEmpty();
        }
    }

    @Test
    @DisplayName("写入失败后同样不残留 .upload- 临时文件（半成品不得落成有效附件）")
    void shouldNotLeaveTempFilesAfterFailure(@TempDir Path root) throws IOException {
        LocalAttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        storage.verifyAvailable();
        byte[] content = "hash-mismatch".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String key = "att/20261103/" + sha256(content) + ".png";

        assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(content), content.length,
                "0".repeat(64)))
                .isInstanceOf(StorageException.Integrity.class);

        try (Stream<Path> files = Files.walk(root)) {
            List<Path> leftovers = files.filter(p -> p.getFileName().toString().startsWith(".upload-")).toList();
            assertThat(leftovers).as("失败路径必须清理临时文件").isEmpty();
        }
        assertThat(Files.exists(root.resolve("att").resolve("20261103").resolve(sha256(content) + ".png")))
                .as("不得留下可被当作有效附件的对象").isFalse();
    }

    @Test
    @DisplayName("错误消息不含绝对路径（异常会进日志，也可能被上层拼进响应消息）")
    void shouldNotLeakAbsolutePathInMessages(@TempDir Path root) {
        LocalAttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        storage.verifyAvailable();
        String key = "att/20260101/" + "a".repeat(64) + ".png";

        assertThatThrownBy(() -> storage.open(key))
                .isInstanceOf(StorageException.NotFound.class)
                .hasMessageNotContaining(root.toString())
                .hasMessageNotContaining(":\\");
    }

    @Test
    @DisplayName("符号链接逃逸：指向根目录外的链接必须被拒（能建链接的平台才跑）")
    void shouldRejectSymlinkEscape(@TempDir Path root) throws IOException {
        Path outside = Files.createTempDirectory("wxxm-outside-");
        Path secret = outside.resolve("secret.txt");
        Files.writeString(secret, "outside");
        Path link = root.resolve("att").resolve("link.txt");
        try {
            Files.createDirectories(link.getParent());
            Files.createSymbolicLink(link, secret);
        } catch (IOException | UnsupportedOperationException ex) {
            Assumptions.assumeTrue(false, "当前平台/权限不支持符号链接，跳过：" + ex.getMessage());
        }

        LocalAttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        storage.verifyAvailable();

        assertThatThrownBy(() -> storage.open("att/link.txt"))
                .isInstanceOf(StorageException.InvalidKey.class);
    }

    @Test
    @DisplayName("根目录不可用时探针失败关闭，不降级为运行期成片 500")
    void shouldFailFastWhenRootIsNotUsable(@TempDir Path root) throws IOException {
        Path fileAsRoot = root.resolve("not-a-dir");
        Files.writeString(fileAsRoot, "x");
        LocalAttachmentStorage storage = new LocalAttachmentStorage(fileAsRoot.toString());

        assertThatThrownBy(storage::verifyAvailable)
                .isInstanceOf(StorageException.Unavailable.class);
    }
}
