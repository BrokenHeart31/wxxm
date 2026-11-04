package com.wxxm.it;

import com.wxxm.service.attachment.scan.ClamAvScanProvider;
import com.wxxm.service.attachment.scan.ClamAvSettings;
import com.wxxm.service.attachment.scan.ScanReadiness;
import com.wxxm.service.attachment.scan.ScanResult;
import com.wxxm.service.attachment.scan.ScanStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * **真实 ClamAV** 集成测试（`T-P316` §8.2）。
 *
 * <p>默认**不执行**：需要一台跑着 `clamd` 且签名库已加载的机器（本机、容器或 CI 服务）。
 * 启用方式：
 * <pre>
 *   WXXM_CLAMAV_LIVE=true \
 *   WXXM_CLAMAV_HOST=127.0.0.1 WXXM_CLAMAV_PORT=3310 \
 *   mvn -o -B -Pit -Dtest=ClamAVLiveIT test
 * </pre>
 * 或使用 `tools/clamav/run-live-test.sh`（起容器 → 等 PING → 跑本类）。
 *
 * <p><b>为什么单独一个类</b>：真实引擎的可用性不该成为全部集成测试的前置条件；
 * 但"没跑"必须可见——被跳过时 surefire 会记 `Skipped=1`，报告里不得写成"通过"。
 *
 * <p>本机（2026-11-04）**没有 clamd、没有 Docker/WSL，且 clamav.net 与 GitHub 不可达**，
 * 因此本轮该类的实际结果是 `Skipped`，不是 `Passed`。详见测试报告 §E。
 */
@Tag("it")
@EnabledIfEnvironmentVariable(named = "WXXM_CLAMAV_LIVE", matches = "true",
        disabledReason = "未提供真实 clamd（WXXM_CLAMAV_LIVE 未设置）：本机无引擎，跳过而不记为通过")
@DisplayName("T-P316 真实 ClamAV 集成")
class ClamAVLiveIT {

    private static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

    private static final byte[] CLEAN_PDF = ("%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF\n")
            .getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INFECTED_PDF = ("%PDF-1.7\n% " + EICAR + "\n1 0 obj\n<<>>\nendobj\n%%EOF\n")
            .getBytes(StandardCharsets.US_ASCII);

    private static ClamAvScanProvider provider;

    @BeforeAll
    static void connect() {
        provider = new ClamAvScanProvider(settings(Integer.parseInt(
                System.getenv().getOrDefault("WXXM_CLAMAV_PORT", "3310"))));
    }

    @AfterAll
    static void disconnect() {
        if (provider != null) {
            provider.shutdown();
        }
    }

    private static ClamAvSettings settings(int port) {
        return new ClamAvSettings(
                System.getenv().getOrDefault("WXXM_CLAMAV_SOCKET", ""),
                System.getenv().getOrDefault("WXXM_CLAMAV_HOST", "127.0.0.1"),
                port, 3_000, 20_000, 60_000, 0, true, 10L * 1024 * 1024, false);
    }

    @Test
    @DisplayName("PING 通 + 病毒库已加载 + StreamMaxLength 覆盖 10MB")
    void shouldBeReady() {
        ScanReadiness readiness = provider.readiness();

        assertThat(readiness.ready()).as("就绪原因：%s", readiness.detail()).isTrue();
        assertThat(readiness.engine()).startsWith("ClamAV");
        assertThat(readiness.signatureVersion()).isNotBlank();
        assertThat(readiness.streamLimitOk()).isTrue();
    }

    @Test
    @DisplayName("干净 PDF → CLEAN")
    void shouldReturnCleanForCleanPdf() {
        ScanResult result = provider.scan(new ByteArrayInputStream(CLEAN_PDF), CLEAN_PDF.length);

        assertThat(result.status()).isEqualTo(ScanStatus.CLEAN);
    }

    @Test
    @DisplayName("EICAR PDF → INFECTED，并给出签名名")
    void shouldDetectEicar() {
        ScanResult result = provider.scan(new ByteArrayInputStream(INFECTED_PDF), INFECTED_PDF.length);

        assertThat(result.status()).isEqualTo(ScanStatus.INFECTED);
        assertThat(result.threatName()).isNotBlank();
    }

    @Test
    @DisplayName("扫描服务停止（端口无人监听）→ UNAVAILABLE")
    void shouldReturnUnavailableWhenStopped() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        ClamAvScanProvider offline = new ClamAvScanProvider(settings(freePort));
        try {
            ScanResult result = offline.scan(new ByteArrayInputStream(CLEAN_PDF), CLEAN_PDF.length);
            assertThat(result.status()).isEqualTo(ScanStatus.UNAVAILABLE);
        } finally {
            offline.shutdown();
        }
    }

    @Test
    @DisplayName("非法响应不被当作 CLEAN（由协议单测覆盖同一实现；此处固化接口契约）")
    void shouldNeverMapIllegalReplyToClean() {
        // 真实 clamd 不会返回非法响应，因此无法在真实引擎上构造；
        // 这里断言"非 CLEAN 值一律不允许入库"这一契约本身。
        for (ScanStatus status : ScanStatus.values()) {
            if (status != ScanStatus.CLEAN) {
                assertThat(status.allowsStorage()).as("status=%s", status).isFalse();
            }
        }
    }
}
