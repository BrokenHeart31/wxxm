package com.wxxm.unit;

import com.wxxm.common.stream.BoundedLineStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 带超时的行读取器单测（`P5 四轮` / `ADR-0079`）。
 *
 * <p>要证明的核心只有一条：**对端不发数据时不能无限阻塞**。
 * 这正是审测 P2-6 指出的"流式读取无读超时，线程会被永久占用"。
 */
@DisplayName("P5 四轮：流式读取超时与释放")
class BoundedLineStreamTest {

    private static Stream<String> linesOf(String text) {
        return new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8)).lines();
    }

    @Test
    @DisplayName("正常流：逐行返回，结束后返回 null")
    void readsAllLinesThenEof() throws Exception {
        try (BoundedLineStream stream = BoundedLineStream.of(linesOf("a\nb\nc\n"))) {
            long deadline = System.nanoTime() + 5_000_000_000L;
            assertThat(stream.next(1_000, deadline)).isEqualTo("a");
            assertThat(stream.next(1_000, deadline)).isEqualTo("b");
            assertThat(stream.next(1_000, deadline)).isEqualTo("c");
            assertThat(stream.next(1_000, deadline)).isNull();
        }
    }

    @Test
    @DisplayName("对端不发数据：空闲超时抛 TimeoutException（不再无限阻塞）")
    void timesOutWhenNoDataArrives() throws Exception {
        PipedOutputStream writer = new PipedOutputStream();
        PipedInputStream pipe = new PipedInputStream(writer);
        Stream<String> lines = new BufferedReader(new InputStreamReader(pipe, StandardCharsets.UTF_8)).lines();
        try (BoundedLineStream stream = BoundedLineStream.of(lines)) {
            long deadline = System.nanoTime() + 30_000_000_000L;
            long start = System.currentTimeMillis();
            assertThatThrownBy(() -> stream.next(200, deadline))
                    .isInstanceOf(TimeoutException.class);
            long elapsed = System.currentTimeMillis() - start;
            assertThat(elapsed).as("应在空闲超时附近返回，而不是挂满 30s").isLessThan(5_000);
        } finally {
            writer.close();
            pipe.close();
        }
    }

    @Test
    @DisplayName("整体时限已到：直接超时，不再等待")
    void timesOutWhenDeadlinePassed() throws Exception {
        try (BoundedLineStream stream = BoundedLineStream.of(linesOf("a\n"))) {
            assertThatThrownBy(() -> stream.next(1_000, System.nanoTime() - 1_000_000L))
                    .isInstanceOf(TimeoutException.class);
        }
    }
}
