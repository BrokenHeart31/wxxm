package com.wxxm.service.attachment.scan;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ClamAV `clamd` 实现（`T-P316` / `R49` / `ADR-0069`）。
 *
 * <p><b>为什么是 clamd 而不是 clamscan</b>：`clamscan` 是**每个文件起一个进程**，每次都要重新
 * mmap 上百 MB 的签名库；10MB 上传叠加并发时，进程创建与内存映射会成为主要延迟，并且无法给
 * "单次扫描"设一个干净的总体时限。`clamd` 常驻、加载一次签名库、通过 socket 提供
 * `INSTREAM` 流式扫描——这也是 ClamAV 官方推荐的守护进程用法。
 *
 * <p><b>协议（官方 `clamd` 协议，逐条实现）</b>
 * <pre>
 *   客户端 → "zINSTREAM\0"                     （z 前缀 = 响应以 NUL 结尾）
 *   客户端 → [4 字节大端长度][数据] ...         （分块）
 *   客户端 → [0x00000000]                       （终止标记）
 *   服务端 → "stream: OK\0"                     → CLEAN
 *   服务端 → "stream: &lt;签名名&gt; FOUND\0"      → INFECTED
 *   服务端 → "... ERROR\0"                      → ERROR / UNAVAILABLE（病毒库未就绪）
 * </pre>
 *
 * <p><b>失败分类（这是本类最要紧的部分）</b>
 * <table border="1">
 *   <caption>失败分类</caption>
 *   <tr><th>现象</th><th>结论</th><th>理由</th></tr>
 *   <tr><td>连接被拒 / 主机不可达 / socket 不存在</td><td>{@link ScanStatus#UNAVAILABLE}</td>
 *       <td>服务没起来，一个字节都没扫</td></tr>
 *   <tr><td>连接后无响应 / 读超时 / 整体超时看门狗触发</td><td>{@link ScanStatus#TIMEOUT}</td>
 *       <td>有时限的等待已经用完</td></tr>
 *   <tr><td>响应为空 / 无 NUL 终止 / 无法解析 / 检出却无签名名</td><td>{@link ScanStatus#ERROR}</td>
 *       <td>拿到的不是可信结论，**不得**当作干净</td></tr>
 *   <tr><td>ERROR 文本含 not ready / database</td><td>{@link ScanStatus#UNAVAILABLE}</td>
 *       <td>病毒库未就绪（官方文档要求启动前准备签名库）</td></tr>
 *   <tr><td>ERROR 文本含 size limit</td><td>{@link ScanStatus#ERROR}</td>
 *       <td>`StreamMaxLength` 小于上传上限，属配置缺陷</td></tr>
 *   <tr><td>上传流自身 read 抛 IOException</td><td>抛 {@link ScanInputException}</td>
 *       <td>客户端断流 → 400，与扫描服务无关</td></tr>
 * </table>
 *
 * <p><b>不打印什么</b>：文件内容、绝对路径、socket 路径、协议原文。日志只出结论类别、耗时、
 * 引擎与（可选的）签名名。
 */
public class ClamAvScanProvider implements ScanProvider {

    /** provider 标识（稳定值）。 */
    public static final String PROVIDER = "clamav";

    private static final Logger log = LoggerFactory.getLogger(ClamAvScanProvider.class);

    /** 响应上限：正常响应 &lt; 100 字节；超过即视为协议异常，避免被对端喂爆内存。 */
    private static final int MAX_REPLY_BYTES = 4096;

    /** 分块大小：与 `AttachmentDigest` / 存储写缓冲一致（64KB），内存占用与文件大小无关。 */
    private static final int CHUNK_BYTES = 64 * 1024;

    /** `INSTREAM` 终止标记：4 字节零长。 */
    private static final byte[] TERMINATOR = {0, 0, 0, 0};

    /** `VERSION` 响应：`ClamAV 1.4.2/27262/Wed Nov  5 08:00:00 2025`。 */
    private static final Pattern VERSION_PATTERN = Pattern.compile("^ClamAV\\s+(\\S+?)/(\\d+)/(.+)$");

    /** 版本里的日期段（`ppd` 容忍单位数日期的前导空格）。 */
    private static final DateTimeFormatter VERSION_DATE =
            DateTimeFormatter.ofPattern("EEE MMM ppd HH:mm:ss yyyy", Locale.ENGLISH);

    private final ClamAvSettings settings;
    private final ScheduledExecutorService watchdog;

    public ClamAvScanProvider(ClamAvSettings settings) {
        this.settings = settings;
        this.watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "clamav-scan-watchdog");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public ScanResult scan(InputStream content, long declaredSize) {
        long startedAt = System.nanoTime();
        AtomicBoolean expired = new AtomicBoolean(false);
        ClamdTransport transport = null;
        ScheduledFuture<?> killer = null;
        try {
            try {
                transport = ClamdTransport.open(settings, settings.connectTimeoutMs());
            } catch (SocketTimeoutException ex) {
                return ScanResult.unavailable(PROVIDER, "连接扫描服务超时");
            } catch (IOException ex) {
                return ScanResult.unavailable(PROVIDER, "无法连接扫描服务：" + ex.getClass().getSimpleName());
            }
            ClamdTransport active = transport;
            // 整体时限：到点直接关连接，让阻塞中的 read 立刻失败——比"相信每一次 read 都守时"可靠
            killer = watchdog.schedule(() -> {
                expired.set(true);
                active.closeQuietly();
            }, settings.scanTimeoutMs(), TimeUnit.MILLISECONDS);

            writeCommand(active.out(), "zINSTREAM");
            long sent = sendChunks(active.out(), content);
            if (sent > settings.maxStreamBytes()) {
                return ScanResult.error(PROVIDER, "内容超过扫描上限 " + settings.maxStreamBytes() + " 字节");
            }
            if (declaredSize > 0 && sent != declaredSize) {
                // 实读与声明不一致：可能被截断。不能拿"扫了一半"的结果当结论
                return ScanResult.error(PROVIDER, "实读字节数与声明不一致");
            }
            active.out().write(TERMINATOR);
            active.out().flush();

            ScanResult result = parseReply(readReply(active.in()));
            log.debug("clamav scan done status={} ms={}", result.status(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
            return result;
        } catch (ScanInputException ex) {
            throw ex;
        } catch (ClamdProtocolException ex) {
            return ScanResult.error(PROVIDER, ex.getMessage());
        } catch (SocketTimeoutException ex) {
            return ScanResult.timeout(PROVIDER, "扫描读取超时");
        } catch (IOException ex) {
            if (expired.get()) {
                return ScanResult.timeout(PROVIDER, "扫描超过 " + settings.scanTimeoutMs() + "ms");
            }
            return ScanResult.unavailable(PROVIDER, "扫描连接中断：" + ex.getClass().getSimpleName());
        } finally {
            if (killer != null) {
                killer.cancel(false);
            }
            if (transport != null) {
                transport.closeQuietly();
            }
        }
    }

    /**
     * 就绪探测：`PING` + `VERSION`（病毒库是否加载、是否过期）+ 可选的 `StreamMaxLength` 容量探测。
     *
     * <p>**不抛异常**：调用方是启动自检与排障，不应该因为探测本身把进程带崩。
     */
    @Override
    public ScanReadiness readiness() {
        ClamdTransport transport = null;
        try {
            transport = ClamdTransport.open(settings, settings.connectTimeoutMs());
            String pong = command(transport, "zPING").trim();
            if (!"PONG".equalsIgnoreCase(pong)) {
                return ScanReadiness.notReady(PROVIDER, null, null, null, null, "PING 响应异常");
            }
            String version = command(transport, "zVERSION").trim();
            Matcher matcher = VERSION_PATTERN.matcher(version);
            if (!matcher.matches()) {
                return ScanReadiness.notReady(PROVIDER, null, null, null, null, "VERSION 响应无法解析");
            }
            String engine = "ClamAV " + matcher.group(1);
            String signature = matcher.group(2);
            LocalDate signatureDate = parseVersionDate(matcher.group(3));
            if (signature.isBlank() || "0".equals(signature)) {
                return ScanReadiness.notReady(PROVIDER, engine, signature, signatureDate, null, "病毒库未加载");
            }
            if (settings.maxSignatureAgeDays() > 0) {
                if (signatureDate == null) {
                    return ScanReadiness.notReady(PROVIDER, engine, signature, null, null,
                            "无法确定病毒库日期");
                }
                long ageDays = ChronoUnit.DAYS.between(signatureDate, LocalDate.now());
                if (ageDays > settings.maxSignatureAgeDays()) {
                    return ScanReadiness.notReady(PROVIDER, engine, signature, signatureDate, null,
                            "病毒库已过期 " + ageDays + " 天（上限 " + settings.maxSignatureAgeDays() + " 天）");
                }
            }
            Boolean streamLimitOk = null;
            if (settings.probeStreamLimit()) {
                streamLimitOk = probeStreamLimit(transport);
                if (!streamLimitOk) {
                    return ScanReadiness.notReady(PROVIDER, engine, signature, signatureDate, Boolean.FALSE,
                            "StreamMaxLength 未覆盖 " + settings.maxStreamBytes() + " 字节");
                }
            }
            return ScanReadiness.ready(PROVIDER, engine, signature, signatureDate, streamLimitOk);
        } catch (ClamdProtocolException ex) {
            return ScanReadiness.notReady(PROVIDER, null, null, null, null, "协议异常：" + ex.getMessage());
        } catch (SocketTimeoutException ex) {
            return ScanReadiness.notReady(PROVIDER, null, null, null, null, "扫描服务响应超时");
        } catch (IOException ex) {
            return ScanReadiness.notReady(PROVIDER, null, null, null, null,
                    "扫描服务不可用：" + ex.getClass().getSimpleName());
        } finally {
            if (transport != null) {
                transport.closeQuietly();
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        watchdog.shutdownNow();
    }

    // ================================================================ 协议

    /**
     * 发送命令（`z` 前缀 + NUL 终止）。
     *
     * @param out 输出流
     * @param command 命令名（不含 NUL）
     * @throws IOException 发送失败
     */
    private static void writeCommand(OutputStream out, String command) throws IOException {
        out.write(command.getBytes(StandardCharsets.US_ASCII));
        out.write(0);
        out.flush();
    }

    /**
     * 分块发送内容（4 字节大端长度 + 数据）。
     *
     * @param out     输出流
     * @param content 内容流（不关闭）
     * @return 实际发送字节数
     * @throws IOException         网络写失败
     * @throws ScanInputException  上传流读取失败
     */
    private long sendChunks(OutputStream out, InputStream content) throws IOException {
        byte[] buffer = new byte[CHUNK_BYTES];
        byte[] header = new byte[4];
        long sent = 0;
        while (true) {
            int read;
            try {
                read = content.read(buffer);
            } catch (IOException ex) {
                throw new ScanInputException("读取上传内容失败", ex);
            }
            if (read < 0) {
                return sent;
            }
            if (read == 0) {
                continue;
            }
            sent += read;
            if (sent > settings.maxStreamBytes()) {
                // 不继续发送：不替攻击者把磁盘/带宽用满；调用方按 ERROR 拒绝
                return sent;
            }
            header[0] = (byte) (read >>> 24);
            header[1] = (byte) (read >>> 16);
            header[2] = (byte) (read >>> 8);
            header[3] = (byte) read;
            out.write(header);
            out.write(buffer, 0, read);
        }
    }

    /** 发一条命令并读一条响应。 */
    private static String command(ClamdTransport transport, String command) throws IOException {
        writeCommand(transport.out(), command);
        return readReply(transport.in());
    }

    /**
     * 读取一条以 NUL 结尾的响应。
     *
     * @param in 输入流
     * @return 响应文本（不含 NUL）
     * @throws ClamdProtocolException 空响应 / 无终止符 / 超长
     * @throws IOException            网络读失败
     */
    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(128);
        int value;
        while ((value = in.read()) != -1) {
            if (value == 0) {
                return buffer.toString(StandardCharsets.UTF_8);
            }
            if (buffer.size() >= MAX_REPLY_BYTES) {
                throw new ClamdProtocolException("响应超长");
            }
            buffer.write(value);
        }
        if (buffer.size() == 0) {
            throw new ClamdProtocolException("扫描服务返回空响应");
        }
        throw new ClamdProtocolException("响应缺少 NUL 终止符");
    }

    /**
     * 解析响应文本。
     *
     * @param raw 原始响应（可含首尾空白）
     * @return 结论（永不为 null）
     */
    ScanResult parseReply(String raw) {
        String reply = raw == null ? "" : raw.trim();
        if (reply.isEmpty()) {
            return ScanResult.error(PROVIDER, "扫描服务返回空响应");
        }
        String lower = reply.toLowerCase(Locale.ROOT);
        if (lower.endsWith("found")) {
            String name = reply.substring(0, reply.length() - "found".length()).trim();
            int colon = name.indexOf(':');
            if (colon >= 0) {
                name = name.substring(colon + 1).trim();
            }
            if (name.isEmpty()) {
                // "检出但说不出是什么" 不是可信结论：按 ERROR 拒绝，不假装知道威胁名
                return ScanResult.error(PROVIDER, "检出威胁但缺少签名名");
            }
            return ScanResult.infected(name, PROVIDER);
        }
        if (lower.equals("ok") || lower.endsWith(": ok")) {
            return ScanResult.clean(PROVIDER);
        }
        if (lower.contains("error")) {
            if (lower.contains("not ready") || lower.contains("database") || lower.contains("can't load")
                    || lower.contains("cannot load")) {
                return ScanResult.unavailable(PROVIDER, "扫描引擎未就绪或病毒库不可用");
            }
            if (lower.contains("size limit")) {
                return ScanResult.error(PROVIDER, "内容超过 ClamAV StreamMaxLength");
            }
            return ScanResult.error(PROVIDER, "扫描引擎返回 ERROR");
        }
        return ScanResult.error(PROVIDER, "无法解析的扫描响应");
    }

    /**
     * 容量探测：用**满额**的零字节跑一次真实扫描，验证 `StreamMaxLength` / `MaxFileSize` 覆盖上传上限。
     *
     * <p>为什么要真发一遍：clamd 协议没有"查询配置"的命令，`StreamMaxLength` 只体现在
     * "超过就回 ERROR" 的行为上。只在启动时做一次，代价是一次 10MB 的内存拷贝与一次扫描。
     *
     * @return true = 满额内容能被扫描（返回 OK）
     */
    private boolean probeStreamLimit(ClamdTransport transport) throws IOException {
        writeCommand(transport.out(), "zINSTREAM");
        byte[] zeros = new byte[CHUNK_BYTES];
        long remaining = settings.maxStreamBytes();
        while (remaining > 0) {
            int chunk = (int) Math.min(zeros.length, remaining);
            transport.out().write(new byte[]{(byte) (chunk >>> 24), (byte) (chunk >>> 16),
                    (byte) (chunk >>> 8), (byte) chunk});
            transport.out().write(zeros, 0, chunk);
            remaining -= chunk;
        }
        transport.out().write(TERMINATOR);
        transport.out().flush();
        ScanResult result = parseReply(readReply(transport.in()));
        return result.status() == ScanStatus.CLEAN;
    }

    /** 解析 `VERSION` 的日期段；解析不了返回 null（由调用方按"无法确定病毒库日期"处理）。 */
    private static LocalDate parseVersionDate(String raw) {
        try {
            return LocalDate.parse(raw.trim(), VERSION_DATE);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 协议层异常（空响应 / 无终止符 / 超长）：与网络故障分开，映射为 {@link ScanStatus#ERROR}。 */
    private static final class ClamdProtocolException extends IOException {
        ClamdProtocolException(String message) {
            super(message);
        }
    }
}
