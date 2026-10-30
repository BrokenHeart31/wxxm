package com.wxxm.service.attachment;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * 本地磁盘附件存储（首版；`ADR-0061`）。
 *
 * <p>四条硬约束：
 * <ol>
 *   <li>**根目录外一律拒绝**：{@link #resolve} 把键解析成绝对路径后必须仍在根目录内（
 *       防 `../`、防符号链接逃逸）。键虽然由服务端生成，这条仍要成立——数据库行可能被外部改动；</li>
 *   <li>**先落盘再写库**：文件写入是幂等覆盖（同名同内容），落盘失败直接 `500`，不产生库记录；</li>
 *   <li>**原子可见**：先写临时文件再 `ATOMIC_MOVE`，避免读到半个文件；</li>
 *   <li>**权限最小**：只读/写字节，不执行、不解析内容；扩展名由嗅探类型决定，不由用户输入决定。</li>
 * </ol>
 *
 * <p>根目录来自 `wxxm.attachment.root`，默认 `_data/attachments`（已 gitignore）。
 * 启动时创建并做一次可写探测：**不可写就启动失败**，不让"上传全 500"拖到运行期才暴露。
 */
@Component
public class AttachmentStorage {

    private static final Logger log = LoggerFactory.getLogger(AttachmentStorage.class);

    private final Path root;

    public AttachmentStorage(@Value("${wxxm.attachment.root:_data/attachments}") String root) {
        this.root = Paths.get(root).toAbsolutePath().normalize();
    }

    /** 启动自检：目录存在且可写（不可写即失败，不降级）。 */
    @PostConstruct
    void verifyWritable() {
        try {
            Files.createDirectories(root);
            Path probe = Files.createTempFile(root, ".probe-", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException ex) {
            throw new IllegalStateException("附件根目录不可写：" + root + "（" + ex.getMessage() + "）", ex);
        }
        log.info("附件存储根目录就绪：{}", root);
    }

    /** 存储根目录（仅诊断用，不出网）。 */
    public Path root() {
        return root;
    }

    /**
     * 写入文件并返回实际落盘路径。
     *
     * @param storageKey 相对键（`att/yyyyMMdd/{sha256}.ext`）
     * @param in         内容流（由调用方关闭）
     * @return 绝对路径
     * @throws IOException 落盘失败（由服务层转 500）
     */
    public Path write(String storageKey, InputStream in) throws IOException {
        Path target = resolveInsideRoot(storageKey);
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
        try {
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                // 跨卷/文件系统不支持原子移动：退化为普通替换（同目录内，风险仅"覆盖时短暂不可见"）
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        return target;
    }

    /**
     * 按存储键定位**已存在**的文件（读取路径）。
     *
     * @param storageKey 相对键
     * @return 绝对路径
     * @throws IOException 键非法（越界）或文件不存在
     */
    public Path resolve(String storageKey) throws IOException {
        Path candidate = resolveInsideRoot(storageKey);
        if (!Files.isRegularFile(candidate)) {
            throw new IOException("文件不存在：" + storageKey.replace('\\', '/'));
        }
        // 再校验一次真实路径（防符号链接指向根目录外）
        Path real = candidate.toRealPath();
        if (!real.startsWith(root.toRealPath())) {
            throw new IOException("存储键越界");
        }
        return real;
    }

    /**
     * 把键解析为根目录内的绝对路径（**不检查存在性**，写入路径用）。
     *
     * <p>键由服务端生成，这里仍做越界检查：数据库行可能被外部改动，
     * "键可信"不能作为"不做校验"的理由。
     *
     * @param storageKey 相对键
     * @return 绝对路径（可能尚不存在）
     * @throws IOException 键为空或以 `/` 开头或含 `..`
     */
    private Path resolveInsideRoot(String storageKey) throws IOException {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IOException("存储键为空");
        }
        String normalizedKey = storageKey.replace('\\', '/');
        if (normalizedKey.startsWith("/") || normalizedKey.contains("../") || normalizedKey.contains("./")) {
            throw new IOException("存储键非法");
        }
        Path candidate = root.resolve(normalizedKey).normalize();
        if (!candidate.startsWith(root)) {
            throw new IOException("存储键越界");
        }
        return candidate;
    }

    /** 小写 hex 的 SHA-256（与 `attachment.sha256` 同口径）。 */
    public static String sha256Hex(byte[] bytes) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }
}
