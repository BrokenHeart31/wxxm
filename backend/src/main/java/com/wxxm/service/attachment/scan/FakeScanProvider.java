package com.wxxm.service.attachment.scan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 测试/开发用扫描实现（`T-P316`）。
 *
 * <p><b>它不是病毒引擎，也不假装是</b>：没有签名库、没有启发式、没有解压。
 * 它存在的唯一理由是让"扫描失败如何收场"这条链路（拒收、错误码、清理）可以被**确定性**地验证，
 * 而不必在每个测试里起一个真实 clamd。
 *
 * <p>三种用法：
 * <ol>
 *   <li><b>echo 模式</b>（默认）：流里出现 EICAR 标准测试串就返回 {@code INFECTED}，否则 {@code CLEAN}。
 *       用于集成测试与隔离 E2E 走通"恶意文件被拒"的完整业务链路；</li>
 *   <li><b>固定模式</b>：`clean` / `infected` / `unavailable` / `timeout` / `error`，
 *       用于逐个验证五种结论的收场方式；</li>
 *   <li><b>测试钩子</b>：{@link #forceStatus(ScanStatus)} 让同一个 Spring 上下文在不重启的情况下
 *       切换结论（避免每个用例都重建上下文）。</li>
 * </ol>
 *
 * <p><b>生产不可用</b>：{@code AttachmentScanConfig} 在 `prod` profile 下拒绝装配本类；
 * 装配时会打 WARN。这条约束由配置层强制，不依赖使用者自觉。
 */
public class FakeScanProvider implements ScanProvider {

    /** provider 标识（稳定值）。 */
    public static final String PROVIDER = "fake";

    private static final Logger log = LoggerFactory.getLogger(FakeScanProvider.class);

    /** EICAR 标准测试文件的核心串（行业通用、**无害**，不含真实恶意代码）。 */
    static final byte[] EICAR_MARKER =
            "EICAR-STANDARD-ANTIVIRUS-TEST-FILE".getBytes(StandardCharsets.US_ASCII);

    /** 固定行为模式。 */
    public enum Mode {
        /** 内容里出现 EICAR 串即 INFECTED，否则 CLEAN。 */
        ECHO,
        /** 恒 CLEAN。 */
        CLEAN,
        /** 恒 INFECTED。 */
        INFECTED,
        /** 恒 UNAVAILABLE。 */
        UNAVAILABLE,
        /** 恒 TIMEOUT。 */
        TIMEOUT,
        /** 恒 ERROR。 */
        ERROR
    }

    private final Mode mode;
    private volatile ScanStatus forcedStatus;
    private volatile String forcedThreat = "Fake.Test.Signature";

    public FakeScanProvider(Mode mode) {
        this.mode = mode == null ? Mode.ECHO : mode;
        log.warn("附件扫描使用 FakeScanProvider（mode={}）：**仅限开发/测试**，不得用于生产", this.mode);
    }

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public ScanResult scan(InputStream content, long declaredSize) {
        boolean eicar;
        try {
            eicar = containsMarker(content);
        } catch (IOException ex) {
            throw new ScanInputException("读取上传内容失败", ex);
        }
        ScanStatus status = forcedStatus != null ? forcedStatus : statusFor(eicar);
        return switch (status) {
            case CLEAN -> ScanResult.clean(PROVIDER);
            case INFECTED -> ScanResult.infected(
                    eicar ? "Eicar-Test-Signature" : forcedThreat, PROVIDER);
            case UNAVAILABLE -> ScanResult.unavailable(PROVIDER, "fake: 扫描服务不可用");
            case TIMEOUT -> ScanResult.timeout(PROVIDER, "fake: 扫描超时");
            case ERROR -> ScanResult.error(PROVIDER, "fake: 协议异常");
        };
    }

    @Override
    public ScanReadiness readiness() {
        if (mode == Mode.UNAVAILABLE || forcedStatus == ScanStatus.UNAVAILABLE) {
            return ScanReadiness.notReady(PROVIDER, "FakeClamAV", null, null, null, "fake: 扫描服务不可用");
        }
        return ScanReadiness.ready(PROVIDER, "FakeClamAV", "0", null, Boolean.TRUE);
    }

    /**
     * 测试钩子：强制下一次（及之后）扫描返回指定结论。
     *
     * @param status 结论；null 表示恢复按 mode 行为
     */
    public void forceStatus(ScanStatus status) {
        this.forcedStatus = status;
    }

    /** 测试钩子：清除强制结论。 */
    public void reset() {
        this.forcedStatus = null;
    }

    private ScanStatus statusFor(boolean eicar) {
        return switch (mode) {
            case ECHO -> eicar ? ScanStatus.INFECTED : ScanStatus.CLEAN;
            case CLEAN -> ScanStatus.CLEAN;
            case INFECTED -> ScanStatus.INFECTED;
            case UNAVAILABLE -> ScanStatus.UNAVAILABLE;
            case TIMEOUT -> ScanStatus.TIMEOUT;
            case ERROR -> ScanStatus.ERROR;
        };
    }

    /**
     * 流式查找 EICAR 串（跨块匹配，内存占用与文件大小无关）。
     *
     * @param in 内容流（不关闭）
     * @return 是否命中
     * @throws IOException 读取失败
     */
    static boolean containsMarker(InputStream in) throws IOException {
        int overlap = EICAR_MARKER.length - 1;
        byte[] buffer = new byte[8192];
        byte[] tail = new byte[overlap];
        int tailLength = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (read == 0) {
                continue;
            }
            byte[] window = new byte[tailLength + read];
            System.arraycopy(tail, 0, window, 0, tailLength);
            System.arraycopy(buffer, 0, window, tailLength, read);
            if (indexOf(window, EICAR_MARKER) >= 0) {
                return true;
            }
            tailLength = Math.min(overlap, window.length);
            System.arraycopy(window, window.length - tailLength, tail, 0, tailLength);
        }
        return false;
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
