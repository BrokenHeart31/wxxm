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

    /** 病毒扫描配置（`T-P316` / `ADR-0069`）。 */
    private final Scan scan = new Scan();

    public String getRoot() {
        return root;
    }

    public void setRoot(String root) {
        this.root = root;
    }

    public Storage getStorage() {
        return storage;
    }

    public Scan getScan() {
        return scan;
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

    /**
     * `wxxm.attachment.scan.*`（`T-P316`）。
     *
     * <p>默认 `clamav`：**不配置也不会退化成"不扫描"**。开发/测试要显式改成 `fake`，
     * 且 `fake` 在 `prod` profile 下会被装配层拒绝（`ADR-0069` §6）。
     */
    public static class Scan {

        /** 扫描实现：`clamav`（默认）/ `fake`（仅开发测试）。未知值启动失败。 */
        private String provider = "clamav";

        private final Clamav clamav = new Clamav();

        private final Fake fake = new Fake();

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public Clamav getClamav() {
            return clamav;
        }

        public Fake getFake() {
            return fake;
        }
    }

    /** `wxxm.attachment.scan.clamav.*`。 */
    public static class Clamav {

        /** Unix domain socket 路径（优先；生产同机部署用它，避免任何 TCP 暴露面）。 */
        private String socket = "";

        /** TCP 主机（仅 socket 为空时使用；默认回环）。 */
        private String host = "127.0.0.1";

        /** TCP 端口（clamd 默认 3310）。 */
        private int port = 3310;

        /** 连接超时（毫秒）。 */
        private int connectTimeoutMs = 2000;

        /** 单次读超时（毫秒）。 */
        private int readTimeoutMs = 15000;

        /** 单次扫描整体上限（毫秒，含连接/发送/读取）。 */
        private int scanTimeoutMs = 30000;

        /** 病毒库最大允许天数（<=0 关闭检查；默认 7 天）。 */
        private int maxSignatureAgeDays = 7;

        /** 就绪探测是否验证 `StreamMaxLength` 覆盖上传上限。 */
        private boolean probeStreamLimit = true;

        /** 是否允许连接非回环 TCP 地址（默认 false）。 */
        private boolean allowRemoteTcp = false;

        public String getSocket() {
            return socket;
        }

        public void setSocket(String socket) {
            this.socket = socket;
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public int getScanTimeoutMs() {
            return scanTimeoutMs;
        }

        public void setScanTimeoutMs(int scanTimeoutMs) {
            this.scanTimeoutMs = scanTimeoutMs;
        }

        public int getMaxSignatureAgeDays() {
            return maxSignatureAgeDays;
        }

        public void setMaxSignatureAgeDays(int maxSignatureAgeDays) {
            this.maxSignatureAgeDays = maxSignatureAgeDays;
        }

        public boolean isProbeStreamLimit() {
            return probeStreamLimit;
        }

        public void setProbeStreamLimit(boolean probeStreamLimit) {
            this.probeStreamLimit = probeStreamLimit;
        }

        public boolean isAllowRemoteTcp() {
            return allowRemoteTcp;
        }

        public void setAllowRemoteTcp(boolean allowRemoteTcp) {
            this.allowRemoteTcp = allowRemoteTcp;
        }
    }

    /** `wxxm.attachment.scan.fake.*`（仅测试/开发）。 */
    public static class Fake {

        /** `echo` / `clean` / `infected` / `unavailable` / `timeout` / `error`。 */
        private String mode = "echo";

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }
    }
}
