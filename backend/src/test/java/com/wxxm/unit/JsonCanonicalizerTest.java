package com.wxxm.unit;

import com.wxxm.common.JsonCanonicalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 09-db-schema 第 1.7 节 JSON 规范化的 5 条可机读规则。 */
class JsonCanonicalizerTest {

    @Test
    @DisplayName("key 按 UTF-8 字节序升序 + 无空格")
    void shouldSortKeysAndStripWhitespace() {
        assertThat(JsonCanonicalizer.canonicalize("{ \"b\" : 2 , \"a\" : 1 }")).isEqualTo("{\"a\":1,\"b\":2}");
    }

    @Test
    @DisplayName("空值省略 key")
    void shouldOmitNullValues() {
        assertThat(JsonCanonicalizer.canonicalize("{\"a\":1,\"b\":null}")).isEqualTo("{\"a\":1}");
    }

    @Test
    @DisplayName("数组保持业务顺序，不排序")
    void shouldPreserveArrayOrder() {
        assertThat(JsonCanonicalizer.canonicalize("[3,1,2]")).isEqualTo("[3,1,2]");
    }

    @Test
    @DisplayName("字符串做 NFC 归一化")
    void shouldNormalizeNfc() {
        String decomposed = "{\"k\":\"e\u0301\"}";
        assertThat(JsonCanonicalizer.canonicalize(decomposed)).isEqualTo("{\"k\":\"\u00e9\"}");
    }

    @Test
    @DisplayName("数字不用科学计数法且去掉无意义尾随零")
    void shouldAvoidScientificNotation() {
        assertThat(JsonCanonicalizer.canonicalize("{\"n\":1.0E3}")).isEqualTo("{\"n\":1000}");
        assertThat(JsonCanonicalizer.canonicalize("{\"n\":1000.0}")).isEqualTo("{\"n\":1000}");
        assertThat(JsonCanonicalizer.canonicalize("{\"n\":1.50}")).isEqualTo("{\"n\":1.5}");
    }

    @Test
    @DisplayName("空输入 -> 空串")
    void shouldReturnEmptyForBlank() {
        assertThat(JsonCanonicalizer.canonicalize(null)).isEmpty();
        assertThat(JsonCanonicalizer.canonicalize("  ")).isEmpty();
    }
}
