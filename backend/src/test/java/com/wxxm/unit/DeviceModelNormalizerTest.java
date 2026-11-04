package com.wxxm.unit;

import com.wxxm.service.knowledge.retrieval.DeviceModelNormalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 型号/品牌规范化（`P4` 四轮，审测 `P1-03`）。
 *
 * <p>两条互补的要求，缺一不可：
 * <ul>
 *   <li><b>同一个型号的不同写法必须等价</b>——否则技师少打一个空格就搜不到该机型的专属手册；</li>
 *   <li><b>不同型号绝不能合并</b>——`iPhone 13` 与 `iPhone 13 Pro` 的手册和备件都不一样，
 *       模糊匹配会把 Pro 的步骤套到非 Pro 机器上，这是比"搜不到"更危险的错误。</li>
 * </ul>
 */
class DeviceModelNormalizerTest {

    @Test
    @DisplayName("等价写法：空白、全角、破折号、大小写都不影响同一型号")
    void shouldTreatEquivalentSpellingsAsSame() {
        assertThat(DeviceModelNormalizer.sameModel("小米 13", "小米13")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("小米13", "小米　13")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("ｉＰｈｏｎｅ　１３", "iPhone 13")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("iPhone-13", "iPhone 13")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("iPhone 13", "iphone13")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("Mate 60", "mate60")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("Galaxy S23", "Galaxy  S23 ")).isTrue();
        assertThat(DeviceModelNormalizer.sameModel("XPS 13－9300", "XPS 13-9300")).isTrue();
    }

    @Test
    @DisplayName("不同型号：Pro / Pro Max / Ultra / Plus 必须保持区分")
    void shouldKeepModelVariantsDistinct() {
        assertThat(DeviceModelNormalizer.sameModel("iPhone 13", "iPhone 13 Pro")).isFalse();
        assertThat(DeviceModelNormalizer.sameModel("iPhone 13 Pro", "iPhone 13 Pro Max")).isFalse();
        assertThat(DeviceModelNormalizer.sameModel("Mate 60", "Mate 60 Pro")).isFalse();
        assertThat(DeviceModelNormalizer.sameModel("Galaxy S23", "Galaxy S23 Ultra")).isFalse();
        assertThat(DeviceModelNormalizer.sameModel("小米 13", "小米 13 Pro")).isFalse();
        assertThat(DeviceModelNormalizer.sameModel("iPhone 14", "iPhone 15")).isFalse();
    }

    @Test
    @DisplayName("空值语义：空白输入归一为 null（表示'不按该维度过滤'），不是空字符串")
    void shouldReturnNullForBlankInput() {
        assertThat(DeviceModelNormalizer.normalize(null)).isNull();
        assertThat(DeviceModelNormalizer.normalize("")).isNull();
        assertThat(DeviceModelNormalizer.normalize("   ")).isNull();
        assertThat(DeviceModelNormalizer.normalize("　　")).isNull();
        assertThat(DeviceModelNormalizer.normalize("---")).isNull();
        assertThat(DeviceModelNormalizer.sameModel(null, null)).isFalse();
    }

    @Test
    @DisplayName("规范化结果可读：保留型号主体，只去掉书写差异")
    void shouldProduceReadableKey() {
        assertThat(DeviceModelNormalizer.normalize(" iPhone 13 Pro ")).isEqualTo("iphone13pro");
        assertThat(DeviceModelNormalizer.normalize("小米 13")).isEqualTo("小米13");
        assertThat(DeviceModelNormalizer.normalize("Redmi Note 12 Turbo")).isEqualTo("redminote12turbo");
    }
}
