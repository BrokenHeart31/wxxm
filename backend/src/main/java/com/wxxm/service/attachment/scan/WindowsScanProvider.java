package com.wxxm.service.attachment.scan;

import com.wxxm.service.attachment.FileSignature;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Windows 上的按文件扫描，保留原有上传失败关闭语义。 */
public final class WindowsScanProvider implements ScanProvider {
    private static final String ENGINE = "AMSI";
    private final Semaphore slots = new Semaphore(3);
    private final Path executable;

    public WindowsScanProvider(String path) {
        if (path.isBlank() || !Path.of(path).isAbsolute()) {
            throw new IllegalStateException("请配置本机扫描程序的绝对路径");
        }
        executable = Path.of(path);
    }

    public String provider() {
        return "windows";
    }

    public ScanReadiness readiness() {
        byte[] probe = "attachment readiness".getBytes(StandardCharsets.UTF_8);
        return scan(new ByteArrayInputStream(probe), probe.length).allowsStorage()
                ? ScanReadiness.ready(provider(), ENGINE, null, null, null)
                : ScanReadiness.notReady(provider(), ENGINE, null, null, null, "扫描程序不可用");
    }

    public ScanResult scan(InputStream content, long declaredSize) {
        if (!slots.tryAcquire()) return ScanResult.unavailable(ENGINE, "扫描服务繁忙");
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(executable.toString());
            builder.environment().clear();
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = builder.start();
            // The timeout also bounds writes to a stalled helper's stdin.
            Process child = process;
            child.onExit().orTimeout(30, TimeUnit.SECONDS).exceptionally(ex -> child.destroyForcibly());
            long size = 0;
            try (var sink = child.getOutputStream()) {
                byte[] block = new byte[16384];
                int n;
                while (true) {
                    try {
                        n = content.read(block);
                    } catch (IOException e) {
                        throw new ScanInputException("文件读取中断", e);
                    }
                    if (n < 0) break;
                    size += n;
                    if (size > FileSignature.MAX_SIZE_BYTES) return ScanResult.error(ENGINE, "文件过大");
                    sink.write(block, 0, n);
                }
            }
            if (size == 0 || (declaredSize > 0 && size != declaredSize)) {
                return ScanResult.error(ENGINE, "文件长度不匹配");
            }
            if (!process.waitFor(30, TimeUnit.SECONDS)) return ScanResult.timeout(ENGINE, "扫描超时");
            if (process.exitValue() == 3) return ScanResult.infected("blocked", ENGINE);
            try (var response = process.getInputStream()) {
                String receipt = new String(response.readNBytes(64), StandardCharsets.US_ASCII).trim();
                if (process.exitValue() == 0 && receipt.equals("SCANNED " + size)) {
                    return ScanResult.clean(ENGINE);
                }
            }
            return ScanResult.unavailable(ENGINE, "扫描未完成");
        } catch (IOException e) {
            return ScanResult.unavailable(ENGINE, "无法访问扫描服务");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ScanResult.timeout(ENGINE, "扫描中断");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            slots.release();
        }
    }
}
