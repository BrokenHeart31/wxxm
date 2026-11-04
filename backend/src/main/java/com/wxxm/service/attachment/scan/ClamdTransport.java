package com.wxxm.service.attachment.scan;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;

/**
 * clamd 的连接载体（`T-P316`）。
 *
 * <p>两种形态，优先级固定：
 * <ol>
 *   <li><b>Unix domain socket</b>：同机部署的默认选择。没有 TCP 端口就没有"被同网段扫到"的面；</li>
 *   <li><b>TCP</b>：只用于 Windows 开发环境或确实分离部署。**默认只允许回环地址**，
 *       非回环必须在配置里显式打开 `allow-remote-tcp`（`ADR-0069` §5）——
 *       一个暴露在内网 3310 端口的 clamd 等于给所有人一个免认证的扫描/探测接口。</li>
 * </ol>
 *
 * <p>超时：TCP 用 `SO_TIMEOUT` 做单次读超时；Unix socket 的 JDK 实现不支持该选项，
 * 由调用方的整体超时看门狗（关闭连接 → 阻塞读抛异常）兜底。
 */
abstract class ClamdTransport implements Closeable {

    /** 内容输出流。 */
    abstract OutputStream out();

    /** 响应输入流。 */
    abstract InputStream in();

    /**
     * 建立连接。
     *
     * @param settings       配置
     * @param connectTimeout 连接超时（毫秒）
     * @return 连接
     * @throws IOException 连接失败（调用方按 UNAVAILABLE / TIMEOUT 分类）
     */
    static ClamdTransport open(ClamAvSettings settings, int connectTimeout) throws IOException {
        if (settings.usesUnixSocket()) {
            SocketChannel channel;
            try {
                channel = SocketChannel.open(StandardProtocolFamily.UNIX);
            } catch (UnsupportedOperationException ex) {
                // 平台不支持 AF_UNIX（老 Windows / 精简 JRE）：等价于"这个 socket 连不上"
                throw new IOException("当前平台不支持 unix domain socket", ex);
            }
            try {
                channel.connect(UnixDomainSocketAddress.of(settings.unixSocket()));
            } catch (IOException ex) {
                channel.close();
                throw ex;
            }
            return new ChannelTransport(channel);
        }
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(settings.host(), settings.port()), connectTimeout);
            socket.setSoTimeout(settings.readTimeoutMs());
            socket.setTcpNoDelay(true);
        } catch (IOException ex) {
            socket.close();
            throw ex;
        }
        return new SocketTransport(socket);
    }

    /** 关闭连接（幂等；关闭异常不抛出——它几乎总是"已经坏了"的次生现象）。 */
    void closeQuietly() {
        try {
            close();
        } catch (IOException ignored) {
            // 关闭失败不改变结论：调用方已经拿到或即将拿到真正的失败原因
        }
    }

    /** TCP 载体。 */
    private static final class SocketTransport extends ClamdTransport {

        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;

        SocketTransport(Socket socket) throws IOException {
            this.socket = socket;
            this.in = socket.getInputStream();
            this.out = socket.getOutputStream();
        }

        @Override
        OutputStream out() {
            return out;
        }

        @Override
        InputStream in() {
            return in;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    /** Unix domain socket 载体。 */
    private static final class ChannelTransport extends ClamdTransport {

        private final SocketChannel channel;
        private final InputStream in;
        private final OutputStream out;

        ChannelTransport(SocketChannel channel) {
            this.channel = channel;
            this.in = Channels.newInputStream(channel);
            this.out = Channels.newOutputStream(channel);
        }

        @Override
        OutputStream out() {
            return out;
        }

        @Override
        InputStream in() {
            return in;
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }
}
