package com.wxxm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 附件配置（`wxxm.attachment.*`；`T-P317`）。
 *
 * <p>只放"选哪个实现、根目录在哪"，不放凭据：本地实现不需要凭据，
 * 将来的对象存储实现（MinIO/S3）必须从环境变量取 key/secret，**不得**写进本类默认值。
 */
@ConfigurationProperties(prefix = "wxxm.attachment")
public class WxxmAttachmentProperties {

    /** 本地实现的存储根目录（`WXXM_ATTACHMENT_ROOT`）；不可写则启动失败。 */
    private String root = "_data/attachments";

    /** 存储实现选择。 */
    private final Storage storage = new Storage();

    public String getRoot() {
        return root;
    }

    public void setRoot(String root) {
        this.root = root;
    }

    public Storage getStorage() {
        return storage;
    }

    /** `wxxm.attachment.storage.*`。 */
    public static class Storage {

        /** 实现标识：当前只支持 `local`；未知值启动失败（**不静默回退**）。 */
        private String provider = "local";

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }
    }
}
