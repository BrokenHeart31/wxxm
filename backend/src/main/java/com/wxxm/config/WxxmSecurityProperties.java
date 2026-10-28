package com.wxxm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 安全相关配置（wxxm.security.*）。密钥只从环境变量注入，**不落仓库**。 */
@ConfigurationProperties(prefix = "wxxm.security")
public class WxxmSecurityProperties {

    /** HS256 密钥（>= 32 字节）。环境变量 WXXM_JWT_SECRET。 */
    private String jwtSecret;
    /** access token 有效期（秒），契约 30 分钟。 */
    private long accessTtlSeconds = 1800L;
    /** refresh token 有效期（秒），契约 7 天。 */
    private long refreshTtlSeconds = 604800L;

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public long getAccessTtlSeconds() {
        return accessTtlSeconds;
    }

    public void setAccessTtlSeconds(long accessTtlSeconds) {
        this.accessTtlSeconds = accessTtlSeconds;
    }

    public long getRefreshTtlSeconds() {
        return refreshTtlSeconds;
    }

    public void setRefreshTtlSeconds(long refreshTtlSeconds) {
        this.refreshTtlSeconds = refreshTtlSeconds;
    }
}
