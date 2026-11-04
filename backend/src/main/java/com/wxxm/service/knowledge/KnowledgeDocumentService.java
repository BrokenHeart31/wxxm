package com.wxxm.service.knowledge;

import com.wxxm.common.PageQuery;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.KnowledgeConflictException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.entity.KbDocument;
import com.wxxm.mapper.KbChunkMapper;
import com.wxxm.mapper.KbDocumentMapper;
import com.wxxm.service.attachment.AttachmentStorage;
import com.wxxm.service.attachment.FileSignature;
import com.wxxm.service.attachment.ScanGate;
import com.wxxm.service.attachment.StorageException;
import com.wxxm.service.knowledge.chunk.ChunkSplitter;
import com.wxxm.service.knowledge.embed.EmbeddingException;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.parse.DocumentParser;
import com.wxxm.service.knowledge.parse.DocumentParserRegistry;
import com.wxxm.service.knowledge.parse.ParsedDocument;
import com.wxxm.service.knowledge.retrieval.DeviceModelNormalizer;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.vo.KnowledgeChunkVO;
import com.wxxm.vo.KnowledgeDocumentVO;
import com.wxxm.vo.PageResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识文档的导入、索引与生命周期（`T-P401` / `T-P402`）。
 *
 * <p><b>导入链路</b>（与附件同一条安全纪律）：
 * <pre>
 *   大小 → 魔数 → （案例文档）脱敏声明 → **病毒扫描** → 存储 → 建文档行 → 解析 → 分块 → 向量 → 写索引
 * </pre>
 * 扫描在存储之前、存储在建行之前；任何一步失败都落"索引失败"状态并保留原因，
 * **不会**留下"有文档行、可被检索、实际没扫过"的半成品。
 *
 * <p><b>解析与 embedding 在事务外</b>：它们慢且失败不需要回滚；只有"写块 + 改状态"放进
 * {@link KnowledgeIndexStore} 的单一事务里（避免半篇索引）。
 *
 * <p><b>版本</b>：同标题/品牌/型号的新版本索引成功后，旧版本自动停用（`enabled=0`），
 * 检索立即看不到旧内容；旧行与旧块保留，供审计追溯。
 */
@Service
public class KnowledgeDocumentService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDocumentService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final int MAX_TITLE = 255;
    private static final int MAX_SOURCE = 255;
    private static final int MAX_VERSION = 32;
    private static final int HEAD_BYTES = 512;

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final AttachmentStorage storage;
    private final ScanGate scanGate;
    private final DocumentParserRegistry parsers;
    private final ChunkSplitter splitter;
    private final EmbeddingProvider embedding;
    private final Desensitizer desensitizer;
    private final PromptInjectionDetector injectionDetector;
    private final KnowledgeIndexStore indexStore;
    private final KnowledgeIndexStatusService statusService;
    private final com.wxxm.config.KnowledgeProperties properties;

    public KnowledgeDocumentService(KbDocumentMapper documentMapper, KbChunkMapper chunkMapper,
                                    AttachmentStorage storage, ScanGate scanGate,
                                    DocumentParserRegistry parsers, ChunkSplitter splitter,
                                    EmbeddingProvider embedding, Desensitizer desensitizer,
                                    PromptInjectionDetector injectionDetector, KnowledgeIndexStore indexStore,
                                    KnowledgeIndexStatusService statusService,
                                    com.wxxm.config.KnowledgeProperties properties) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.storage = storage;
        this.scanGate = scanGate;
        this.parsers = parsers;
        this.splitter = splitter;
        this.embedding = embedding;
        this.desensitizer = desensitizer;
        this.injectionDetector = injectionDetector;
        this.indexStore = indexStore;
        this.statusService = statusService;
        this.properties = properties;
    }

    /**
     * 导入一份知识文档（同步解析 + 同步索引）。
     *
     * @param file      文件（PDF / DOCX / TXT / MD，≤10MB）
     * @param meta      元数据
     * @param principal 当前主体（仅用于权限校验由控制器完成；此处取操作人）
     * @return 文档视图（`status=3` 表示已接收但索引失败，`parseError` 说明原因）
     */
    public KnowledgeDocumentVO importDocument(MultipartFile file, KnowledgeImportMeta meta,
                                              AuthPrincipal principal) {
        validate(file, meta);
        String actor = AuditActor.current();
        byte[] head = readHead(file);
        KnowledgeFileType type = KnowledgeFileType.sniff(head, file.getOriginalFilename());
        KnowledgeFileType.requireDeclaredMatches(file.getContentType(), type);

        // 案例必须先声明已脱敏——在扫描/存储之前拦，避免未脱敏内容落盘
        if (meta.docType() != null && meta.docType() == 2 && !Boolean.TRUE.equals(meta.desensitized())) {
            throw new BadRequestException("历史维修案例必须先脱敏：请确认已移除客户姓名/手机号/地址/序列号，"
                    + "并显式提交 desensitized=true");
        }

        ScanGate.Result scanned = scanGate.scan(file, "knowledge", meta.docType());
        KbDocument existing = documentMapper.findActiveByHashAndVersion(scanned.sha256(), meta.docVersion());
        if (existing != null) {
            throw KnowledgeConflictException.duplicate(existing.id);
        }
        String key = "kb/" + LocalDate.now().format(DAY) + "/" + scanned.sha256() + type.extension();
        storeObject(key, file, scanned);

        KbDocument document = new KbDocument();
        document.title = meta.title().trim();
        document.docType = meta.docType();
        document.brand = blankToNull(meta.brand());
        document.deviceModel = blankToNull(meta.deviceModel());
        document.docVersion = meta.docVersion() == null || meta.docVersion().isBlank() ? "v1" : meta.docVersion().trim();
        document.source = meta.source().trim();
        document.fileName = FileSignature.sanitizeFileName(file.getOriginalFilename());
        document.mimeType = type.mime();
        document.sizeBytes = scanned.size();
        document.fileHash = scanned.sha256();
        document.storageKey = key;
        document.status = 0;
        document.chunkCount = 0;
        document.enabled = 1;
        document.createdBy = actor;
        document.updatedBy = actor;
        try {
            documentMapper.insert(document);
        } catch (DuplicateKeyException ex) {
            KbDocument raced = documentMapper.findActiveByHashAndVersion(scanned.sha256(), document.docVersion);
            throw KnowledgeConflictException.duplicate(raced == null ? 0L : raced.id);
        }
        log.info("知识文档已入库 documentId={} docType={} size={} sha256={} scan=CLEAN stored=true",
                document.id, document.docType, scanned.size(), scanned.sha256());

        index(document, type, actor);
        statusService.invalidate();
        return view(documentMapper.findById(document.id));
    }

    /**
     * 重建索引（解析 + 分块 + 向量全部重做）。
     *
     * @param id 文档 id
     * @return 最新视图
     */
    public KnowledgeDocumentVO reindex(Long id) {
        KbDocument document = requireDocument(id);
        if (document.enabled != null && document.enabled == 0) {
            throw KnowledgeConflictException.state("文档已停用，请先启用再重建索引");
        }
        KnowledgeFileType type = typeOf(document.mimeType);
        index(document, type, AuditActor.current());
        statusService.invalidate();
        return view(documentMapper.findById(id));
    }

    /**
     * 启用 / 停用。
     *
     * @param id      文档 id
     * @param enabled true 启用 / false 停用
     * @return 最新视图
     */
    public KnowledgeDocumentVO setEnabled(Long id, boolean enabled) {
        KbDocument document = requireDocument(id);
        if (enabled && (document.chunkCount == null || document.chunkCount == 0)) {
            throw KnowledgeConflictException.state("文档没有可检索的片段，请先重建索引");
        }
        // 启用旧模型索引的文档 = 让它以"检索永远搜不到"的状态回到可用列表，必须拦住
        if (enabled && !indexedWithCurrentModel(document)) {
            throw KnowledgeConflictException.state("该文档的索引不属于当前 embedding 模型（当前 "
                    + embedding.modelId() + "），请先重建索引再启用");
        }
        documentMapper.updateEnabled(id, enabled ? 1 : 0, enabled ? 2 : 4, AuditActor.current());
        statusService.invalidate();
        log.info("知识文档{} documentId={}", enabled ? "启用" : "停用", id);
        return view(documentMapper.findById(id));
    }

    /** 统一出口：所有对外视图都带"是否需重建"的判定（模型口径只有一处）。 */
    private KnowledgeDocumentVO view(KbDocument document) {
        return KnowledgeDocumentVO.of(document, embedding.modelId(), embedding.dimension());
    }

    private boolean indexedWithCurrentModel(KbDocument document) {
        return embedding.modelId().equals(document.embeddingModel)
                && document.embeddingDim != null && document.embeddingDim == embedding.dimension();
    }

    /**
     * 列表（管理端）。
     *
     * @param current 页码（1 起）
     * @param size    每页条数（1~100）
     * @param keyword 标题/来源关键字
     * @param status  状态
     * @param docType 类型
     * @param brand   品牌
     * @param enabled 可用性
     * @return 分页结果
     */
    public PageResult<KnowledgeDocumentVO> list(long current, long size, String keyword, Integer status,
                                                Integer docType, String brand, Boolean enabled) {
        PageQuery page = PageQuery.of(current, size);
        Integer enabledFilter = enabled == null ? null : (enabled ? 1 : 0);
        List<KbDocument> rows = documentMapper.list(blankToNull(keyword), status, docType,
                blankToNull(brand), enabledFilter, page.offset(), (int) page.size());
        long total = documentMapper.count(blankToNull(keyword), status, docType, blankToNull(brand), enabledFilter);
        return PageResult.of(rows.stream().map(this::view).toList(), total, page.current(), page.size());
    }

    /**
     * 详情（可选带片段预览）。
     *
     * @param id            文档 id
     * @param includeChunks 是否带片段
     * @return 视图 + 片段
     */
    public Detail detail(Long id, boolean includeChunks) {
        KbDocument document = requireDocument(id);
        List<KnowledgeChunkVO> chunks = includeChunks
                ? chunkMapper.findByDocument(id).stream().map(KnowledgeChunkVO::of).toList()
                : List.of();
        return new Detail(view(document), chunks);
    }

    // ================================================================ 内部

    private void index(KbDocument document, KnowledgeFileType type, String actor) {
        documentMapper.markIndexing(document.id, LocalDateTime.now(), actor);
        try (InputStream in = storage.open(document.storageKey)) {
            DocumentParser parser = parsers.require(type);
            ParsedDocument parsed = parser.parse(in, type);
            if (parsed.blocks().isEmpty()) {
                fail(document.id, type == KnowledgeFileType.PDF
                        ? "未能从 PDF 提取到文本（可能是扫描件，需先 OCR）"
                        : "文档没有可提取的文本内容", actor);
                return;
            }
            if (document.docType != null && document.docType == 2) {
                parsed = mask(parsed);
            }
            long risky = parsed.blocks().stream().filter(b -> injectionDetector.risky(b.text())).count();
            if (risky > 0) {
                log.warn("知识文档含疑似提示词注入片段 documentId={} blocks={}", document.id, risky);
            }
            List<ChunkSplitter.ChunkSpec> specs = splitter.split(parsed);
            if (specs.isEmpty()) {
                fail(document.id, "分块结果为空（文档可能只含图片或格式异常）", actor);
                return;
            }
            List<String> texts = specs.stream().filter(s -> s.blockType() != 3)
                    .map(ChunkSplitter.ChunkSpec::content).toList();
            if (texts.isEmpty()) {
                // 只有标题、没有正文：分块"成功"但一个可检索片段都没有。
                // 旧实现会把它标成 status=2（已索引）+ chunkCount=0，管理员看到"已索引"却永远搜不到（审测 P2-08）。
                fail(document.id, "文档只有标题、没有可检索正文（0 个片段），已判定为索引失败；请补充正文后重新导入", actor);
                return;
            }
            List<float[]> vectors = embedding.embedBatch(texts, properties.getEmbedding().getBatchSize());
            if (vectors.size() != texts.size()) {
                fail(document.id, "向量数量与片段数量不一致（索引中止，未写入半篇索引）", actor);
                return;
            }
            int searchable = indexStore.replaceIndex(document.id, specs, vectors,
                    embedding.modelId(), embedding.dimension(), actor,
                    DeviceModelNormalizer.normalize(document.brand),
                    DeviceModelNormalizer.normalize(document.deviceModel));
            supersedeOldVersions(document, actor);
            log.info("知识索引完成 documentId={} chunks={} model={} dim={} semantic={}",
                    document.id, searchable, embedding.modelId(), embedding.dimension(), embedding.semantic());
        } catch (EmbeddingException ex) {
            fail(document.id, "索引失败（embedding 不可用）：" + ex.getMessage(), actor);
        } catch (StorageException.NotFound ex) {
            fail(document.id, "原始文件不可用（存储对象缺失），无法重建索引", actor);
        } catch (IOException ex) {
            fail(document.id, "解析失败：" + ex.getMessage(), actor);
        } catch (RuntimeException ex) {
            log.error("知识索引异常 documentId={}", document.id, ex);
            fail(document.id, "索引失败：" + ex.getClass().getSimpleName(), actor);
        }
    }

    /** 案例文档二次脱敏：按块替换并重算偏移（保证 chunk 的原文位置仍指向脱敏后文本）。 */
    private ParsedDocument mask(ParsedDocument parsed) {
        List<ParsedDocument.Block> blocks = new ArrayList<>(parsed.blocks().size());
        int cursor = 0;
        int replaced = 0;
        for (ParsedDocument.Block block : parsed.blocks()) {
            Desensitizer.Result masked = desensitizer.mask(block.text());
            replaced += masked.count();
            String text = masked.text();
            int start = cursor;
            int end = start + text.length();
            blocks.add(new ParsedDocument.Block(block.type(), text, block.level(), block.pageNo(), start, end));
            cursor = end + 2;
        }
        if (replaced > 0) {
            log.info("案例文档脱敏替换 {} 处（手机号/姓名/地址/序列号）", replaced);
        }
        return new ParsedDocument(blocks, parsed.pageCount(), cursor);
    }

    private void supersedeOldVersions(KbDocument document, String actor) {
        for (KbDocument old : documentMapper.findOtherActiveVersions(document.title, document.brand,
                document.deviceModel, document.docVersion)) {
            documentMapper.supersede(old.id, actor);
            log.info("知识文档旧版本已停用 documentId={} version={} 由 documentId={} 取代",
                    old.id, old.docVersion, document.id);
        }
    }

    private void fail(Long documentId, String reason, String actor) {
        String trimmed = reason == null ? "未知原因" : reason;
        if (trimmed.length() > 500) {
            trimmed = trimmed.substring(0, 500);
        }
        documentMapper.markFailed(documentId, trimmed, actor);
        log.warn("知识索引失败 documentId={} reason={}", documentId, trimmed);
    }

    private void storeObject(String key, MultipartFile file, ScanGate.Result scanned) {
        try (InputStream content = file.getInputStream()) {
            storage.store(key, content, scanned.size(), scanned.sha256());
        } catch (StorageException ex) {
            log.error("知识文档落盘失败 size={} provider={} reason={}", scanned.size(), storage.provider(),
                    ex.getClass().getSimpleName(), ex);
            throw new IllegalStateException("知识文档写入失败", ex);
        } catch (IOException ex) {
            throw new BadRequestException("读取上传内容失败");
        }
    }

    private static byte[] readHead(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(HEAD_BYTES);
        } catch (IOException ex) {
            throw new BadRequestException("读取上传内容失败");
        }
    }

    private void validate(MultipartFile file, KnowledgeImportMeta meta) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("file 必填且不能为空");
        }
        FileSignature.requireAllowedSize(file.getSize());
        if (meta == null || meta.title() == null || meta.title().isBlank()) {
            throw new BadRequestException("title 必填");
        }
        if (meta.title().trim().length() > MAX_TITLE) {
            throw new BadRequestException("title 不能超过 " + MAX_TITLE + " 字");
        }
        if (meta.docType() == null || meta.docType() < 1 || meta.docType() > 6) {
            throw new BadRequestException("docType 只能是 1~6（手册/案例/SOP/故障码/质检规范/政策）");
        }
        if (meta.source() == null || meta.source().isBlank()) {
            throw new BadRequestException("source 必填：知识必须可溯源，不接受无来源文档");
        }
        if (meta.source().trim().length() > MAX_SOURCE) {
            throw new BadRequestException("source 不能超过 " + MAX_SOURCE + " 字");
        }
        if (meta.docVersion() != null && meta.docVersion().trim().length() > MAX_VERSION) {
            throw new BadRequestException("docVersion 不能超过 " + MAX_VERSION + " 字");
        }
    }

    private KbDocument requireDocument(Long id) {
        KbDocument document = documentMapper.findById(id);
        if (document == null) {
            throw new NotFoundException("知识文档不存在");
        }
        return document;
    }

    private static KnowledgeFileType typeOf(String mime) {
        for (KnowledgeFileType type : KnowledgeFileType.values()) {
            if (type.mime().equals(mime)) {
                return type;
            }
        }
        throw new BadRequestException("文档类型不可识别：" + mime);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * 详情载体。
     *
     * @param document 文档元数据
     * @param chunks   片段（未请求时为空）
     */
    public record Detail(KnowledgeDocumentVO document, List<KnowledgeChunkVO> chunks) {
    }
}
