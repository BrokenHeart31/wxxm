package com.wxxm.unit;

import com.wxxm.service.assistant.AssistantAnswer;
import com.wxxm.service.assistant.CitationBinder;
import com.wxxm.service.assistant.RagContextBuilder;
import com.wxxm.vo.KnowledgeHitVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 引用绑定与结构校验单测（`T-P504` 生成侧 / `ADR-0073` §3——P5 最核心的可靠性要求）。
 *
 * <p>要证明的攻击面全部被挡：
 * 伪造引用 ID、引用不在候选集、全部引用被剔除后的 `unverified` 标记、
 * 坏 JSON / 缺字段不伪装成正常回答。
 */
@DisplayName("P5 引用绑定与结构校验")
class CitationBinderTest {

    private static KnowledgeHitVO hit(long chunkId, long docId) {
        return new KnowledgeHitVO(chunkId, docId, "手册" + docId, 1, "维修手册", "v1", null, null,
                "测试来源", null, "第1章", 1, "断电后重压排线座", 1.0, 0.9, 0.5, 0.5,
                "MODEL", "UNTRUSTED_DOCUMENT", false);
    }

    private static List<RagContextBuilder.LabeledFragment> fragments(KnowledgeHitVO... hits) {
        List<RagContextBuilder.LabeledFragment> list = new java.util.ArrayList<>();
        for (int i = 0; i < hits.length; i++) {
            list.add(new RagContextBuilder.LabeledFragment("K" + (i + 1), hits[i]));
        }
        return list;
    }

    private static AssistantAnswer.Item item(String text, String... refs) {
        return new AssistantAnswer.Item(text, List.of(refs));
    }

    @Test
    @DisplayName("合法引用绑定到真实 chunkId，引用卡由后端数据构造")
    void shouldBindValidRefs() {
        AssistantAnswer.Parsed answer = new AssistantAnswer.Parsed("摘要", "sufficient",
                List.of(item("排线松动", "K1")), List.of(item("重压排线座", "K2")),
                List.of(item("更换屏幕", "K1", "K2")), List.of(), List.of(), "", "medium");
        CitationBinder.Bound bound = CitationBinder.bind(answer,
                fragments(hit(11, 100), hit(22, 200)));

        assertThat(bound.possibleCauses().get(0).validRefs()).containsExactly("K1");
        assertThat(bound.repairSuggestions().get(0).validRefs()).containsExactly("K1", "K2");
        assertThat(bound.rejectedCitationCount()).isZero();
        assertThat(bound.unverifiedItemCount()).isZero();
        assertThat(bound.citations()).hasSize(2);
        assertThat(bound.citations().get(0).chunkId()).isEqualTo(11L);
        assertThat(bound.citations().get(0).documentId()).isEqualTo(100L);
        assertThat(bound.citations().get(0).title()).isEqualTo("手册100");
        // 三个内容节都有有效引用 → 覆盖计数 3
        assertThat(bound.verifiedSectionCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("模型输出不存在的引用标签 → 剔除并计数（伪造 ID 无效）")
    void shouldRejectForgedRefs() {
        AssistantAnswer.Parsed answer = new AssistantAnswer.Parsed("摘要", "sufficient",
                List.of(item("编造的原因", "K9", "K1")), List.of(), List.of(), List.of(),
                List.of(), "", "high");
        CitationBinder.Bound bound = CitationBinder.bind(answer, fragments(hit(11, 100)));

        // K9 不在候选集 → 剔除；K1 合法 → 保留
        assertThat(bound.possibleCauses().get(0).validRefs()).containsExactly("K1");
        assertThat(bound.rejectedCitationCount()).isEqualTo(1);
        // 引用卡只含真实候选（K1），没有 K9
        assertThat(bound.citations()).hasSize(1);
        assertThat(bound.citations().get(0).label()).isEqualTo("K1");
    }

    @Test
    @DisplayName("一条建议的 refs 全被剔除 → unverified=true（保留文本但明示无来源支撑）")
    void shouldMarkUnverifiedWhenAllRefsRejected() {
        AssistantAnswer.Parsed answer = new AssistantAnswer.Parsed("摘要", "partial",
                List.of(item("无来源建议", "K8")), List.of(item("有来源步骤", "K1")),
                List.of(), List.of(), List.of(), "", "low");
        CitationBinder.Bound bound = CitationBinder.bind(answer, fragments(hit(11, 100)));

        assertThat(bound.possibleCauses().get(0).unverified()).isTrue();
        assertThat(bound.possibleCauses().get(0).validRefs()).isEmpty();
        assertThat(bound.inspectionSteps().get(0).unverified()).isFalse();
        assertThat(bound.unverifiedItemCount()).isEqualTo(1);
        assertThat(bound.rejectedCitationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("模型 refs 大小写混写按标签归一（K1 ≡ k1；不是放水，是闭集归一）")
    void shouldNormalizeRefCase() {
        AssistantAnswer.Parsed answer = new AssistantAnswer.Parsed("摘要", "sufficient",
                List.of(item("原因", "k1")), List.of(), List.of(), List.of(), List.of(), "", "medium");
        CitationBinder.Bound bound = CitationBinder.bind(answer, fragments(hit(11, 100)));
        assertThat(bound.possibleCauses().get(0).validRefs()).containsExactly("K1");
        assertThat(bound.rejectedCitationCount()).isZero();
    }

    @Test
    @DisplayName("引用卡字段全部来自检索命中：模型没有任何途径提供文档名/页码")
    void citationCardsComeFromRetrievalOnly() {
        AssistantAnswer.Parsed answer = new AssistantAnswer.Parsed("摘要", "sufficient",
                List.of(item("原因", "K1")), List.of(), List.of(), List.of(), List.of(), "", "medium");
        CitationBinder.Bound bound = CitationBinder.bind(answer, fragments(hit(11, 100)));
        // 模型输出里没有任何文档元数据；引用卡仍有完整可追溯字段
        CitationBinder.CitationCard card = bound.citations().get(0);
        assertThat(card.title()).isEqualTo("手册100");
        assertThat(card.docVersion()).isEqualTo("v1");
        assertThat(card.sectionPath()).isEqualTo("第1章");
        assertThat(card.pageNo()).isEqualTo(1);
        assertThat(card.content()).isEqualTo("断电后重压排线座");
    }

    @Test
    @DisplayName("坏 JSON 抛结构异常（不伪装成正常回答）")
    void shouldRejectBrokenJson() {
        assertThatThrownBy(() -> AssistantAnswer.parse("{\"summary\": \"缺尾巴"))
                .isInstanceOf(AssistantAnswer.StructureInvalidException.class);
    }

    @Test
    @DisplayName("缺少必填字段抛结构异常")
    void shouldRejectMissingFields() {
        String missingSummary = """
                {"evidenceSufficiency":"sufficient","possibleCauses":[],"inspectionSteps":[],
                 "repairSuggestions":[],"warnings":[],"missingInformation":[],"confidence":"low"}
                """;
        assertThatThrownBy(() -> AssistantAnswer.parse(missingSummary))
                .isInstanceOf(AssistantAnswer.StructureInvalidException.class)
                .hasMessageContaining("summary");

        String missingArray = """
                {"summary":"摘要","evidenceSufficiency":"sufficient",
                 "inspectionSteps":[],"repairSuggestions":[],"warnings":[],
                 "missingInformation":[],"confidence":"low"}
                """;
        assertThatThrownBy(() -> AssistantAnswer.parse(missingArray))
                .isInstanceOf(AssistantAnswer.StructureInvalidException.class)
                .hasMessageContaining("possibleCauses");
    }

    @Test
    @DisplayName("枚举越界抛结构异常（evidenceSufficiency / confidence 闭集）")
    void shouldRejectEnumOutOfRange() {
        String badSufficiency = """
                {"summary":"摘要","evidenceSufficiency":"maybe","possibleCauses":[],"inspectionSteps":[],
                 "repairSuggestions":[],"warnings":[],"missingInformation":[],"confidence":"low"}
                """;
        assertThatThrownBy(() -> AssistantAnswer.parse(badSufficiency))
                .isInstanceOf(AssistantAnswer.StructureInvalidException.class)
                .hasMessageContaining("evidenceSufficiency");

        String badConfidence = """
                {"summary":"摘要","evidenceSufficiency":"sufficient","possibleCauses":[],"inspectionSteps":[],
                 "repairSuggestions":[],"warnings":[],"missingInformation":[],"confidence":"certain"}
                """;
        assertThatThrownBy(() -> AssistantAnswer.parse(badConfidence))
                .isInstanceOf(AssistantAnswer.StructureInvalidException.class)
                .hasMessageContaining("confidence");
    }

    @Test
    @DisplayName("合法完整输出解析成功（含 refs 缺省为空数组）")
    void shouldParseValidAnswer() {
        String valid = """
                {"summary":"排线接触不良导致显示异常","evidenceSufficiency":"sufficient",
                 "possibleCauses":[{"text":"排线座松动","refs":["K1"]}],
                 "inspectionSteps":[{"text":"断电后重压排线座"}],
                 "repairSuggestions":[{"text":"更换屏幕总成","refs":["K1"]}],
                 "warnings":[{"text":"拆屏前断开电池","refs":[]}],
                 "missingInformation":["进水史"],"notes":"资料无冲突","confidence":"medium"}
                """;
        AssistantAnswer.Parsed parsed = AssistantAnswer.parse(valid);
        assertThat(parsed.summary()).contains("排线");
        assertThat(parsed.evidenceSufficiency()).isEqualTo("sufficient");
        assertThat(parsed.inspectionSteps().get(0).refs()).isEmpty();
        assertThat(parsed.missingInformation()).containsExactly("进水史");
    }
}
