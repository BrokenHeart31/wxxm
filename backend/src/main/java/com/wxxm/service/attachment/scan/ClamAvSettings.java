package com.wxxm.service.attachment.scan;

/**
 * ClamAV 连接与超时配置（不可变；由 {@code AttachmentScanConfig} 从 `wxxm.attachment.scan.clamav.*` 构造）。
 *
 * <p>超时全部是**显式值**，没有"0 表示无限"的约定：无限等待会让一个挂死的 clamd
 * 把请求线程一起挂死，而上传线程池是有限资源。
 *
 * @param unixSocket         Unix domain socket 路径（**优先**；为空则用 TCP）
 * @param host               TCP 主机（必须是回环，除非显式允许远程）
 * @param port               TCP 端口（clamd 默认 3310）
 * @param connectTimeoutMs   连接超时
 * @param readTimeoutMs      单次读取超时
 * @param scanTimeoutMs      单次扫描整体上限（含连接、发送、读取）
 * @param maxSignatureAgeDays 病毒库最大允许天数（<=0 表示不检查）
 * @param probeStreamLimit   就绪探测是否验证 `StreamMaxLength` 覆盖最大上传
 * @param maxStreamBytes     应用允许扫描的最大字节数（与上传上限一致）
 * @param allowRemoteTcp     是否允许连接非回环地址（默认 false，见 `ADR-0069` §5）
 */
public record ClamAvSettings(String unixSocket, String host, int port,
                             int connectTimeoutMs, int readTimeoutMs, int scanTimeoutMs,
                             int maxSignatureAgeDays, boolean probeStreamLimit,
                             long maxStreamBytes, boolean allowRemoteTcp) {

    public ClamAvSettings {
        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0 || scanTimeoutMs <= 0) {
            throw new IllegalArgumentException("ClamAV 超时必须为正数");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("ClamAV 端口非法：" + port);
        }
        if (maxStreamBytes <= 0) {
            throw new IllegalArgumentException("maxStreamBytes 必须为正数");
        }
    }

    /** 是否走 Unix socket。 */
    public boolean usesUnixSocket() {
        return unixSocket != null && !unixSocket.isBlank();
    }
}
