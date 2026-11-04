package com.wxxm.service.attachment.scan;

import java.time.LocalDate;

/**
 * 扫描服务的就绪快照（`T-P316`）。
 *
 * <p>用于**启动自检与排障日志**，不作为放行依据：每次上传都会真扫一次，
 * 就绪检查通过不代表下一次扫描必然成功。
 *
 * <p>`ready=false` **不会**让应用启动失败（见 `ADR-0069` §6）：售后主流程不依赖附件上传，
 * 但此刻的上传必须返回 `503`（fail-closed），而不是绕过扫描。
 *
 * @param ready            是否可对外提供扫描（PING 通 + 病毒库可用 + 容量覆盖）
 * @param provider         provider 标识（{@code clamav} / {@code fake}）
 * @param engine           引擎版本串（如 {@code ClamAV 1.4.2}，未知为 null）
 * @param signatureVersion 病毒库版本（如 {@code 27262}，未知为 null）
 * @param signatureDate    病毒库日期（未知为 null）
 * @param streamLimitOk    {@code StreamMaxLength} 是否覆盖应用允许的最大上传（未探测时为 null）
 * @param detail           不可用原因（人类可读、无敏感内容）
 */
public record ScanReadiness(boolean ready, String provider, String engine, String signatureVersion,
                            LocalDate signatureDate, Boolean streamLimitOk, String detail) {

    public static ScanReadiness ready(String provider, String engine, String signatureVersion,
                                      LocalDate signatureDate, Boolean streamLimitOk) {
        return new ScanReadiness(true, provider, engine, signatureVersion, signatureDate, streamLimitOk, "ready");
    }

    public static ScanReadiness notReady(String provider, String engine, String signatureVersion,
                                         LocalDate signatureDate, Boolean streamLimitOk, String detail) {
        return new ScanReadiness(false, provider, engine, signatureVersion, signatureDate, streamLimitOk, detail);
    }
}
