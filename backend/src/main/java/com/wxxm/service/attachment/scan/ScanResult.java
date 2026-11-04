package com.wxxm.service.attachment.scan;

/**
 * 一次扫描的结论（`T-P316`）。
 *
 * <p>不变量：
 * <ul>
 *   <li>{@link ScanStatus#CLEAN} 时 {@code threatName} 必须为空；</li>
 *   <li>{@link ScanStatus#INFECTED} 时 {@code threatName} 必须非空——"有毒但说不出是什么"
 *       属于不可信结果，应由 provider 归为 {@link ScanStatus#ERROR}；</li>
 *   <li>{@code detail} 只放**可进日志**的诊断信息：不得包含文件内容、绝对路径、协议原文中的路径。</li>
 * </ul>
 *
 * @param status     结论类别（五值闭集，见 {@link ScanStatus}）
 * @param threatName 引擎报出的签名名（仅 {@code INFECTED} 有值；**不出网**）
 * @param engine     引擎标识（如 {@code clamav-1.4.2}），便于审计与排障
 * @param detail     诊断信息（人类可读、无敏感内容）
 */
public record ScanResult(ScanStatus status, String threatName, String engine, String detail) {

    public ScanResult {
        if (status == null) {
            throw new IllegalArgumentException("status 不能为空");
        }
        if (status == ScanStatus.CLEAN && threatName != null && !threatName.isBlank()) {
            throw new IllegalArgumentException("CLEAN 不应携带威胁名");
        }
        if (status == ScanStatus.INFECTED && (threatName == null || threatName.isBlank())) {
            throw new IllegalArgumentException("INFECTED 必须携带威胁名（否则应归为 ERROR）");
        }
    }

    /** 干净。 */
    public static ScanResult clean(String engine) {
        return new ScanResult(ScanStatus.CLEAN, null, engine, "no threat found");
    }

    /** 检出威胁。 */
    public static ScanResult infected(String threatName, String engine) {
        return new ScanResult(ScanStatus.INFECTED, threatName, engine, "threat detected");
    }

    /** 服务不可用。 */
    public static ScanResult unavailable(String engine, String detail) {
        return new ScanResult(ScanStatus.UNAVAILABLE, null, engine, detail);
    }

    /** 超时。 */
    public static ScanResult timeout(String engine, String detail) {
        return new ScanResult(ScanStatus.TIMEOUT, null, engine, detail);
    }

    /** 不可信结果。 */
    public static ScanResult error(String engine, String detail) {
        return new ScanResult(ScanStatus.ERROR, null, engine, detail);
    }

    /** 是否可放行（语义同 {@link ScanStatus#allowsStorage()}）。 */
    public boolean allowsStorage() {
        return status.allowsStorage();
    }
}
