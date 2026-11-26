package com.wxxm.unit;

import com.wxxm.service.attachment.scan.ClamAvScanProvider;
import com.wxxm.service.attachment.scan.ClamAvSettings;
import com.wxxm.service.attachment.scan.ScanInputException;
import com.wxxm.service.attachment.scan.ScanReadiness;
import com.wxxm.service.attachment.scan.ScanResult;
import com.wxxm.service.attachment.scan.ScanStatus;
import com.wxxm.support.FakeClamdServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ClamAV 协议客户端（`T-P316`）。
 *
 * <p>**这是协议测试，不是引擎测试**：对端是 {@link FakeClamdServer}（真实 socket、按官方
 * `clamd` 协议逐字节收发），验证的是"我们发的东西对不对、收到的东西怎么解释"。
 * 真实 ClamAV 的检测能力由 `ClamAVLiveIT`（需要 `WXXM_CLAMAV_LIVE=true` 与一个真实 clamd）覆盖，
 * 本机没有引擎时不跑、也不假装跑过。
 *
 * <p>本组用例的重点全部在**失败不得变成 CLEAN**：
 * 空响应、半截响应、乱码、ERROR、超时、连接断开——每一种都必须落到非 CLEAN。
 */
@DisplayName("T-P316 ClamAV 协议客户端")
class ClamAvScanProviderTest {

    private static final DateTimeFormatter VERSION_DATE =
            DateTimeFormatter.ofPattern("EEE MMM ppd HH:mm:ss yyyy", Locale.ENGLISH);

    private FakeClamdServer server;
    private ClamAvScanProvider provider;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeClamdServer();
        provider = new ClamAvScanProvider(settings(server.port(), 2_000, 5_000, false));
    }

    @AfterEach
    void tearDown() {
        provider.shutdown();
        server.close();
    }

    private static ClamAvSettings settings(int port, int readTimeoutMs, int scanTimeoutMs, boolean probe) {
        return new ClamAvSettings("", "127.0.0.1", port, 1_000, readTimeoutMs, scanTimeoutMs,
                7, probe, 10L * 1024 * 1024, false);
    }

    /** 200KB 随机内容：足以跨多个 64KB 分块，能暴露分块格式错误。 */
    private static byte[] content(int bytes) {
        byte[] data = new byte[bytes];
        new Random(42).nextBytes(data);
        return data;
    }

    private static String versionWithDate(LocalDate date) {
        return "ClamAV 1.4.2/27262/" + VERSION_DATE.format(date.atTime(8, 0));
    }

    // ---------------------------------------------------------------- 正常路径

    @Test
    @DisplayName("CLEAN：完整分块发送 + 收到 stream: OK")
    void shouldReturnCleanAndFramePayloadCorrectly() {
        byte[] payload = content(200 * 1024);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.CLEAN);
        assertThat(result.allowsStorage()).isTrue();
        // 对端逐字节校验了 4 字节大端长度 + 内容 + 4 字节零终止
        assertThat(server.framingError()).isNull();
        assertThat(server.lastPayload()).isEqualTo(payload);
        assertThat(server.streamCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("INFECTED：签名名被解析出来，且不混入 stream: 前缀")
    void shouldReturnInfectedWithSignatureName() {
        server.respond(value -> "stream: Win.Test.EICAR_HDB-1 FOUND");
        byte[] payload = content(1024);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.INFECTED);
        assertThat(result.threatName()).isEqualTo("Win.Test.EICAR_HDB-1");
        assertThat(result.allowsStorage()).isFalse();
    }

    @Test
    @DisplayName("声明大小与实读不一致：ERROR（不能拿扫了一半的结果当结论）")
    void shouldReturnErrorWhenDeclaredSizeMismatch() {
        byte[] payload = content(4096);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length + 1);

        assertThat(result.status()).isEqualTo(ScanStatus.ERROR);
    }

    // ---------------------------------------------------------------- 失败不得变 CLEAN

    @Test
    @DisplayName("空响应（读完即断开）：ERROR")
    void shouldReturnErrorOnEmptyResponse() {
        server.closeWithoutReply();
        byte[] payload = content(64);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.ERROR);
        assertThat(result.detail()).contains("空响应");
    }

    @Test
    @DisplayName("响应缺少 NUL 终止符：ERROR（不能靠 EOF 猜完整）")
    void shouldReturnErrorWhenReplyLacksTerminator() {
        server.respond(value -> "stream: OK").omitTerminator();
        byte[] payload = content(64);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.ERROR);
        assertThat(result.detail()).contains("终止符");
    }

    @Test
    @DisplayName("无法解析的响应：ERROR（不猜、不放行）")
    void shouldReturnErrorOnUnparsableReply() {
        server.respond(value -> "stream: WAT");
        byte[] payload = content(64);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.ERROR);
    }

    @Test
    @DisplayName("引擎返回 ERROR：ERROR")
    void shouldReturnErrorWhenEngineSaysError() {
        server.respond(value -> "INSTREAM size limit exceeded. ERROR");
        byte[] payload = content(64);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.ERROR);
        assertThat(result.detail()).contains("StreamMaxLength");
    }

    @Test
    @DisplayName("病毒库未就绪（ERROR 含 database）：UNAVAILABLE")
    void shouldReturnUnavailableWhenDatabaseNotLoaded() {
        server.respond(value -> "ERROR: Database initialization error");
        byte[] payload = content(64);

        ScanResult result = provider.scan(new ByteArrayInputStream(payload), payload.length);

        assertThat(result.status()).isEqualTo(ScanStatus.UNAVAILABLE);
    }

    @Test
    @DisplayName("服务未启动（端口无人监听）：UNAVAILABLE")
    void shouldReturnUnavailableWhenNothingListens() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        ClamAvScanProvider offline = new ClamAvScanProvider(settings(freePort, 2_000, 5_000, false));
        try {
            ScanResult result = offline.scan(new ByteArrayInputStream(content(32)), 32);
            assertThat(result.status()).isEqualTo(ScanStatus.UNAVAILABLE);
        } finally {
            offline.shutdown();
        }
    }

    @Test
    @DisplayName("引擎迟迟不答复（单次读超时）：TIMEOUT")
    void shouldReturnTimeoutOnReadTimeout() throws IOException {
        server.delay(1_500);
        ClamAvScanProvider shortRead = new ClamAvScanProvider(settings(server.port(), 300, 10_000, false));
        try {
            ScanResult result = shortRead.scan(new ByteArrayInputStream(content(64)), 64);
            assertThat(result.status()).isEqualTo(ScanStatus.TIMEOUT);
        } finally {
            shortRead.shutdown();
        }
    }

    @Test
    @DisplayName("整体扫描超时（看门狗关连接）：TIMEOUT")
    void shouldReturnTimeoutWhenOverallDeadlineExceeded() throws IOException {
        server.delay(1_500);
        ClamAvScanProvider shortScan = new ClamAvScanProvider(settings(server.port(), 10_000, 300, false));
        try {
            ScanResult result = shortScan.scan(new ByteArrayInputStream(content(64)), 64);
            assertThat(result.status()).isEqualTo(ScanStatus.TIMEOUT);
        } finally {
            shortScan.shutdown();
        }
    }

    @Test
    @DisplayName("上传流自身读失败：抛 ScanInputException（客户端断流，不是扫描服务故障）")
    void shouldPropagateBrokenInputStream() {
        InputStream broken = new InputStream() {
            private int served;

            @Override
            public int read() throws IOException {
                if (served++ < 8) {
                    return 'A';
                }
                throw new IOException("client aborted");
            }
        };

        assertThatThrownBy(() -> provider.scan(broken, 1024))
                .isInstanceOf(ScanInputException.class);
    }

    // ---------------------------------------------------------------- 就绪探测

    @Test
    @DisplayName("就绪：PING + VERSION（病毒库在有效期内）+ StreamMaxLength 满额探测通过")
    void shouldReportReady() {
        server.version(versionWithDate(LocalDate.now().minusDays(1)));
        ClamAvScanProvider withProbe = new ClamAvScanProvider(settings(server.port(), 5_000, 20_000, true));
        try {
            ScanReadiness readiness = withProbe.readiness();

            assertThat(readiness.ready()).isTrue();
            assertThat(readiness.engine()).isEqualTo("ClamAV 1.4.2");
            assertThat(readiness.signatureVersion()).isEqualTo("27262");
            assertThat(readiness.streamLimitOk()).isTrue();
            // 容量探测确实发满了 10MB
            assertThat(server.lastPayload()).hasSize(10 * 1024 * 1024);
        } finally {
            withProbe.shutdown();
        }
    }

    @Test
    @DisplayName("未就绪：病毒库版本为 0（未加载）")
    void shouldReportNotReadyWhenSignatureMissing() {
        server.version(versionWithDate(LocalDate.now().minusDays(1)).replace("/27262/", "/0/"));

        ScanReadiness readiness = provider.readiness();

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.detail()).contains("病毒库");
    }

    @Test
    @DisplayName("未就绪：病毒库过期（超过配置天数）")
    void shouldReportNotReadyWhenSignatureStale() {
        server.version(versionWithDate(LocalDate.now().minusDays(30)));

        ScanReadiness readiness = provider.readiness();

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.detail()).contains("过期");
    }

    @Test
    @DisplayName("未就绪：StreamMaxLength 小于上传上限")
    void shouldReportNotReadyWhenStreamLimitTooSmall() {
        server.version(versionWithDate(LocalDate.now().minusDays(1)));
        server.respond(value -> "INSTREAM size limit exceeded. ERROR");
        ClamAvScanProvider withProbe = new ClamAvScanProvider(settings(server.port(), 5_000, 20_000, true));
        try {
            ScanReadiness readiness = withProbe.readiness();

            assertThat(readiness.ready()).isFalse();
            assertThat(readiness.streamLimitOk()).isFalse();
            assertThat(readiness.detail()).contains("StreamMaxLength");
        } finally {
            withProbe.shutdown();
        }
    }

    @Test
    @DisplayName("未就绪：服务不可达（探测不抛异常，返回原因）")
    void shouldReportNotReadyWhenUnreachable() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        ClamAvScanProvider offline = new ClamAvScanProvider(settings(freePort, 500, 1_000, false));
        try {
            ScanReadiness readiness = offline.readiness();
            assertThat(readiness.ready()).isFalse();
            assertThat(readiness.detail()).isNotBlank();
        } finally {
            offline.shutdown();
        }
    }

    @Test
    @DisplayName("VERSION 无法解析：未就绪")
    void shouldReportNotReadyWhenVersionUnparsable() {
        server.version("something-else");
        ScanReadiness readiness = provider.readiness();
        assertThat(readiness.ready()).isFalse();
    }

    @Test
    @DisplayName("provider 标识稳定为 clamav")
    void shouldExposeStableProviderName() {
        assertThat(provider.provider()).isEqualTo("clamav");
    }

    /** 用于确认 `content` 的字节序在不同分块下未被改写（服务器侧已比对，这里再固化一次口径）。 */
    @Test
    @DisplayName("分块边界不影响内容：200KB 与 64KB+1 都能原样到达")
    void shouldPreservePayloadAcrossChunkBoundaries() {
        for (int size : new int[]{64 * 1024 + 1, 128 * 1024, 1}) {
            byte[] payload = content(size);
            ScanResult result = provider.scan(new ByteArrayInputStream(payload), size);
            assertThat(result.status()).isEqualTo(ScanStatus.CLEAN);
            assertThat(server.lastPayload()).as("size=%d", size).isEqualTo(payload);
        }
    }
}
