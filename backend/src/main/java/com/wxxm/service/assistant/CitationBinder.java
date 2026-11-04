package com.wxxm.service.assistant;

import com.wxxm.service.assistant.RagContextBuilder.LabeledFragment;
import com.wxxm.vo.KnowledgeHitVO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 引用绑定（`T-P504` 生成侧 / `ADR-0073` §3 / 设计 35 §6）——P5 最核心的可靠性组件。
 *
 * <p>链路：模型 refs 标签 → 本次上下文标签集 → 检索真实命中（chunkId）→ 引用卡。
 *
 * <p><b>四条拒绝规则全部在这里执行</b>：
 * <ol>
 *   <li>模型输出不存在的标签 → 剔除并计数（伪造引用 ID 无效）；</li>
 *   <li>候选集本身就是本次检索结果（P4 保证只含 `status=2 AND enabled=1` 的现行文档）
 *       → 停用文档 / 失效版本天然不在候选集；</li>
 *   <li>引用卡字段全部来自检索命中（后端真实数据）——模型无权提供文档名/链接/页码；</li>
 *   <li>某条建议的 refs 全被剔除 → 保留文本但标 {@code unverified=true}，
 *       前端必须提示"无有效来源支撑"。</li>
 * </ol>
 */
public class CitationBinder {

    /** 绑定后的单条建议。 */
    public record BoundItem(String text, List<String> validRefs, boolean unverified) {
    }

    /** 引用卡：后端从检索命中构造（模型给的文档名/链接/页码一律无效）。 */
    public record CitationCard(String label, Long chunkId, Long documentId, String title, String docVersion,
                               String docTypeLabel, String sectionPath, Integer pageNo, String content,
                               double similarity, String scopeMatch, String source) {

        public static CitationCard of(String label, KnowledgeHitVO hit) {
            return new CitationCard(label, hit.chunkId(), hit.documentId(), hit.title(), hit.docVersion(),
                    hit.docTypeLabel(), hit.sectionPath(), hit.pageNo(), hit.content(),
                    hit.similarity(), hit.scopeMatch(), hit.source());
        }
    }

    /** 绑定结果。 */
    public record Bound(List<BoundItem> possibleCauses, List<BoundItem> inspectionSteps,
                        List<BoundItem> repairSuggestions, List<BoundItem> warnings,
                        List<CitationCard> citations, int rejectedCitationCount,
                        int unverifiedItemCount) {

        /** 有有效引用（非 unverified）的建议覆盖的"节类别"数（answerType 判定依据之一）。 */
        public int verifiedSectionCount() {
            int count = 0;
            if (hasVerified(possibleCauses)) {
                count++;
            }
            if (hasVerified(inspectionSteps)) {
                count++;
            }
            if (hasVerified(repairSuggestions)) {
                count++;
            }
            return count;
        }

        /** 三个内容节是否全部为空（无任何可展示内容）。 */
        public boolean contentEmpty() {
            return possibleCauses.isEmpty() && inspectionSteps.isEmpty() && repairSuggestions.isEmpty();
        }

        private static boolean hasVerified(List<BoundItem> items) {
            for (BoundItem item : items) {
                if (!item.validRefs().isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * 执行绑定。
     *
     * @param answer    已校验的模型输出
     * @param fragments 本次上下文片段（标签 → 检索命中；**唯一合法的引用来源**）
     */
    public static Bound bind(AssistantAnswer.Parsed answer, List<LabeledFragment> fragments) {
        Map<String, KnowledgeHitVO> candidates = new HashMap<>();
        for (LabeledFragment fragment : fragments) {
            candidates.put(fragment.label(), fragment.hit());
        }

        int[] rejected = {0};
        List<BoundItem> causes = bindItems(answer.possibleCauses(), candidates, rejected);
        List<BoundItem> steps = bindItems(answer.inspectionSteps(), candidates, rejected);
        List<BoundItem> suggestions = bindItems(answer.repairSuggestions(), candidates, rejected);
        List<BoundItem> warnings = bindItems(answer.warnings(), candidates, rejected);

        // 引用卡按上下文顺序输出（K1 在前），一标签一卡，去重
        List<CitationCard> citations = new ArrayList<>(fragments.size());
        for (LabeledFragment fragment : fragments) {
            citations.add(CitationCard.of(fragment.label(), fragment.hit()));
        }

        int unverified = countUnverified(causes) + countUnverified(steps)
                + countUnverified(suggestions) + countUnverified(warnings);
        return new Bound(causes, steps, suggestions, warnings, citations, rejected[0], unverified);
    }

    private static List<BoundItem> bindItems(List<AssistantAnswer.Item> items,
                                             Map<String, KnowledgeHitVO> candidates, int[] rejected) {
        List<BoundItem> bound = new ArrayList<>(items.size());
        for (AssistantAnswer.Item item : items) {
            List<String> validRefs = new ArrayList<>(item.refs().size());
            for (String ref : item.refs()) {
                // 大小写不敏感：模型偶发输出 k1/K1 混写；标签本身是闭集，归一不是放水
                String normalized = ref == null ? "" : ref.trim().toUpperCase();
                if (candidates.containsKey(normalized) && !validRefs.contains(normalized)) {
                    validRefs.add(normalized);
                } else if (!candidates.containsKey(normalized)) {
                    rejected[0]++;
                }
            }
            // unverified = 该条没有任何有效来源支撑（refs 全被剔除，或模型压根没给 refs）
            boolean unverified = validRefs.isEmpty();
            bound.add(new BoundItem(item.text(), validRefs, unverified));
        }
        return bound;
    }

    private static int countUnverified(List<BoundItem> items) {
        int count = 0;
        for (BoundItem item : items) {
            if (item.unverified()) {
                count++;
            }
        }
        return count;
    }
}
