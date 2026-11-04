package com.wxxm.service.knowledge.parse;

import com.wxxm.service.knowledge.KnowledgeFileType;

import java.io.IOException;
import java.io.InputStream;

/**
 * 文档解析器（`T-P401`）。
 *
 * <p>契约：**不抛"未知异常"**——所有失败都要带可读原因（进 `kb_document.parse_error`），
 * 由 {@link DocumentParserRegistry} 统一收敛；解析器本身不写库、不碰存储。
 *
 * <p>实现必须按原文顺序输出块，并给出 `charStart/charEnd`（相对清洗后全文），
 * 否则 chunk 的"原文位置"就不可追溯。
 */
public interface DocumentParser {

    /**
     * 是否支持该类型。
     *
     * @param type 文件类型
     * @return true = 支持
     */
    boolean supports(KnowledgeFileType type);

    /**
     * 解析。
     *
     * @param in  文件流（**不关闭**，由调用方管理）
     * @param type 类型
     * @return 结构化结果（可能 blocks 为空——由上层判为"无有效内容"）
     * @throws IOException 解析库/IO 失败
     */
    ParsedDocument parse(InputStream in, KnowledgeFileType type) throws IOException;
}
