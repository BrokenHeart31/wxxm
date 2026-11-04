package com.wxxm.unit;

import com.wxxm.service.attachment.scan.FakeScanProvider;
import com.wxxm.service.attachment.scan.ScanInputException;
import com.wxxm.service.attachment.scan.ScanResult;
import com.wxxm.service.attachment.scan.ScanStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 测试用扫描实现（`T-P316`）。
 *
 * <p>它唯一的职责是让"五种结论"可被确定性复现，因此这里断言的是**行为契约**，
 * 不是检测能力：EICAR 串出现即 `INFECTED`（跨块也要命中），其余 `CLEAN`。
 */
@DisplayName("T-P316 Fake 扫描实现")
class FakeScanProviderTest {

    private static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

    /** 与实现约定的核心串一致（实现按这个子串匹配）。 */
    private static final byte[] MARKER = "EICAR-STANDARD-ANTIVIRUS-TEST-FILE".getBytes(StandardCharsets.US_ASCII);

    @Test
    @DisplayName("echo：普通内容 CLEAN")
    void shouldReturnCleanForOrdinaryContent() {
        FakeScanProvider provider = new FakeScanProvider(FakeScanProvider.Mode.ECHO);
        byte[] content = "%PDF-1.7\nhello\n%%EOF\n".getBytes(StandardCharsets.UTF_8);

        ScanResult result = provider.scan(new ByteArrayInputStream(content), content.length);

        assertThat(result.status()).isEqualTo(ScanStatus.CLEAN);
    }

    @Test
    @DisplayName("echo：EICAR 串 → INFECTED，且给出标准签名名")
    void shouldReturnInfectedForEicar() {
        FakeScanProvider provider = new FakeScanProvider(FakeScanProvider.Mode.ECHO);
        byte[] content = ("%PDF-1.7\n% " + EICAR + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);

        ScanResult result = provider.scan(new ByteArrayInputStream(content), content.length);

        assertThat(result.status()).isEqualTo(ScanStatus.INFECTED);
        assertThat(result.threatName()).isEqualTo("Eicar-Test-Signature");
        assertThat(result.allowsStorage()).isFalse();
    }

    @Test
    @DisplayName("echo：EICAR 串跨 8KB 读块边界仍能命中（流式匹配不做整块假设）")
    void shouldDetectEicarAcrossChunkBoundary() {
        FakeScanProvider provider = new FakeScanProvider(FakeScanProvider.Mode.ECHO);
        int markerLength = MARKER.length;
        byte[] filler = new byte[8192 - markerLength / 2];
        java.util.Arrays.fill(filler, (byte) 'A');
        byte[] content = new byte[filler.length + markerLength];
        System.arraycopy(filler, 0, content, 0, filler.length);
        System.arraycopy(MARKER, 0, content, filler.length, markerLength);

        ScanResult result = provider.scan(new ByteArrayInputStream(content), content.length);

        assertThat(result.status()).isEqualTo(ScanStatus.INFECTED);
    }

    @Test
    @DisplayName("固定模式：五种结论逐一可复现")
    void shouldHonorFixedModes() {
        assertThat(scanWith(FakeScanProvider.Mode.CLEAN).status()).isEqualTo(ScanStatus.CLEAN);
        assertThat(scanWith(FakeScanProvider.Mode.INFECTED).status()).isEqualTo(ScanStatus.INFECTED);
        assertThat(scanWith(FakeScanProvider.Mode.UNAVAILABLE).status()).isEqualTo(ScanStatus.UNAVAILABLE);
        assertThat(scanWith(FakeScanProvider.Mode.TIMEOUT).status()).isEqualTo(ScanStatus.TIMEOUT);
        assertThat(scanWith(FakeScanProvider.Mode.ERROR).status()).isEqualTo(ScanStatus.ERROR);
    }

    @Test
    @DisplayName("测试钩子：forceStatus 覆盖模式，reset 后可恢复")
    void shouldSupportForcedStatus() {
        FakeScanProvider provider = new FakeScanProvider(FakeScanProvider.Mode.CLEAN);
        byte[] content = "abc".getBytes(StandardCharsets.UTF_8);

        provider.forceStatus(ScanStatus.TIMEOUT);
        assertThat(provider.scan(new ByteArrayInputStream(content), content.length).status())
                .isEqualTo(ScanStatus.TIMEOUT);

        provider.reset();
        assertThat(provider.scan(new ByteArrayInputStream(content), content.length).status())
                .isEqualTo(ScanStatus.CLEAN);
    }

    @Test
    @DisplayName("上传流读失败：抛 ScanInputException（不是返回 ERROR，也不是 CLEAN）")
    void shouldPropagateBrokenStream() {
        FakeScanProvider provider = new FakeScanProvider(FakeScanProvider.Mode.ECHO);
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("client aborted");
            }
        };

        assertThatThrownBy(() -> provider.scan(broken, 10)).isInstanceOf(ScanInputException.class);
    }

    @Test
    @DisplayName("readiness：fake 明确可识别；UNAVAILABLE 模式下报告未就绪")
    void shouldReportReadiness() {
        assertThat(new FakeScanProvider(FakeScanProvider.Mode.ECHO).readiness().ready()).isTrue();
        assertThat(new FakeScanProvider(FakeScanProvider.Mode.UNAVAILABLE).readiness().ready()).isFalse();
    }

    private static ScanResult scanWith(FakeScanProvider.Mode mode) {
        byte[] content = "abc".getBytes(StandardCharsets.UTF_8);
        return new FakeScanProvider(mode).scan(new ByteArrayInputStream(content), content.length);
    }
}
