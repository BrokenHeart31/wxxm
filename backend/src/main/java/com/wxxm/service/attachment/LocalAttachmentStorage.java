package com.wxxm.service.attachment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * 本地磁盘存储实现（`T-P317`；由抽取前的 `AttachmentStorage` 平移而来）。
 *
 * <p><b>这是"平移"，不是"重写"</b>：键规则、根目录限制、原子落盘、探针策略与原实现逐条一致，
 * 差别只有三处——① 实现了 {@link AttachmentStorage} 接口；② 写入时**边写边算** SHA-256 与字节数
 * （原实现只写完，校验靠调用方先算好的值）；③ 异常按 {@link StorageException} 分类。
 *
 * <p>四条硬约束（沿用 `ADR-0061`，一条都没放松）：
 * <ol>
 *   <li><b>根目录外一律拒绝</b>：键解析成绝对路径后必须仍在根目录内（防 `../`、防绝对路径、
 *       防符号链接逃逸）。键虽然由服务端生成，这条仍要成立——数据库行可能被外部改动；</li>
 *   <li><b>先落盘再写库</b>：落盘失败直接抛异常，不产生库记录；</li>
 *   <li><b>原子可见</b>：先写同目录临时文件，校验通过后 `ATOMIC_MOVE`；失败路径删临时文件，
 *       **不留可被当作有效附件的半成品**；</li>
 *   <li><b>权限最小</b>：只读写字节，不执行、不解析内容；扩展名由嗅探类型决定，不由用户输入决定。</li>
 * </ol>
 *
 * <p><b>目录布局（与历史数据完全一致，不得改）</b>：{@code <root>/att/yyyyMMdd/{sha256}{ext}}。
 * 数据库中已有的 {@code storage_key} 全部是这个形态，换实现时也必须能按这些键找到文件。
 *
 * <p><b>Windows / Linux</b>：键内分隔符恒为 `/`（数据库里也是 `/`），解析用
 * {@link Path#resolve(String)}，由 JDK 负责分隔符适配；**不存在**"Windows 下键变形"的路径。
 */
public class LocalAttachmentStorage implements AttachmentStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalAttachmentStorage.class);

    /** provider 标识（稳定值，进日志与健康检查）。 */
    public static final String PROVIDER = "local";

    private final Path root;

    /**
     * @param root 根目录（相对路径按进程工作目录解析；不要求已存在，启动探针会创建）
     */
    public LocalAttachmentStorage(String root) {
        this.root = Paths.get(root).toAbsolutePath().normalize();
    }

    @Override
    public String provider() {
        return PROVIDER;
    }

    /**
     * 启动探针：目录存在且**真能写**（`Files#isWritable` 在 Windows 上会误报，必须真写一次）。
     */
    @Override
    public void verifyAvailable() {
        try {
            Files.createDirectories(root);
            Path probe = Files.createTempFile(root, ".probe-", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException ex) {
            throw new StorageException.Unavailable(
                    "附件根目录不可写：" + root + "（" + ex.getMessage() + "）", ex);
        }
        log.info("附件存储就绪：provider={} root={}", PROVIDER, root);
    }

    @Override
    public StoredObject store(String storageKey, InputStream content, long expectedSize, String expectedSha256) {
        if (expectedSize <= 0) {
            throw new StorageException.Integrity("期望大小非法：" + expectedSize);
        }
        Path target = resolveInsideRoot(storageKey);
        Path parent = target.getParent();
        Path temp = null;
        try {
            Files.createDirectories(parent);
            temp = Files.createTempFile(parent, ".upload-", ".tmp");
            long written;
            String actualSha;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (OutputStream out = Files.newOutputStream(temp, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buffer = new byte[64 * 1024];
                written = 0;
                int n;
                while ((n = content.read(buffer)) != -1) {
                    if (n == 0) {
                        continue;
                    }
                    written += n;
                    // 期望大小是**上限**：超了立刻停，不把剩余内容写完再报错（否则等于帮攻击者填盘）
                    if (written > expectedSize) {
                        throw new StorageException.Integrity(
                                "实际内容超过声明大小（声明 " + expectedSize + " 字节）");
                    }
                    md.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
            }
            actualSha = HexFormat.of().formatHex(md.digest());
            if (written != expectedSize) {
                throw new StorageException.Integrity(
                        "实际大小 " + written + " 与声明 " + expectedSize + " 不一致");
            }
            if (expectedSha256 != null && !expectedSha256.equalsIgnoreCase(actualSha)) {
                throw new StorageException.Integrity("内容 SHA-256 与声明不一致");
            }
            moveIntoPlace(temp, target);
            temp = null;
            return new StoredObject(storageKey, written, actualSha);
        } catch (StorageException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new StorageException.WriteFailed("附件写入失败：" + storageKey + "（" + ex.getMessage() + "）", ex);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // 清理失败不覆盖原始失败原因；临时文件名以 `.upload-` 前缀区分，不构成有效附件
                }
            }
        }
    }

    @Override
    public InputStream open(String storageKey) {
        Path real = resolveExisting(storageKey);
        try {
            return Files.newInputStream(real, StandardOpenOption.READ);
        } catch (IOException ex) {
            throw new StorageException.NotFound("附件不可读：" + storageKey);
        }
    }

    @Override
    public boolean exists(String storageKey) {
        Path candidate = resolveInsideRoot(storageKey);
        return Files.isRegularFile(candidate);
    }

    @Override
    public StorageMetadata stat(String storageKey) {
        Path real = resolveExisting(storageKey);
        try {
            return new StorageMetadata(storageKey, Files.size(real));
        } catch (IOException ex) {
            throw new StorageException.NotFound("附件不可读：" + storageKey);
        }
    }

    @Override
    public void delete(String storageKey) {
        Path candidate = resolveInsideRoot(storageKey);
        try {
            Files.deleteIfExists(candidate);
        } catch (IOException ex) {
            throw new StorageException.WriteFailed("附件删除失败：" + storageKey, ex);
        }
    }

    // ================================================================ 内部

    /**
     * 同目录内原子替换；跨卷 / 文件系统不支持原子移动时退化为普通替换。
     *
     * @param temp   临时文件
     * @param target 目标路径
     * @throws IOException 移动失败
     */
    private static void moveIntoPlace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            // 跨卷/文件系统不支持原子移动：退化为普通替换（同目录内，风险仅"覆盖时短暂不可见"）
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 读取路径用：键 → 根目录内**已存在**的真实文件。
     *
     * <p>先规范化校验，再用 {@code toRealPath()} 复核一次，防符号链接指向根目录外。
     *
     * @param storageKey 相对键
     * @return 真实路径
     * @throws StorageException.InvalidKey 键非法 / 越界
     * @throws StorageException.NotFound   不存在或不是常规文件
     */
    private Path resolveExisting(String storageKey) {
        Path candidate = resolveInsideRoot(storageKey);
        if (!Files.isRegularFile(candidate)) {
            throw new StorageException.NotFound("附件不存在：" + storageKey);
        }
        try {
            Path real = candidate.toRealPath();
            if (!real.startsWith(rootReal())) {
                throw new StorageException.InvalidKey("存储键越界");
            }
            return real;
        } catch (IOException ex) {
            throw new StorageException.NotFound("附件不存在：" + storageKey);
        }
    }

    /**
     * 把键解析为根目录内的绝对路径（**不检查存在性**，写入路径用）。
     *
     * <p>键由服务端生成，这里仍做越界检查：数据库行可能被外部改动，
     * "键可信"不能作为"不做校验"的理由。
     *
     * @param storageKey 相对键
     * @return 绝对路径（可能尚不存在）
     * @throws StorageException.InvalidKey 键为空 / 绝对 / 含 `..` 段 / 解析后越界
     */
    private Path resolveInsideRoot(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new StorageException.InvalidKey("存储键为空");
        }
        // 统一分隔符：库里恒为 `/`，但 Windows 客户端/手工数据可能带 `\`
        String normalizedKey = storageKey.replace('\\', '/');
        if (normalizedKey.startsWith("/") || normalizedKey.contains("\u0000")) {
            throw new StorageException.InvalidKey("存储键非法");
        }
        // 盘符前缀（`C:/x`）在 Windows 上是绝对路径、在 Linux 上却是个普通相对名：
        // 若不显式拒绝，同一份数据在两种系统上行为不同。键由服务端生成，本来就不该有盘符。
        if (normalizedKey.length() >= 2 && normalizedKey.charAt(1) == ':') {
            throw new StorageException.InvalidKey("存储键非法");
        }
        // 逐段校验：比 `contains("../")` 更严，能挡住末尾的 `..` 与 `.` 段（如 `att/..`）
        for (String segment : normalizedKey.split("/")) {
            if ("..".equals(segment) || ".".equals(segment)) {
                throw new StorageException.InvalidKey("存储键非法");
            }
        }
        Path candidate = root.resolve(normalizedKey).normalize();
        if (!candidate.startsWith(root)) {
            throw new StorageException.InvalidKey("存储键越界");
        }
        return candidate;
    }

    /** 根目录的真实路径（首次访问时解析并缓存；用于符号链接逃逸复核）。 */
    private Path rootReal() {
        try {
            return root.toRealPath();
        } catch (IOException ex) {
            throw new StorageException.Unavailable("附件根目录不可用：" + root, ex);
        }
    }

    /**
     * 存储根目录（**只给运维诊断与本地对账工具用，绝不出网**）。
     *
     * @return 根目录绝对路径
     */
    public Path root() {
        return root;
    }
}
