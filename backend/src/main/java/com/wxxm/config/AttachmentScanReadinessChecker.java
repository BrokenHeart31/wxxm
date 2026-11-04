package com.wxxm.config;

import com.wxxm.service.attachment.scan.ScanProvider;
import com.wxxm.service.attachment.scan.ScanReadiness;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 扫描服务就绪自检（`T-P316` / `ADR-0069` §6）。
 *
 * <p><b>刻意不是启动门禁</b>：附件上传只是售后系统的一个能力，扫描服务不可用时工单、报价、
 * 质检、交付都还能正常工作；把整个应用绑死在 clamd 上，会让"扫描服务重启"变成"业务全停"。
 * 但**上传必须失败关闭**：{@code ready=false} 时每次上传都会真连一次、失败、返回 `503`，
 * 不存在"降级为不扫描"的分支。
 *
 * <p>日志只写结论与原因，不写 socket 路径、协议原文。
 */
@Component
@Order(1)
public class AttachmentScanReadinessChecker implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AttachmentScanReadinessChecker.class);

    private final ScanProvider scanProvider;

    public AttachmentScanReadinessChecker(ScanProvider scanProvider) {
        this.scanProvider = scanProvider;
    }

    @Override
    public void run(ApplicationArguments args) {
        ScanReadiness readiness = scanProvider.readiness();
        if (readiness.ready()) {
            log.info("附件扫描就绪 provider={} engine={} signature={} date={} streamLimitOk={}",
                    readiness.provider(), readiness.engine(), readiness.signatureVersion(),
                    readiness.signatureDate(), readiness.streamLimitOk());
            return;
        }
        log.warn("附件扫描不可用 provider={} engine={} reason={}；"
                        + "附件上传将返回 503（fail-closed），其余业务不受影响",
                readiness.provider(), readiness.engine(), readiness.detail());
    }
}
