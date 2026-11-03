package com.wxxm.it;

import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.LocalAttachmentStorage;
import com.wxxm.service.attachment.StorageException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * **历史附件兼容性**（`T-P317` §3.3）：抽象之后，旧 `storage_key` 必须仍能被找到、读出、校验一致。
 *
 * <p>这条用例存在的理由：`storage_key` 是**已经写进 383 行数据**的事实，
 * 抽接口最容易犯的错就是"顺手把键规则也改成新风格"，那样旧附件会静默 404 ——
 * 而 404 在业务上表现为"文件丢了"，不是"代码改了"。
 *
 * <p><b>已核实的键空间（`wxxm_test`，本轮查询）</b>：
 * <pre>
 *   att/...             380 行  应用生成（内容寻址）：att/yyyyMMdd/{sha256}{ext}
 *   demo/...              2 行  演示种子：demo/2026/10/{id}.png|.jpg
 *   p2demo/sign/...       1 行  演示签名：p2demo/sign/{id}（**连扩展名都没有**）
 * </pre>
 * 后 3 行即 `R59` 记录的"磁盘文件缺失"，所以这里**只断言键可解析（不是 InvalidKey）**，
 * 不断言文件存在——把既存缺陷当成新代码的失败来修，是混淆责任。
 */
@DisplayName("T-P317 历史附件兼容")
class AttachmentLegacyReadIT extends AbstractOrderItSupport {

    /** 采样数量：覆盖足够多的日期分段与扩展名，同时不把集成测试拖成几千次 IO。 */
    private static final int SAMPLE_SIZE = 12;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String sha256(InputStream in) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                md.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    @DisplayName("抽样旧附件：能按旧 storage_key 找到、读出，且 SHA256 与 size 与库一致")
    void shouldReadSampledLegacyAttachmentsWithMatchingHash() throws IOException {
        Path root = Path.of("_data/attachments");
        Assumptions.assumeTrue(Files.isDirectory(root),
                "本机没有 " + root.toAbsolutePath() + "（gitignored 的数据目录），跳过真实文件抽样");

        // 按 storage_key 去重再抽样：内容寻址会把 383 行压成十几个对象，
        // 直接按行抽样会反复命中同一份文件，"抽样验证"就成了自我安慰
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT MIN(id) AS id, storage_key, size_bytes, sha256 FROM attachment "
                        + "WHERE storage_key LIKE 'att/%' AND sha256 IS NOT NULL "
                        + "GROUP BY storage_key, size_bytes, sha256 "
                        + "ORDER BY id DESC LIMIT " + SAMPLE_SIZE);
        Assumptions.assumeFalse(rows.isEmpty(), "库里没有 att/ 形态的附件可供抽样");

        AttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        int verified = 0;
        for (Map<String, Object> row : rows) {
            String key = (String) row.get("storage_key");
            long expectedSize = ((Number) row.get("size_bytes")).longValue();
            String expectedSha = (String) row.get("sha256");

            assertThat(storage.exists(key)).as("旧键必须仍可定位：id=%s", row.get("id")).isTrue();
            assertThat(storage.stat(key).sizeBytes()).as("id=%s", row.get("id")).isEqualTo(expectedSize);
            try (InputStream in = storage.open(key)) {
                assertThat(sha256(in)).as("id=%s 内容哈希", row.get("id")).isEqualTo(expectedSha);
            }
            verified++;
        }
        assertThat(verified).as("至少验证一份，否则这条用例等于没跑").isGreaterThan(0);
    }

    @Test
    @DisplayName("历史键形态可解析：demo/ 与 p2demo/sign/ 不会被当成非法键（文件缺失是 R59，不是抽象引入）")
    void shouldStillResolveNonContentAddressedLegacyKeys() {
        Path root = Path.of("_data/attachments");
        Assumptions.assumeTrue(Files.isDirectory(root), "本机没有附件根目录，跳过");

        List<String> legacyKeys = jdbcTemplate.queryForList(
                "SELECT storage_key FROM attachment WHERE storage_key NOT LIKE 'att/%' ORDER BY id",
                String.class);
        Assumptions.assumeFalse(legacyKeys.isEmpty(), "库里没有非 att/ 形态的历史键");

        AttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        for (String key : legacyKeys) {
            // 关键区别：InvalidKey 说明"抽象层不认这个键"（回归），NotFound 说明"键认了但文件不在"（R59 既存）
            assertThatThrownBy(() -> storage.stat(key))
                    .as("历史键 %s 不得被判为非法键", key)
                    .isInstanceOf(StorageException.NotFound.class);
        }
    }

    @Test
    @DisplayName("非内容寻址的键（含子目录、无扩展名）在 provider 上可正常读写")
    void shouldSupportLegacyShapedKeysOnWritableRoot(@TempDir Path root) throws IOException {
        AttachmentStorage storage = new LocalAttachmentStorage(root.toString());
        storage.verifyAvailable();
        byte[] content = "legacy-shaped".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String sha;
        try {
            sha = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }

        for (String key : new String[]{
                "demo/2026/10/8800007.png",
                "p2demo/sign/143215",
                "att/20261030/" + sha + ".png"}) {
            storage.store(key, new java.io.ByteArrayInputStream(content), content.length, sha);
            try (InputStream in = storage.open(key)) {
                assertThat(in.readAllBytes()).as("key=%s", key).isEqualTo(content);
            }
        }

        // 根目录边界仍成立：历史形态不等于可以穿越
        assertThatThrownBy(() -> storage.stat("demo/../../etc/passwd"))
                .isInstanceOf(StorageException.InvalidKey.class);
    }
}
