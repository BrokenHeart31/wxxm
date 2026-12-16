package com.wxxm.config;

import com.wxxm.service.attachment.FileSignature;
import com.wxxm.service.attachment.scan.ClamAvScanProvider;
import com.wxxm.service.attachment.scan.ClamAvSettings;
import com.wxxm.service.attachment.scan.FakeScanProvider;
import com.wxxm.service.attachment.scan.ScanProvider;
import com.wxxm.service.attachment.scan.WindowsScanProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * 扫描实现的**唯一装配点**（`T-P316` / `ADR-0069`）。
 *
 * <p>五条规则，缺一不可：
 * <ol>
 *   <li><b>默认 `clamav`</b>：不配置就等于"要用真实扫描"，绝不等于"不扫描"；</li>
 *   <li><b>未知值启动失败</b>：`ClamAV`、`clamd`、空串都不做模糊匹配——拼错不该被当成默认值放过去；</li>
 *   <li><b>`fake` 在 `prod` 下启动失败</b>：生产环境静默使用假扫描比"扫描失败"严重得多，
 *       因为前者会让所有人以为文件已经被检查过；</li>
 *   <li><b>TCP 只允许回环</b>：非回环必须显式配置 `allow-remote-tcp=true`，
 *       防止把免认证的 clamd 端口暴露到不可信网络；</li>
 *   <li><b>没有"按请求选实现"</b>：实现由配置在启动时定死，请求参数/文件类型都改不了它。</li>
 * </ol>
 */
@Configuration
@EnableConfigurationProperties(WxxmAttachmentProperties.class)
public class AttachmentScanConfig {

    private static final Logger log = LoggerFactory.getLogger(AttachmentScanConfig.class);

    /**
     * 装配扫描实现。
     *
     * @param properties 附件配置
     * @param environment Spring 环境（用于识别 prod profile）
     * @return 扫描实现
     * @throws IllegalStateException 配置非法（**启动即失败**）
     */
    @Bean
    public ScanProvider scanProvider(WxxmAttachmentProperties properties, Environment environment) {
        WxxmAttachmentProperties.Scan scan = properties.getScan();
        String raw = scan == null ? null : scan.getProvider();
        String provider = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        boolean production = environment.acceptsProfiles(Profiles.of("prod", "production"));
        return switch (provider) {
            case "windows" -> new WindowsScanProvider(environment.getRequiredProperty("wxxm.scan.executable"));
            case ClamAvScanProvider.PROVIDER -> new ClamAvScanProvider(clamAvSettings(scan.getClamav()));
            case FakeScanProvider.PROVIDER -> {
                if (production) {
                    throw new IllegalStateException(
                            "附件扫描 provider=fake 不能用于生产（profile=prod）。"
                                    + "生产必须接入真实扫描服务；如确实无法接入，上传会以 503 失败关闭，"
                                    + "这是设计，不是可以用假实现绕过的障碍（ADR-0069）");
                }
                yield new FakeScanProvider(fakeMode(scan.getFake()));
            }
            default -> throw new IllegalStateException(
                    "未知的附件扫描 provider：" + raw + "。只支持 clamav、windows（真实扫描）/ fake（仅开发测试）");
        };
    }

    /**
     * 把配置翻译成不可变设置，并做启动期校验。
     *
     * @param clamav 配置
     * @return 设置
     * @throws IllegalStateException 超时/端口非法，或 TCP 指向非回环地址而未显式允许
     */
    private ClamAvSettings clamAvSettings(WxxmAttachmentProperties.Clamav clamav) {
        try {
            requireLoopbackIfTcp(clamav);
            return new ClamAvSettings(
                    clamav.getSocket(), clamav.getHost(), clamav.getPort(),
                    clamav.getConnectTimeoutMs(), clamav.getReadTimeoutMs(), clamav.getScanTimeoutMs(),
                    clamav.getMaxSignatureAgeDays(), clamav.isProbeStreamLimit(),
                    FileSignature.MAX_SIZE_BYTES, clamav.isAllowRemoteTcp());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("ClamAV 配置非法：" + ex.getMessage(), ex);
        }
    }

    /**
     * TCP 目标必须是回环，除非显式允许远程。
     *
     * <p>解析主机名在启动时做一次：既避免每次连接重复解析，也让"配错主机"在启动日志里就暴露。
     *
     * @param clamav 配置
     * @throws IllegalStateException 非回环且未允许
     */
    private void requireLoopbackIfTcp(WxxmAttachmentProperties.Clamav clamav) {
        if (clamav.getSocket() != null && !clamav.getSocket().isBlank()) {
            return;
        }
        if (clamav.isAllowRemoteTcp()) {
            log.warn("附件扫描允许连接非回环 TCP 地址 host={} port={}：请确认该端口只对本机/受信网络开放",
                    clamav.getHost(), clamav.getPort());
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(clamav.getHost());
        } catch (UnknownHostException ex) {
            throw new IllegalStateException("无法解析 ClamAV 主机：" + clamav.getHost(), ex);
        }
        for (InetAddress address : addresses) {
            if (!address.isLoopbackAddress()) {
                throw new IllegalStateException("ClamAV TCP 目标不是回环地址（" + address.getHostAddress()
                        + "）。clamd 是无认证服务，不得暴露到不可信网络：请改用 unix socket，"
                        + "或显式设置 wxxm.attachment.scan.clamav.allow-remote-tcp=true 并确认网络隔离");
            }
        }
    }

    private FakeScanProvider.Mode fakeMode(WxxmAttachmentProperties.Fake fake) {
        String raw = fake == null ? null : fake.getMode();
        String mode = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        try {
            return FakeScanProvider.Mode.valueOf(mode);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("未知的 fake 扫描模式：" + raw
                    + "。支持 echo/clean/infected/unavailable/timeout/error", ex);
        }
    }
}
