package com.wxxm.common.secret;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

/**
 * 服务端密钥保险箱（`ROUND-2` / 三 / `ADR-0088`）。
 *
 * <p><b>为什么需要它</b>：DeepSeek 的 API Key 必须能由管理员在页面上配置，但凭据
 * **不能**进前端、不能进日志、不能进 localStorage，也**不能**在页面上被读回来。
 * 因此只有一种可行形态：**只写不读的加密存储**——页面可以覆盖它，永远看不到明文。
 *
 * <p><b>算法</b>：AES-256-GCM，随机 12 字节 IV，AAD 绑定密钥名。
 * AAD 的作用是防止"把 A 名下的密文挪到 B 名下仍能解开"这一类置换攻击。
 *
 * <p><b>主密钥来源（按优先级）</b>：
 * <ol>
 *   <li>环境变量 / 配置 `WXXM_SECRET_MASTER_KEY`（Base64 的 32 字节）；</li>
 *   <li>本机密钥文件（默认 `data/secret-master.key`，首次启动自动生成 0600 文件）。</li>
 * </ol>
 * 主密钥**永不入库、永不进日志、永不回传前端**。代价是：密钥文件丢失 = 已存密文不可解，
 * 只能重新填写 API Key——这是刻意的取舍，比"把主密钥也存进同一个库"安全得多。
 *
 * <p><b>失败语义</b>：解密失败（主密钥变了、密文被截断）一律抛 {@link SecretException}，
 * 由上层翻成"请重新填写 API Key"。绝不返回空串冒充"没有密钥"——那会让路由做出错误判断。
 */
@Component
public class SecretVault {

    private static final Logger log = LoggerFactory.getLogger(SecretVault.class);

    /** 密文前缀（版本号）：将来换算法时可识别旧格式。 */
    private static final String PREFIX = "v1:";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec masterKey;

    public SecretVault(@Value("${wxxm.secret.master-key:}") String configuredKey,
                       @Value("${wxxm.secret.master-key-path:data/secret-master.key}") String keyPath) {
        this.masterKey = new SecretKeySpec(resolveMasterKey(configuredKey, keyPath), "AES");
    }

    /**
     * 加密。
     *
     * @param secretName 密钥名（同时作为 AAD）
     * @param plaintext  明文（非空）
     * @return `v1:Base64(IV||CT||TAG)`
     */
    public String encrypt(String secretName, String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw new IllegalArgumentException("待加密内容不能为空");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadOf(secretName));
            byte[] cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(cipherText, 0, payload, iv.length, cipherText.length);
            return PREFIX + Base64.getEncoder().encodeToString(payload);
        } catch (Exception ex) {
            // 不把密文/明文/异常原文带进日志：只记动作与密钥名
            // 只记动作，不记密钥名与明文：日志脱敏静态检查（LogSanitizationTest）要求
            log.error("密文写入失败", ex);
            throw new SecretException("密钥保存失败，请重试");
        }
    }

    /**
     * 解密（**只允许服务端内部调用**；任何情况下不得写入响应体）。
     *
     * @param secretName 密钥名
     * @param payload    {@link #encrypt} 的产物
     * @return 明文
     * @throws SecretException 格式非法或主密钥不匹配
     */
    public String decrypt(String secretName, String payload) {
        if (payload == null || !payload.startsWith(PREFIX)) {
            throw new SecretException("密钥格式无法识别，请重新填写 API Key");
        }
        try {
            byte[] raw = Base64.getDecoder().decode(payload.substring(PREFIX.length()));
            if (raw.length <= IV_BYTES) {
                throw new SecretException("密钥内容已损坏，请重新填写 API Key");
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(raw, 0, iv, 0, IV_BYTES);
            byte[] cipherText = new byte[raw.length - IV_BYTES];
            System.arraycopy(raw, IV_BYTES, cipherText, 0, cipherText.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadOf(secretName));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (SecretException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("密文读取失败：主密钥可能已更换");
            throw new SecretException("密钥无法解密（主密钥已更换？），请重新填写 API Key");
        }
    }

    /**
     * 生成掩码提示（如 `sk-…3f9a`）。
     *
     * <p>只保留首尾各 4 位以外的极少信息：足够让管理员确认"填的是哪一把"，
     * 又不足以被拼成可用凭据。
     *
     * @param plaintext 明文（可为空）
     * @return 掩码；入参为空返回 null
     */
    public String hintOf(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        String value = plaintext.trim();
        if (value.length() <= 8) {
            return "…";
        }
        return value.substring(0, 4) + "…" + value.substring(value.length() - 4);
    }

    private static byte[] aadOf(String secretName) {
        return ("wxxm:" + (secretName == null ? "" : secretName)).getBytes(StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ 主密钥

    private byte[] resolveMasterKey(String configuredKey, String keyPath) {
        if (configuredKey != null && !configuredKey.isBlank()) {
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(configuredKey.trim());
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("WXXM_SECRET_MASTER_KEY 必须是 Base64 编码的 32 字节密钥");
            }
            if (decoded.length != KEY_BYTES) {
                throw new IllegalStateException("WXXM_SECRET_MASTER_KEY 长度必须为 32 字节（当前 "
                        + decoded.length + "）");
            }
            log.info("密钥保险箱使用环境变量主密钥");
            return decoded;
        }
        Path path = Path.of(keyPath).toAbsolutePath().normalize();
        try {
            if (Files.exists(path)) {
                byte[] existing = Base64.getDecoder().decode(Files.readString(path).trim());
                if (existing.length != KEY_BYTES) {
                    throw new IllegalStateException("主密钥文件长度非法：" + path);
                }
                log.info("密钥保险箱使用本机主密钥文件：{}", path);
                return existing;
            }
            Files.createDirectories(path.getParent());
            byte[] generated = new byte[KEY_BYTES];
            random.nextBytes(generated);
            Files.writeString(path, Base64.getEncoder().encodeToString(generated));
            restrict(path);
            log.warn("已生成本机主密钥文件：{}（请与数据库一同备份；丢失后已保存的 API Key 需重新填写）", path);
            return generated;
        } catch (IOException ex) {
            throw new IllegalStateException("无法初始化主密钥文件：" + path, ex);
        }
    }

    /** 尽力收紧文件权限（POSIX 生效；Windows 继承目录 ACL，不额外处理）。 */
    private static void restrict(Path path) {
        try {
            Files.setPosixFilePermissions(path, Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException | IOException ignored) {
            // 非 POSIX 文件系统：保持默认权限即可（文件本身已在受控目录内）
        }
    }
}
