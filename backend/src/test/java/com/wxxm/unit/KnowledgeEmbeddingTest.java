package com.wxxm.unit;

import com.wxxm.service.knowledge.Desensitizer;
import com.wxxm.service.knowledge.embed.EmbeddingVector;
import com.wxxm.service.knowledge.embed.HashingEmbeddingProvider;
import com.wxxm.service.knowledge.retrieval.KnowledgeTokenizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 离线向量与分词（`T-P403`）以及案例脱敏（`T-P401`）。
 *
 * <p>向量部分只断言**契约性质**：维度固定、确定性（同文本同向量）、单位化、自我相似度 1。
 * 不断言"语义质量"——它不是语义模型，报告里也不这么写。
 */
@DisplayName("T-P403 向量与 P401 脱敏")
class KnowledgeEmbeddingTest {

    private final HashingEmbeddingProvider embedding = new HashingEmbeddingProvider();

    @Test
    @DisplayName("维度固定 384，且同文本得到完全相同的向量（可复现）")
    void shouldBeDeterministic() {
        float[] first = embedding.embed("屏幕闪烁，排线接触不良");
        float[] second = embedding.embed("屏幕闪烁，排线接触不良");

        assertThat(first).hasSize(HashingEmbeddingProvider.DIMENSION);
        assertThat(first).containsExactly(second);
        assertThat(embedding.semantic()).isFalse();
    }

    @Test
    @DisplayName("向量已 L2 归一化：自身余弦为 1，不同文本余弦 < 1")
    void shouldNormalizeAndDiscriminate() {
        float[] a = embedding.embed("更换屏幕总成");
        float[] b = embedding.embed("更换主板电源芯片");

        double self = EmbeddingVector.cosine(a, EmbeddingVector.norm(a), a, EmbeddingVector.norm(a));
        double cross = EmbeddingVector.cosine(a, EmbeddingVector.norm(a), b, EmbeddingVector.norm(b));

        assertThat(self).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(cross).isLessThan(0.99);
    }

    @Test
    @DisplayName("BLOB 编解码往返无损（float32 小端）")
    void shouldRoundTripVector() {
        float[] vector = embedding.embed("E3 温度异常");
        byte[] bytes = EmbeddingVector.encode(vector);
        float[] decoded = EmbeddingVector.decode(bytes, vector.length);

        assertThat(bytes).hasSize(vector.length * 4);
        assertThat(decoded).containsExactly(vector);
    }

    @Test
    @DisplayName("中文按二元组切分，英文按词切分")
    void shouldTokenizeMixedText() {
        List<String> cjk = KnowledgeTokenizer.tokenize("屏幕闪烁");
        assertThat(cjk).contains("屏幕", "幕闪", "闪烁");

        List<String> ascii = KnowledgeTokenizer.tokenize("Error E3 主板");
        assertThat(ascii).contains("error", "e3");
    }

    @Test
    @DisplayName("案例脱敏：手机号/姓名/地址/序列号被替换，技术描述保留")
    void shouldMaskPersonalInformation() {
        Desensitizer desensitizer = new Desensitizer();
        String text = "客户：张三 手机 13912345678 地址：深圳市南山区科技园1号 SN：A2337X9K2 故障：屏幕闪烁";

        Desensitizer.Result result = desensitizer.mask(text);

        assertThat(result.count()).isGreaterThanOrEqualTo(3);
        assertThat(result.text()).doesNotContain("13912345678").doesNotContain("张三")
                .doesNotContain("A2337X9K2").doesNotContain("科技园1号");
        assertThat(result.text()).contains("屏幕闪烁");
    }

    @Test
    @DisplayName("脱敏检测能识别残留的个人信息")
    void shouldDetectResidualPii() {
        Desensitizer desensitizer = new Desensitizer();
        assertThat(desensitizer.detect("联系电话 13900001111")).isGreaterThan(0);
        assertThat(desensitizer.detect("屏幕排线接触不良")).isZero();
    }
}
