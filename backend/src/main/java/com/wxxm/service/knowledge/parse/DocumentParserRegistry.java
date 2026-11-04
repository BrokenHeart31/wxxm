package com.wxxm.service.knowledge.parse;

import com.wxxm.service.knowledge.KnowledgeFileType;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 解析器注册表（`T-P401`）：按类型选实现，缺失即失败（不静默跳过）。
 */
@Component
public class DocumentParserRegistry {

    private final List<DocumentParser> parsers;

    public DocumentParserRegistry(List<DocumentParser> parsers) {
        this.parsers = parsers;
    }

    /**
     * 取解析器。
     *
     * @param type 文件类型
     * @return 解析器
     * @throws IllegalStateException 没有实现（配置/装配错误，属系统缺陷）
     */
    public DocumentParser require(KnowledgeFileType type) {
        for (DocumentParser parser : parsers) {
            if (parser.supports(type)) {
                return parser;
            }
        }
        throw new IllegalStateException("没有可用于 " + type + " 的解析器（装配缺陷）");
    }
}
