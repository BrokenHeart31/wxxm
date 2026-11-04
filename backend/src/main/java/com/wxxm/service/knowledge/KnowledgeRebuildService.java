package com.wxxm.service.knowledge;

import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.KnowledgeConflictException;
import com.wxxm.entity.KbDocument;
import com.wxxm.entity.KbIndexRun;
import com.wxxm.mapper.KbDocumentMapper;
import com.wxxm.mapper.KbIndexRunMapper;
import com.wxxm.service.knowledge.embed.EmbeddingProvider;
import com.wxxm.service.knowledge.retrieval.DeviceModelNormalizer;
import com.wxxm.vo.KnowledgeIndexRunVO;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 批量重建索引（`T-P403` 二轮 / `P4` 四轮重写生命周期）。
 *
 * <p><b>本轮修掉的三件事</b>（审测 `P1-04/05/06`）：
 *
 * <ol>
 *   <li><b>互斥是原子的</b>：旧实现"先 countRunning 再 abandonRunning"是 TOCTOU，
 *       三并发实测全部返回 200，并且互相把对方写成"上次进程中断"——那是一条**假审计**。
 *       现在靠 `V12` 的 `uk_kb_run_single`（`status=0` 时生成列 = 1，否则 NULL）：
 *       INSERT 成功即认领成功，冲突即"已有任务"，由数据库保证，多实例同样成立。</li>
 *   <li><b>全量能走完</b>：旧实现 `ORDER BY id ASC LIMIT ≤500`，1000 篇的库永远只重建前 500 篇。
 *       现在按 `id > lastDocumentId` 游标推进，每批 {@code pageSize} 篇，直到取空。</li>
 *   <li><b>崩溃能自愈</b>：心跳（{@code heartbeat_at}）逐篇刷新；只有心跳超期的任务才被判定中断；
 *       超期的 `status=1` 文档被回收成 `status=3` 并写明原因，下次 `STALE` 自动捡起。</li>
 * </ol>
 *
 * <p><b>仍然保持的性质</b>：单篇"先删后插"在**一个事务**里（{@link KnowledgeIndexStore#replaceIndex}），
 * 中断只会留下"这篇还是旧状态"，不会留下半篇；进度逐篇落库，不是结束时一次性写。
 */
@Service
public class KnowledgeRebuildService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRebuildService.class);

    /** 每批从库里取的文档数（游标页大小）。 */
    private static final int PAGE_SIZE = 50;

    private final KbDocumentMapper documentMapper;
    private final KbIndexRunMapper runMapper;
    private final KnowledgeDocumentService documentService;
    private final EmbeddingProvider embeddingProvider;
    private final com.wxxm.config.KnowledgeProperties properties;
    private final KnowledgeIndexStatusService statusService;
    private final AtomicBoolean shutdown = new AtomicBoolean(false);

    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "kb-reindex");
        thread.setDaemon(true);
        return thread;
    });

    public KnowledgeRebuildService(KbDocumentMapper documentMapper, KbIndexRunMapper runMapper,
                                   KnowledgeDocumentService documentService,
                                   EmbeddingProvider embeddingProvider,
                                   com.wxxm.config.KnowledgeProperties properties,
                                   KnowledgeIndexStatusService statusService) {
        this.documentMapper = documentMapper;
        this.runMapper = runMapper;
        this.documentService = documentService;
        this.embeddingProvider = embeddingProvider;
        this.properties = properties;
        this.statusService = statusService;
    }

    /**
     * 发起一次批量重建。
     *
     * @param scope      STALE（默认，只补旧模型/失败）/ ALL / BRAND / DOC_TYPE
     * @param scopeValue BRAND 时为品牌，DOC_TYPE 时为 1~6
     * @param maxDocs   本次最多处理多少篇（null / ≤0 = 全部；仅为灰度或测试保留）
     * @param actor     发起人（写入任务记录）
     * @return 任务视图（此时 totalDocs 已知，进度为 0）
     */
    public KnowledgeIndexRunVO start(String scope, String scopeValue, Integer maxDocs, String actor) {
        String normalized = normalizeScope(scope);
        String value = normalizeScopeValue(normalized, scopeValue);
        String valueNorm = "BRAND".equals(normalized) ? DeviceModelNormalizer.normalize(value) : null;
        int limit = maxDocs == null || maxDocs <= 0 ? 0 : maxDocs;

        // ① 把**心跳超期**的运行中任务判为中断；② 回收超期的 status=1 文档
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(properties.getRebuild().getLeaseSeconds());
        int expiredRuns = runMapper.expireStale(cutoff, "任务心跳超时（进程退出或卡死），已判定为中断；可重新发起重建");
        int recoveredDocs = documentMapper.resetStaleIndexing(cutoff,
                "索引中断（进程退出或任务超时），该文档已自动回到可重建状态，请重新发起重建");
        if (expiredRuns > 0 || recoveredDocs > 0) {
            log.warn("重建前置回收：过期任务 {} 条，残留“索引中”文档 {} 篇", expiredRuns, recoveredDocs);
            statusService.invalidate();
        }

        String modelId = embeddingProvider.modelId();
        int dimension = embeddingProvider.dimension();
        long total = documentMapper.countRebuildCandidates(normalized, value, valueNorm, modelId, dimension);

        KbIndexRun run = new KbIndexRun();
        run.modelId = modelId;
        run.modelRevision = embeddingProvider.revision();
        run.dimension = dimension;
        run.scope = normalized;
        run.scopeValue = value;
        run.forceRebuild = "STALE".equals(normalized) ? 0 : 1;
        run.totalDocs = (int) total;
        run.heartbeatAt = LocalDateTime.now();
        run.leaseOwner = leaseOwner();
        run.createdBy = actor;
        try {
            runMapper.insert(run);
        } catch (DuplicateKeyException ex) {
            // uk_kb_run_single：同一时刻只允许一条 status=0，数据库替我们做了原子认领
            KbIndexRun running = runMapper.findLatest();
            throw KnowledgeConflictException.state("已有重建任务正在进行（runId="
                    + (running == null ? "?" : running.id) + "），请等待其完成或查看进度");
        }

        if (total == 0) {
            runMapper.finish(run.id, 1, null, 0, 0, 0, 0);
            statusService.invalidate();
            log.info("索引重建无事可做 runId={} scope={} model={}", run.id, normalized, modelId);
            return KnowledgeIndexRunVO.of(runMapper.findById(run.id));
        }
        log.info("索引重建开始 runId={} scope={} docs={} model={} dim={} leaseOwner={}",
                run.id, normalized, total, modelId, dimension, run.leaseOwner);

        // 后台线程没有请求上下文：把发起人放进 MDC，写入的 updated_by 才不会退化成 "system"
        worker.submit(() -> execute(run.id, normalized, value, valueNorm, limit, actor));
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
        shutdown.set(true);
        worker.shutdownNow();
    }

    // ================================================================ 内部

    /**
     * 执行一次重建：**按 id 游标分页**取候选，直到取空。
     *
     * <p>为什么不用 OFFSET：`STALE` 的候选集会在处理过程中收缩（重建成功的文档不再满足条件），
     * 用 OFFSET 会漏掉后面的文档；游标只前进不回退，天然避免这个问题。
     */
    private void execute(Long runId, String scope, String value, String valueNorm, int maxDocs, String actor) {
        MDC.put(AuditActor.MDC_ACTOR, actor);
        int succeeded = 0;
        int failed = 0;
        int skipped = 0;
        int chunks = 0;
        int processed = 0;
        String firstError = null;
        Long afterId = null;
        boolean lostLease = false;
        String modelId = embeddingProvider.modelId();
        int dimension = embeddingProvider.dimension();
        try {
            while (!shutdown.get()) {
                List<KbDocument> page = documentMapper.findRebuildBatch(scope, value, valueNorm, modelId,
                        dimension, afterId, PAGE_SIZE);
                if (page.isEmpty()) {
                    break;
                }
                for (KbDocument document : page) {
                    afterId = document.id;
                    processed++;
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
                    int touched = runMapper.heartbeat(runId, succeeded, failed, skipped, chunks, afterId);
                    if (touched == 0) {
                        // 任务已被判定中断（心跳超期后被别的请求回收），停止写入，避免"复活"一条已中断的记录
                        lostLease = true;
                        log.warn("索引重建失去租约，停止执行 runId={} processed={}", runId, processed);
                        break;
                    }
                    if (maxDocs > 0 && processed >= maxDocs) {
                        log.info("索引重建达到本次上限 runId={} maxDocs={}", runId, maxDocs);
                        break;
                    }
                }
                if (lostLease || (maxDocs > 0 && processed >= maxDocs)) {
                    break;
                }
                if (shutdown.get()) {
                    break;
                }
            }
            if (lostLease) {
                return;
            }
            if (shutdown.get()) {
                runMapper.finish(runId, 3, "服务停止，任务中断（已完成 " + succeeded + " 篇）；可重新发起，STALE 会续做",
                        succeeded, failed, skipped, chunks);
                statusService.invalidate();
                return;
            }
            int status = failed == 0 ? 1 : (succeeded > 0 || skipped > 0 ? 2 : 3);
            runMapper.finish(runId, status, firstError, succeeded, failed, skipped, chunks);
            statusService.invalidate();
            log.info("索引重建结束 runId={} status={} ok={} failed={} skipped={} chunks={}",
                    runId, status, succeeded, failed, skipped, chunks);
        } catch (RuntimeException ex) {
            log.error("索引重建异常终止 runId={}", runId, ex);
            runMapper.finish(runId, 3, "重建异常终止：" + ex.getClass().getSimpleName(),
                    succeeded, failed, skipped, chunks);
            statusService.invalidate();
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

    /** 租约持有者标识：主机 + 进程 + 短随机串（多实例时能看出是谁在跑）。 */
    private static String leaseOwner() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception ex) {
            host = "unknown";
        }
        return host + "/" + ManagementFactory.getRuntimeMXBean().getName();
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
