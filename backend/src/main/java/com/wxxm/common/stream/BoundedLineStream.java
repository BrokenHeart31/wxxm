package com.wxxm.common.stream;

import java.io.IOException;
import java.util.Iterator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * 带**空闲超时 / 总时限**的逐行读取器（`P5 四轮` / `ADR-0079`）。
 *
 * <p><b>为什么需要它</b>：`HttpClient` 的 `HttpRequest.timeout` 只覆盖到"收到响应头"，
 * 之后用 `BodyHandlers.ofLines()` 逐行读时，`iterator.hasNext()` 会**无限阻塞**。
 * 对端（本地 Ollama 卡死、云端挂起）不发数据也不断开时，工作线程会被永久占用；
 * 线程池只有 2 个核心线程，几次之后整个流式功能就排队到超时。
 *
 * <p><b>做法</b>：读线程只负责把行塞进有界队列；调用方带超时地从队列取。
 * 取不到就是超时 → 关闭底层流（会让阻塞的读立刻抛异常）→ 线程退出。
 * 队列有界（{@value #QUEUE_CAPACITY}）保证慢消费不会把内存吃光。
 *
 * <p><b>注意</b>：关闭本对象**不保证**对端立即停止推理（Ollama 没有 cancel API），
 * 但能保证本服务端不再占用线程与连接——这正是审测要求"资源可控"的含义。
 */
public final class BoundedLineStream implements AutoCloseable {

    private static final int QUEUE_CAPACITY = 256;
    private static final String EOF = "\u0000__EOF__";
    private static final long PUMP_OFFER_MS = 200;

    private final BlockingQueue<String> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final Stream<String> source;
    private final Thread pump;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private volatile boolean eof;

    private BoundedLineStream(Stream<String> source) {
        this.source = source;
        this.pump = new Thread(this::pump, "llm-line-pump");
        this.pump.setDaemon(true);
        this.pump.start();
    }

    /**
     * 包装一个行流。
     *
     * @param lines 行流（通常是 `HttpResponse.BodyHandlers.ofLines()` 的结果）
     * @return 读取器（用完必须 close）
     */
    public static BoundedLineStream of(Stream<String> lines) {
        return new BoundedLineStream(lines);
    }

    /**
     * 取下一行（带空闲超时与总时限）。
     *
     * @param idleTimeoutMs 两次数据之间的最大间隔
     * @param deadlineNanos 整体截止时间（{@link System#nanoTime()} 口径）
     * @return 行；流正常结束返回 null
     * @throws TimeoutException 空闲超时或整体超时
     * @throws IOException      读取失败（连接中断等）
     */
    public String next(long idleTimeoutMs, long deadlineNanos) throws TimeoutException, IOException {
        if (closed.get() && queue.isEmpty()) {
            return null;
        }
        long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
        if (remainingMs <= 0) {
            throw new TimeoutException("整体时限已到");
        }
        long waitMs = Math.max(1L, Math.min(idleTimeoutMs, remainingMs));
        String line;
        try {
            line = queue.poll(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException("读取被中断", ex);
        }
        if (line == null) {
            Throwable error = failure.get();
            if (error != null) {
                throw new IOException("流读取失败：" + error.getClass().getSimpleName(), error);
            }
            if (eof || closed.get()) {
                return null;
            }
            throw new TimeoutException("超过 " + waitMs + "ms 未收到新数据");
        }
        if (EOF.equals(line)) {
            return null;
        }
        return line;
    }

    private void pump() {
        try (Stream<String> stream = source) {
            Iterator<String> iterator = stream.iterator();
            while (!closed.get() && iterator.hasNext()) {
                String line = iterator.next();
                if (!offer(line)) {
                    return;
                }
            }
            eof = true;
            offer(EOF);
        } catch (Throwable ex) {
            failure.set(ex);
            eof = true;
            offer(EOF);
        }
    }

    private boolean offer(String line) {
        while (!closed.get()) {
            try {
                if (queue.offer(line, PUMP_OFFER_MS, TimeUnit.MILLISECONDS)) {
                    return true;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            source.close();
        } catch (RuntimeException ignored) {
            // 关闭失败不影响后续清理
        }
        pump.interrupt();
    }
}
