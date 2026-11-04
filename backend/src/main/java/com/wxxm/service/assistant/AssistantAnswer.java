package com.wxxm.service.assistant;

import com.wxxm.common.JsonSupport;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 结构化回答的 Schema 约束与解析校验（`T-P504` 生成侧 / `ADR-0073` / 设计 35 §5）。
 *
 * <p><b>双层防线</b>：Schema（Ollama `format` 约束解码）让模型**大概率**输出合法结构；
 * 本类解析时仍做**严格校验**——小模型偶发越出 schema，"大概率"不是安全边界。
 *
 * <p><b>解析失败绝不伪装成正常回答</b>：任何结构问题抛
 * {@link StructureInvalidException}（上层映射 `GENERATION_FAILED` + `STRUCTURE_INVALID`），
 * 不补默认值、不降级成自由文本。
 */
public final class AssistantAnswer {

    private AssistantAnswer() {
    }

    /** 证据充分性闭集。 */
    public static final Set<String> SUFFICIENCY = Set.of("sufficient", "partial", "insufficient");
    /** 置信度闭集。 */
    public static final Set<String> CONFIDENCE = Set.of("low", "medium", "high");

    /**
     * 模型输出的结构化回答（已通过校验）。
     *
     * @param summary             故障分析摘要
     * @param evidenceSufficiency 模型自评证据充分性（**只是 answerType 判定的输入之一**，不是结论）
     * @param possibleCauses      可能原因
     * @param inspectionSteps     检查步骤
     * @param repairSuggestions   维修建议
     * @param warnings            安全提示
     * @param missingInformation  缺失信息（无答案时的"建议人工检查项"载体）
     * @param notes               资料冲突等补充说明
     * @param confidence          置信度
     */
    public record Parsed(String summary, String evidenceSufficiency, List<Item> possibleCauses,
                         List<Item> inspectionSteps, List<Item> repairSuggestions, List<Item> warnings,
                         List<String> missingInformation, String notes, String confidence) {
    }

    /** 单条建议：文本 + 引用标签（refs 只能是上下文里的 K 标签，由 CitationBinder 校验）。 */
    public record Item(String text, List<String> refs) {
    }

    /** 结构非法（坏 JSON / 缺必填字段 / 枚举越界）。 */
    public static class StructureInvalidException extends RuntimeException {
        public StructureInvalidException(String message) {
            super(message);
        }

        public StructureInvalidException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Ollama `format` 用的 JSON Schema（约束解码；字段口径与 {@link #parse} 严格一致）。 */
    public static String jsonSchema() {
        return """
                {
                  "type": "object",
                  "properties": {
                    "summary": {"type": "string", "description": "故障分析摘要，200字以内"},
                    "evidenceSufficiency": {"type": "string", "enum": ["sufficient", "partial", "insufficient"]},
                    "possibleCauses": {"type": "array", "items": {"type": "object", "properties": {
                      "text": {"type": "string"}, "refs": {"type": "array", "items": {"type": "string"}}}, "required": ["text"]}},
                    "inspectionSteps": {"type": "array", "items": {"type": "object", "properties": {
                      "text": {"type": "string"}, "refs": {"type": "array", "items": {"type": "string"}}}, "required": ["text"]}},
                    "repairSuggestions": {"type": "array", "items": {"type": "object", "properties": {
                      "text": {"type": "string"}, "refs": {"type": "array", "items": {"type": "string"}}}, "required": ["text"]}},
                    "warnings": {"type": "array", "items": {"type": "object", "properties": {
                      "text": {"type": "string"}, "refs": {"type": "array", "items": {"type": "string"}}}, "required": ["text"]}},
                    "missingInformation": {"type": "array", "items": {"type": "string"}},
                    "notes": {"type": "string"},
                    "confidence": {"type": "string", "enum": ["low", "medium", "high"]}
                  },
                  "required": ["summary", "evidenceSufficiency", "possibleCauses", "inspectionSteps",
                               "repairSuggestions", "warnings", "missingInformation", "confidence"]
                }
                """;
    }

    /** 解析并严格校验。任何结构问题抛 {@link StructureInvalidException}。 */
    public static Parsed parse(String text) {
        JsonNode root;
        try {
            root = JsonSupport.readTree(text);
        } catch (RuntimeException ex) {
            throw new StructureInvalidException("生成结果不是合法 JSON：" + ex.getMessage(), ex);
        }
        if (root == null || !root.isObject()) {
            throw new StructureInvalidException("生成结果不是 JSON 对象");
        }
        String summary = requireString(root, "summary");
        String sufficiency = requireString(root, "evidenceSufficiency");
        if (!SUFFICIENCY.contains(sufficiency)) {
            throw new StructureInvalidException("evidenceSufficiency 越界：" + sufficiency);
        }
        String confidence = root.path("confidence").asString("");
        if (!CONFIDENCE.contains(confidence)) {
            throw new StructureInvalidException("confidence 越界：" + confidence);
        }
        return new Parsed(
                summary,
                sufficiency,
                parseItems(root, "possibleCauses"),
                parseItems(root, "inspectionSteps"),
                parseItems(root, "repairSuggestions"),
                parseItems(root, "warnings"),
                parseStrings(root, "missingInformation"),
                root.path("notes").asString(""),
                confidence);
    }

    private static List<Item> parseItems(JsonNode root, String field) {
        JsonNode array = root.path(field);
        if (array.isMissingNode()) {
            throw new StructureInvalidException("缺少必填字段：" + field);
        }
        if (!array.isArray()) {
            throw new StructureInvalidException(field + " 不是数组");
        }
        List<Item> items = new ArrayList<>(array.size());
        for (JsonNode node : array) {
            if (!node.isObject()) {
                throw new StructureInvalidException(field + " 内含非对象项");
            }
            String text = requireString(node, "text");
            if (text.isBlank()) {
                throw new StructureInvalidException(field + " 内含空文本项");
            }
            List<String> refs = new ArrayList<>();
            JsonNode refsNode = node.path("refs");
            if (refsNode.isArray()) {
                for (JsonNode ref : refsNode) {
                    String value = ref.asString(null);
                    if (value != null && !value.isBlank()) {
                        refs.add(value.trim());
                    }
                }
            }
            items.add(new Item(text.trim(), refs));
        }
        return items;
    }

    private static List<String> parseStrings(JsonNode root, String field) {
        JsonNode array = root.path(field);
        if (array.isMissingNode()) {
            throw new StructureInvalidException("缺少必填字段：" + field);
        }
        if (!array.isArray()) {
            throw new StructureInvalidException(field + " 不是数组");
        }
        List<String> values = new ArrayList<>(array.size());
        for (JsonNode node : array) {
            String value = node.asString(null);
            if (value != null && !value.isBlank()) {
                values.add(value.trim());
            }
        }
        return values;
    }

    private static String requireString(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || !value.isTextual() || value.asString().isBlank()) {
            throw new StructureInvalidException("缺少必填字段或为空：" + field);
        }
        return value.asString();
    }
}
