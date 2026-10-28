package com.wxxm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 开发期口令置备配置（wxxm.dev.provision.*，T-P112）。默认关闭。 */
@ConfigurationProperties(prefix = "wxxm.dev.provision")
public class WxxmDevProperties {

    /** 是否允许执行开发账号置备；默认 false（未显式启用 = 不可执行）。 */
    private boolean enabled = false;
    /** 允许被置备的目标库名；必须与 SELECT DATABASE() 完全一致，否则中止。 */
    private String expectedDatabase = "wxxm_test";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getExpectedDatabase() {
        return expectedDatabase;
    }

    public void setExpectedDatabase(String expectedDatabase) {
        this.expectedDatabase = expectedDatabase;
    }
}
