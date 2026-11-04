package com.wxxm.service.knowledge;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.KnowledgeConflictException;
import com.wxxm.entity.KbDocument;
import com.wxxm.entity.KbIndexRun;
import com.wxxm.mapper.KbDocumentMapper;
import com.wxxm.mapper.KbIndexRunMapper;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.vo.KnowledgeIndexRunVO;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 批量重建索引（`T-P403` 二轮 / `ADR-0071`）。
 *
 * <p><b>为什么异步</b>：一篇 10MB 手册的分块向量化在 CPU 上要几十秒，25 篇就是十几分钟，
 * 同步 HTTP 请求会先被网关/浏览器超时掐断，而服务端还在跑——用户看到"失败"、库里却在变，
 * 这是最难排查的一类状态。改为"立即返回 runId + 轮询进度"。
 *
 * <p><b>可恢复性</b>：
 * <ul>
 *   <li>单篇是"先删后插"的**单事务**（{@link KnowledgeIndexStore#replaceIndex}），
 *       中断只会留下"这篇还是旧状态"，不会留下半篇；</li>
 *   <li>重跑 `scope=STALE` 只挑"模型不一致或失败"的文档，不会重复插入；</li>
 *   <li>进程重启后，`status=0` 的幽灵任务在下次发起时被标记为 3（中断），不假装成功；</li>
 *   <li>进度是**逐篇落库**的，不是结束时一次性写。</li>
 * </ul>
 *
 * <p><b>单飞</b>：同一时刻只允许一个任务，避免两个线程同时替换同一篇文档的片段。
 */
@Service
public class KnowledgeRebuildService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRebuildService.class);
    private static final int DEFAULT_MAX_DOCS = 100;
    private static final int HARD_MAX_DOCS = 500;

    private final KbDocumentMapper documentMapper;
    private final KbIndexRunMapper runMapper;
    private final KnowledgeDocumentService documentService;
    private final EmbeddingProvider embeddingProvider;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "kb-reindex");
        thread.setDaemon(true);
        return thread;
    });

    public KnowledgeRebuildService(KbDocumentMapper documentMapper, KbIndexRunMapper runMapper,
                                   KnowledgeDocumentService documentService,
                                   EmbeddingProvider embeddingProvider) {
        this.documentMapper = documentMapper;
        this.runMapper = runMapper;
        this.documentService = documentService;
        this.embeddingProvider = embeddingProvider;
    }

    /**
     * 发起一次批量重建。
     *
     * @param scope     STALE（默认，只补旧模型/失败）/ ALL / BRAND / DOC_TYPE
     * @param scopeValue BRAND 时为品牌，DOC_TYPE 时为 1~6
     * @param maxDocs   本次最多处理多少篇（1~500）
     * @param actor     发起人（写入任务记录）
     * @return 任务视图（此时 totalDocs 已知，进度为 0）
     */
    public KnowledgeIndexRunVO start(String scope, String scopeValue, Integer maxDocs, String actor) {
        String normalized = normalizeScope(scope);
        String value = normalizeScopeValue(normalized, scopeValue);
        int limit = maxDocs == null ? DEFAULT_MAX_DOCS : Math.max(1, Math.min(maxDocs, HARD_MAX_DOCS));

        if (runMapper.countRunning() > 0) {
            throw KnowledgeConflictException.state("已有重建任务正在进行，请等待其完成或查看进度");
        }
        // 上一次进程崩溃留下的"进行中"记录先结清，再开新任务
        runMapper.abandonRunning();

        List<KbDocument> candidates = documentMapper.findRebuildCandidates(normalized, value,
                embeddingProvider.modelId(), embeddingProvider.dimension(), limit);
        KbIndexRun run = new KbIndexRun();
        run.modelId = embeddingProvider.modelId();
        run.modelRevision = embeddingProvider.revision();
        run.dimension = embeddingProvider.dimension();
        run.scope = normalized;
        run.scopeValue = value;
        run.forceRebuild = "STALE".equals(normalized) ? 0 : 1;
        run.totalDocs = candidates.size();
        run.createdBy = actor;
        runMapper.insert(run);

        if (candidates.isEmpty()) {
            runMapper.finish(run.id, 1, null, 0, 0, 0, 0);
            log.info("索引重建无事可做 runId={} scope={} model={}", run.id, normalized, run.modelId);
            return KnowledgeIndexRunVO.of(runMapper.findById(run.id));
        }
        log.info("索引重建开始 runId={} scope={} docs={} model={} dim={}", run.id, normalized,
                candidates.size(), run.modelId, run.dimension);

        // 后台线程没有请求上下文：把发起人放进 MDC，写入的 updated_by 才不会退化成 "system"
        String mdcActor = actor;
        worker.submit(() -> execute(run.id, candidates, mdcActor));
        return KnowledgeIndexRunVO.of(runMapper.findById(run.id));
    }

    /** 查询任务进度。 */
    public KnowledgeIndexRunVO status(Long runId) {
        KbIndexRun run = runMapper.findById(runId);
        if (run == null) {
            throw new com.wxxm.common.exception.NotFoundException("重建任务不存在");
        }
        return KnowledgeIndexRunVO.of(run);
    }

    /** 最近任务（状态页用）。 */
    public List<KnowledgeIndexRunVO> recent(int limit) {
        return runMapper.recent(Math.max(1, Math.min(limit, 20))).stream()
                .map(KnowledgeIndexRunVO::of).toList();
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }

    // ================================================================ 内部

    private void execute(Long runId, List<KbDocument> candidates, String actor) {
        MDC.put(AuditActor.MDC_ACTOR, actor);
        int succeeded = 0;
        int failed = 0;
        int skipped = 0;
        int chunks = 0;
        String firstError = null;
        try {
            for (KbDocument document : candidates) {
                try {
                    documentService.reindex(document.id);
                    KbDocument after = documentMapper.findById(document.id);
                    if (after != null && after.status != null && after.status == 2) {
                        succeeded++;
                        chunks += after.chunkCount == null ? 0 : after.chunkCount;
                    } else {
                        failed++;
                        firstError = firstError != null ? firstError : failureReason(after, document);
                    }
                } catch (KnowledgeConflictException ex) {
                    // 期间被停用/删除：不是错误，跳过并如实计数
                    skipped++;
                } catch (RuntimeException ex) {
                    failed++;
                    firstError = firstError != null ? firstError
                            : "文档 #" + document.id + "：" + ex.getClass().getSimpleName();
                    log.warn("索引重建单篇失败 runId={} documentId={} reason={}", runId, document.id,
                            ex.getClass().getSimpleName());
                }
                runMapper.updateProgress(runId, succeeded, failed, skipped, chunks);
            }
            int status = failed == 0 ? 1 : (succeeded > 0 || skipped > 0 ? 2 : 3);
            runMapper.finish(runId, status, firstError, succeeded, failed, skipped, chunks);
            log.info("索引重建结束 runId={} status={} ok={} failed={} skipped={} chunks={}",
                    runId, status, succeeded, failed, skipped, chunks);
        } catch (RuntimeException ex) {
            log.error("索引重建异常终止 runId={}", runId, ex);
            runMapper.finish(runId, 3, "重建异常终止：" + ex.getClass().getSimpleName(),
                    succeeded, failed, skipped, chunks);
        } finally {
            MDC.remove(AuditActor.MDC_ACTOR);
        }
    }

    private static String failureReason(KbDocument after, KbDocument before) {
        if (after == null) {
            return "文档 #" + before.id + " 已不存在";
        }
        String reason = after.parseError == null ? "未知原因" : after.parseError;
        return "文档 #" + before.id + "：" + reason;
    }

    private static String normalizeScope(String scope) {
        String value = scope == null || scope.isBlank() ? "STALE" : scope.trim().toUpperCase(Locale.ROOT);
        return switch (value) {
            case "STALE", "ALL", "BRAND", "DOC_TYPE" -> value;
            default -> throw new BadRequestException("scope 只能是 STALE / ALL / BRAND / DOC_TYPE");
        };
    }

    private static String normalizeScopeValue(String scope, String raw) {
        if ("BRAND".equals(scope)) {
            if (raw == null || raw.isBlank()) {
                throw new BadRequestException("scope=BRAND 时必须提供 brand");
            }
            return raw.trim();
        }
        if ("DOC_TYPE".equals(scope)) {
            if (raw == null || raw.isBlank()) {
                throw new BadRequestException("scope=DOC_TYPE 时必须提供 docType（1~6）");
            }
            try {
                int type = Integer.parseInt(raw.trim());
                if (type < 1 || type > 6) {
                    throw new BadRequestException("docType 只能是 1~6");
                }
                return String.valueOf(type);
            } catch (NumberFormatException ex) {
                throw new BadRequestException("docType 必须是数字 1~6");
            }
        }
        return null;
    }
}
