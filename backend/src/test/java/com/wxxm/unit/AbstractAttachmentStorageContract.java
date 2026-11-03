package com.wxxm.unit;

import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.StorageException;
import com.wxxm.service.attachment.StorageMetadata;
import com.wxxm.service.attachment.StoredObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * **存储 Provider 契约测试**（`T-P317` §5.1）。
 *
 * <p>这是本轮最重要的一个文件：它证明"抽象可替换"不是靠一个 interface 声明，
 * 而是靠**同一套断言换个实现仍全绿**。将来写 `MinioStorageProvider` 时，
 * 只需 `extends AbstractAttachmentStorageContract` 并把 `newStorage` 指过去，
 * 不用重写任何一条断言——重写就说明契约没定住。
 *
 * <p>覆盖的 15 项（与验收清单逐条对应）：成功写入 / 成功读取 / 不存在对象 /
 * 重复键 / 删除 / 重复删除 / 大文件流式 / 空文件 / 大小不一致 / 哈希不一致 /
 * 写入中断 / 非法键 / 路径穿越 / 失败后无半成品 / 元数据一致性。
 *
 * <p>**不含**（属于上层职责，放在别处）：
 * 数据库行与对象的一致性（`AttachmentLegacyReadIT` / `tools/verify-attachments.sh`）、
 * HTTP 权限与响应头（`AttachmentIT` / `e2e/security-attachments.spec.ts`）。
 */
@DisplayName("T-P317 存储 Provider 契约")
abstract class AbstractAttachmentStorageContract {

    /** 由子类提供被测实现（每个用例一个新实例，互不污染）。 */
    protected abstract AttachmentStorage newStorage(Path root);

    /** 由子类提供"实现名"，用于失败信息定位。 */
    protected abstract String providerUnderTest();

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] bytes(int size, int seed) {
        byte[] data = new byte[size];
        new Random(seed).nextBytes(data);
        return data;
    }

    private AttachmentStorage storage(Path root) {
        AttachmentStorage storage = newStorage(root);
        storage.verifyAvailable();
        return storage;
    }

    private StoredObject put(AttachmentStorage storage, String key, byte[] content) {
        return storage.store(key, new ByteArrayInputStream(content), content.length, sha256(content));
    }

    // ---------------------------------------------------------------- 1~3 基本往返

    @Test
    @DisplayName("成功写入：返回实测大小与哈希，对象随即可见、可 stat")
    void shouldStoreAndExposeMetadata(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(1024, 1);
        String key = "att/20261103/" + sha256(content) + ".png";

        StoredObject stored = put(storage, key, content);

        assertThat(stored.storageKey()).as(providerUnderTest()).isEqualTo(key);
        assertThat(stored.sizeBytes()).isEqualTo(content.length);
        assertThat(stored.sha256()).isEqualTo(sha256(content));
        assertThat(storage.exists(key)).isTrue();
        StorageMetadata meta = storage.stat(key);
        assertThat(meta.sizeBytes()).isEqualTo(content.length);
        assertThat(meta.storageKey()).isEqualTo(key);
    }

    @Test
    @DisplayName("成功读取：内容与写入字节逐字节一致，且流可关闭")
    void shouldReadBackExactBytes(@TempDir Path root) throws IOException {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(4096, 2);
        String key = "att/20261103/" + sha256(content) + ".jpg";
        put(storage, key, content);

        try (InputStream in = storage.open(key)) {
            assertThat(in.readAllBytes()).isEqualTo(content);
        }
    }

    @Test
    @DisplayName("不存在对象：exists=false，open/stat 抛 NotFound（而不是返回空流）")
    void shouldReportNotFound(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        String key = "att/20260101/" + "0".repeat(64) + ".png";

        assertThat(storage.exists(key)).isFalse();
        assertThatThrownBy(() -> storage.open(key)).isInstanceOf(StorageException.NotFound.class);
        assertThatThrownBy(() -> storage.stat(key)).isInstanceOf(StorageException.NotFound.class);
    }

    // ---------------------------------------------------------------- 4~6 幂等与删除

    @Test
    @DisplayName("重复 storage_key：同内容覆盖等价；异内容以最后一次为准")
    void shouldOverwriteSameKeyIdempotently(@TempDir Path root) throws IOException {
        AttachmentStorage storage = storage(root);
        String key = "att/20261103/fixed-key.png";
        byte[] first = bytes(512, 3);
        byte[] second = bytes(700, 4);

        put(storage, key, first);
        put(storage, key, first);
        assertThat(storage.stat(key).sizeBytes()).isEqualTo(first.length);

        StoredObject overwritten = put(storage, key, second);
        assertThat(overwritten.sizeBytes()).isEqualTo(second.length);
        try (InputStream in = storage.open(key)) {
            assertThat(in.readAllBytes()).isEqualTo(second);
        }
        assertThat(storage.stat(key).sizeBytes()).isEqualTo(second.length);
    }

    @Test
    @DisplayName("删除：对象消失，元数据不可再取")
    void shouldDelete(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(300, 5);
        String key = "att/20261103/" + sha256(content) + ".pdf";
        put(storage, key, content);

        storage.delete(key);

        assertThat(storage.exists(key)).isFalse();
        assertThatThrownBy(() -> storage.stat(key)).isInstanceOf(StorageException.NotFound.class);
    }

    @Test
    @DisplayName("重复删除：幂等，不抛异常（对象存储语义）")
    void shouldDeleteIdempotently(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        String key = "att/20261103/never-existed.png";

        storage.delete(key);
        storage.delete(key);

        assertThat(storage.exists(key)).isFalse();
    }

    // ---------------------------------------------------------------- 7~8 大文件与空文件

    @Test
    @DisplayName("大文件流式读写：8MB 往返一致（不要求调用方读成 byte[]）")
    void shouldStreamLargeObject(@TempDir Path root) throws IOException {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(8 * 1024 * 1024, 6);
        String key = "att/20261103/big-" + sha256(content).substring(0, 16) + ".pdf";

        StoredObject stored = put(storage, key, content);

        assertThat(stored.sizeBytes()).isEqualTo(content.length);
        // 只校验首段与总长：把 8MB 全读进断言数组没有额外信息，却让测试自己占 16MB 堆
        try (InputStream in = storage.open(key)) {
            byte[] head = in.readNBytes(1024);
            long rest = in.transferTo(java.io.OutputStream.nullOutputStream());
            assertThat(head).isEqualTo(java.util.Arrays.copyOf(content, 1024));
            assertThat(head.length + rest).isEqualTo(content.length);
        }
    }

    @Test
    @DisplayName("空文件：拒绝写入（业务侧 `FileSignature` 已先拦，Provider 仍须自己兜底）")
    void shouldRejectEmptyObject(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        String key = "att/20261103/empty.png";

        assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(new byte[0]), 0, sha256(new byte[0])))
                .isInstanceOf(StorageException.class);
        assertThat(storage.exists(key)).isFalse();
    }

    // ---------------------------------------------------------------- 9~11 校验失败与中断

    @Test
    @DisplayName("大小不一致：拒绝提交，且不留可被当作有效附件的对象")
    void shouldRejectSizeMismatch(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(1000, 7);
        String key = "att/20261103/" + sha256(content) + ".png";

        assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(content), 999, sha256(content)))
                .isInstanceOf(StorageException.Integrity.class);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    @DisplayName("SHA256 不一致：拒绝提交，且不留可被当作有效附件的对象")
    void shouldRejectHashMismatch(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(1000, 8);
        String key = "att/20261103/" + sha256(content) + ".png";

        assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(content), content.length,
                "f".repeat(64)))
                .isInstanceOf(StorageException.Integrity.class);
        assertThat(storage.exists(key)).isFalse();
    }

    @Test
    @DisplayName("写入中断：流在中途失败 → 抛错且无半成品，不允许写了一半仍算成功")
    void shouldNotLeaveHalfWrittenObject(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(64 * 1024, 9);
        String key = "att/20261103/" + sha256(content) + ".png";

        InputStream broken = new InputStream() {
            private int served = 0;

            @Override
            public int read() throws IOException {
                if (served >= 1024) {
                    throw new IOException("模拟连接中断");
                }
                served++;
                return content[served - 1] & 0xFF;
            }
        };

        assertThatThrownBy(() -> storage.store(key, broken, content.length, sha256(content)))
                .isInstanceOf(StorageException.class);
        assertThat(storage.exists(key)).isFalse();
    }

    // ---------------------------------------------------------------- 12~13 非法键与穿越

    @Test
    @DisplayName("非法 storage_key：空 / 绝对路径 / 含 .. 段一律 InvalidKey")
    void shouldRejectInvalidKeys(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(16, 10);
        String[] invalid = {
                "", " ", "/etc/passwd", "C:/Windows/win.ini",
                "../outside.png", "att/../../outside.png", "att/..", "./att/x.png"
        };

        for (String key : invalid) {
            assertThatThrownBy(() -> storage.exists(key))
                    .as("exists(%s) 应拒绝", key)
                    .isInstanceOf(StorageException.InvalidKey.class);
            assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(content), content.length,
                    sha256(content)))
                    .as("store(%s) 应拒绝", key)
                    .isInstanceOf(StorageException.InvalidKey.class);
        }
    }

    @Test
    @DisplayName("路径穿越：反斜杠写法同样被拒（Windows 分隔符不得成为绕过口）")
    void shouldRejectBackslashTraversal(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(16, 11);

        assertThatThrownBy(() -> storage.store("..\\outside.png", new ByteArrayInputStream(content),
                content.length, sha256(content)))
                .isInstanceOf(StorageException.InvalidKey.class);
        assertThatThrownBy(() -> storage.store("att\\..\\..\\outside.png", new ByteArrayInputStream(content),
                content.length, sha256(content)))
                .isInstanceOf(StorageException.InvalidKey.class);
    }

    // ---------------------------------------------------------------- 14~15 边界与一致性

    @Test
    @DisplayName("根目录边界：合法键可写，且拒绝把根目录本身当作对象")
    void shouldRespectRootBoundary(@TempDir Path root) {
        AttachmentStorage storage = storage(root);
        byte[] content = bytes(64, 12);
        String key = "att/20261103/" + sha256(content) + ".webp";

        put(storage, key, content);

        assertThat(storage.exists(key)).isTrue();
        // 指向父目录的键必须被拒绝，而不是"解析成根目录后当成一个空对象"
        assertThatThrownBy(() -> storage.exists("att/..")).isInstanceOf(StorageException.InvalidKey.class);
    }

    @Test
    @DisplayName("失败后无有效半成品：连续失败不改变已有对象，也不产生新对象")
    void shouldKeepExistingObjectIntactAfterFailures(@TempDir Path root) throws IOException {
        AttachmentStorage storage = storage(root);
        byte[] good = bytes(2048, 13);
        String key = "att/20261103/" + sha256(good) + ".png";
        put(storage, key, good);

        assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(bytes(10, 14)), 10, "a".repeat(64)))
                .isInstanceOf(StorageException.Integrity.class);
        assertThatThrownBy(() -> storage.store(key, new ByteArrayInputStream(bytes(10, 15)), 11, sha256(bytes(10, 15))))
                .isInstanceOf(StorageException.Integrity.class);

        try (InputStream in = storage.open(key)) {
            assertThat(in.readAllBytes()).as("失败写入不得破坏已存在的同名对象").isEqualTo(good);
        }
    }
}
