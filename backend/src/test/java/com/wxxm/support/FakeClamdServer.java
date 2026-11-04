package com.wxxm.support;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * 测试用的 **clamd 协议对端**（`T-P316`）。
 *
 * <p>它不是 ClamAV，也不试图模拟 ClamAV 的检测能力；它只做一件事：
 * 按官方 `clamd` 协议**逐字节**收发，验证客户端实现的分块格式、终止标记、响应解析与超时行为。
 * 用真实 socket（而不是 mock 掉 `InputStream`）是刻意的——协议错误绝大多数出在
 * "字节怎么排"上，mock 流会把这类错误全部掩盖掉。
 *
 * <p>支持的能力：PING / VERSION / INSTREAM；可配置的响应、延迟、空响应、无终止符响应。
 * 记录每次 INSTREAM 的字节数与命令序列，供测试断言"到底发了什么"。
 */
public final class FakeClamdServer implements AutoCloseable {

    /** 收到完整 INSTREAM 后应该回什么。 */
    @FunctionalInterface
    public interface Responder {
        /**
         * @param payload 客户端发来的完整内容
         * @return 响应文本（**不含** NUL；由服务端追加）
         */
        String reply(byte[] payload);

        /** 总是回干净。 */
        Responder CLEAN = payload -> "stream: OK";
    }

    private final ServerSocket server;
    private final Thread acceptor;
    private volatile boolean closed;
    private volatile Responder responder = Responder.CLEAN;
    private volatile String version = "ClamAV 1.4.2/27262/Fri Oct 30 08:00:00 2026";
    private volatile long delayBeforeReplyMs;
    private volatile boolean closeWithoutReply;
    private volatile boolean omitTerminator;

    private final AtomicInteger streamCount = new AtomicInteger();
    private final List<String> commands = Collections.synchronizedList(new ArrayList<>());
    private volatile byte[] lastPayload = new byte[0];
    private volatile String framingError;

    public FakeClamdServer() throws IOException {
        this.server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        this.acceptor = new Thread(this::acceptLoop, "fake-clamd");
        this.acceptor.setDaemon(true);
        this.acceptor.start();
    }

    public int port() {
        return server.getLocalPort();
    }

    public FakeClamdServer respond(Responder responder) {
        this.responder = responder;
        return this;
    }

    public FakeClamdServer version(String version) {
        this.version = version;
        return this;
    }

    public FakeClamdServer delay(long millis) {
        this.delayBeforeReplyMs = millis;
        return this;
    }

    /** 读完请求后直接断开，不写任何字节（模拟"空响应"）。 */
    public FakeClamdServer closeWithoutReply() {
        this.closeWithoutReply = true;
        return this;
    }

    /** 写响应但不写 NUL 终止符（模拟半截响应）。 */
    public FakeClamdServer omitTerminator() {
        this.omitTerminator = true;
        return this;
    }

    public int streamCount() {
        return streamCount.get();
    }

    public List<String> commands() {
        synchronized (commands) {
            return List.copyOf(commands);
        }
    }

    public byte[] lastPayload() {
        return lastPayload.clone();
    }

    /** 分块格式错误（长度为负 / 越界）时的说明；null 表示没发现错误。 */
    public String framingError() {
        return framingError;
    }

    @Override
    public void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
            // 测试收尾，忽略
        }
        acceptor.interrupt();
    }

    // ================================================================ 内部

    private void acceptLoop() {
        while (!closed) {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(10_000);
                handle(socket);
            } catch (IOException ex) {
                if (!closed) {
                    // 客户端提前断开（超时用例会这样）不是服务端错误
                    continue;
                }
            }
        }
    }

    private void handle(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        // 真实 clamd 在一个连接上可以连续处理多条命令（就绪探测会先 PING、再 VERSION、再 INSTREAM）
        while (true) {
            String command = readCommand(in);
            if (command == null) {
                return;
            }
            commands.add(command);
            // 客户端用 `z` 前缀（响应以 NUL 结尾）；命令名本身不带前缀
            String name = command.startsWith("z") ? command.substring(1) : command;
            switch (name) {
                case "PING" -> writeReply(out, "PONG");
                case "VERSION" -> writeReply(out, version);
                case "INSTREAM" -> {
                    byte[] payload = readStream(in);
                    streamCount.incrementAndGet();
                    lastPayload = payload;
                    if (delayBeforeReplyMs > 0) {
                        try {
                            Thread.sleep(delayBeforeReplyMs);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    if (closeWithoutReply) {
                        socket.close();
                        return;
                    }
                    if (omitTerminator) {
                        // 半截响应：写完就断，客户端必须靠 EOF 发现"没有终止符"
                        out.write(responder.reply(payload).getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        socket.close();
                        return;
                    }
                    writeReply(out, responder.reply(payload));
                }
                default -> writeReply(out, "UNKNOWN COMMAND");
            }
        }
    }

    /** 读一条以 NUL 结尾的命令；客户端用 `z` 前缀时命令也以 NUL 结尾。 */
    private static String readCommand(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(16);
        int value;
        while ((value = in.read()) != -1) {
            if (value == 0) {
                return buffer.toString(StandardCharsets.US_ASCII);
            }
            buffer.write(value);
        }
        return null;
    }

    /** 读 INSTREAM 分块：4 字节大端长度 + 内容，直到长度为 0。 */
    private byte[] readStream(InputStream in) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        while (true) {
            int length = readInt(in);
            if (length < 0) {
                framingError = "分块长度非法：" + length;
                throw new EOFException("分块长度非法");
            }
            if (length == 0) {
                return payload.toByteArray();
            }
            if (length > 16 * 1024 * 1024) {
                framingError = "分块过大：" + length;
                throw new EOFException("分块过大");
            }
            byte[] chunk = new byte[length];
            int offset = 0;
            while (offset < length) {
                int read = in.read(chunk, offset, length - offset);
                if (read < 0) {
                    framingError = "分块内容被截断";
                    throw new EOFException("分块内容被截断");
                }
                offset += read;
            }
            payload.write(chunk);
        }
    }

    private static int readInt(InputStream in) throws IOException {
        int b1 = in.read();
        if (b1 < 0) {
            return -1;
        }
        int b2 = in.read();
        int b3 = in.read();
        int b4 = in.read();
        if (b2 < 0 || b3 < 0 || b4 < 0) {
            return -1;
        }
        return ((b1 & 0xFF) << 24) | ((b2 & 0xFF) << 16) | ((b3 & 0xFF) << 8) | (b4 & 0xFF);
    }

    private void writeReply(OutputStream out, String text) throws IOException {
        if (omitTerminator) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } else {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.write(0);
        }
        out.flush();
    }

    /** 便捷：构造"按内容判定"的响应器。 */
    public static Function<byte[], String> always(String reply) {
        return payload -> reply;
    }
}
