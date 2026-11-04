package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.dto.KnowledgeSearchRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.knowledge.KnowledgeDocumentService;
import com.wxxm.service.knowledge.KnowledgeImportMeta;
import com.wxxm.service.knowledge.KnowledgeIndexStatusService;
import com.wxxm.service.knowledge.KnowledgeOrderSuggestionService;
import com.wxxm.service.knowledge.KnowledgeRebuildService;
import com.wxxm.service.knowledge.KnowledgeSearchService;
import com.wxxm.vo.KnowledgeDocumentVO;
import com.wxxm.vo.KnowledgeIndexRunVO;
import com.wxxm.vo.KnowledgeIndexStatusVO;
import com.wxxm.vo.KnowledgeOrderSuggestionVO;
import com.wxxm.vo.KnowledgeSearchResponse;
import com.wxxm.vo.PageResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 知识库端点（`T-P401`~`T-P405`；契约 `v2.5` §10）。
 *
 * <p>权限只有两个码：`kb:read`（检索/列表/详情）与 `kb:manage`（导入/重建/启停）。
 * 知识是**全局资源**（维修手册不按网点分），因此不做网点数据范围过滤；
 * 受限内容通过 `enabled=0` 停用，停用后检索不可见。
 *
 * <p><b>没有 "AI 回答" 端点</b>：本轮只做检索与来源；生成属于 P5。
 */
@RestController
@RequestMapping("/knowledge")
public class KnowledgeController {

    private final KnowledgeDocumentService documentService;
    private final KnowledgeSearchService searchService;
    private final KnowledgeIndexStatusService indexStatusService;
    private final KnowledgeRebuildService rebuildService;
    private final KnowledgeOrderSuggestionService orderSuggestionService;

    public KnowledgeController(KnowledgeDocumentService documentService, KnowledgeSearchService searchService,
                               KnowledgeIndexStatusService indexStatusService,
                               KnowledgeRebuildService rebuildService,
                               KnowledgeOrderSuggestionService orderSuggestionService) {
        this.documentService = documentService;
        this.searchService = searchService;
        this.indexStatusService = indexStatusService;
        this.rebuildService = rebuildService;
        this.orderSuggestionService = orderSuggestionService;
    }

    /**
     * 导入知识文档（multipart；同步解析 + 同步索引）。
     *
     * <p>返回 `200` 并不等于"索引成功"：`status=3` 表示已接收但解析/索引失败，
     * 原因在 `parseError`；这是**业务结果**，不是传输错误。
     */
    @PostMapping("/documents")
    @PreAuthorize("hasAuthority('kb:manage')")
    public R<KnowledgeDocumentVO> importDocument(
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") String title,
            @RequestParam("docType") Integer docType,
            @RequestParam(name = "source") String source,
            @RequestParam(name = "brand", required = false) String brand,
            @RequestParam(name = "deviceModel", required = false) String deviceModel,
            @RequestParam(name = "docVersion", required = false) String docVersion,
            @RequestParam(name = "desensitized", required = false) Boolean desensitized,
            @AuthenticationPrincipal AuthPrincipal principal) {
        KnowledgeImportMeta meta = new KnowledgeImportMeta(title, docType, brand, deviceModel,
                docVersion, source, desensitized);
        return R.ok(documentService.importDocument(file, meta, principal));
    }

    /** 文档列表（管理端；支持状态/类型/品牌/关键字过滤）。 */
    @GetMapping("/documents")
    @PreAuthorize("hasAuthority('kb:read')")
    public R<PageResult<KnowledgeDocumentVO>> list(
            @RequestParam(name = "current", required = false, defaultValue = "1") long current,
            @RequestParam(name = "size", required = false, defaultValue = "20") long size,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "status", required = false) Integer status,
            @RequestParam(name = "docType", required = false) Integer docType,
            @RequestParam(name = "brand", required = false) String brand,
            @RequestParam(name = "enabled", required = false) Boolean enabled) {
        return R.ok(documentService.list(current, size, keyword, status, docType, brand, enabled));
    }

    /** 文档详情；`chunks=true` 时带片段预览（含父块与页码/章节路径）。 */
    @GetMapping("/documents/{id}")
    @PreAuthorize("hasAuthority('kb:read')")
    public R<KnowledgeDocumentService.Detail> detail(
            @PathVariable("id") Long id,
            @RequestParam(name = "chunks", required = false, defaultValue = "false") boolean chunks) {
        return R.ok(documentService.detail(id, chunks));
    }

    /** 重建索引（同步；失败会写 `parseError` 并返回 `status=3`）。 */
    @PostMapping("/documents/{id}/reindex")
    @PreAuthorize("hasAuthority('kb:manage')")
    public R<KnowledgeDocumentVO> reindex(@PathVariable("id") Long id) {
        return R.ok(documentService.reindex(id));
    }

    /** 启用 / 停用（停用后检索不可见，片段保留供审计）。 */
    @PatchMapping("/documents/{id}")
    @PreAuthorize("hasAuthority('kb:manage')")
    public R<KnowledgeDocumentVO> patch(@PathVariable("id") Long id,
                                        @RequestBody EnableRequest request) {
        if (request == null || request.enabled() == null) {
            throw new com.wxxm.common.exception.BadRequestException("enabled 必填（true/false）");
        }
        return R.ok(documentService.setEnabled(id, request.enabled()));
    }

    /** 语义检索（向量 + BM25 融合）。`matched=false` 表示没有达到阈值的内容，不是错误。 */
    @PostMapping("/search")
    @PreAuthorize("hasAuthority('kb:read')")
    public R<KnowledgeSearchResponse> search(@RequestBody KnowledgeSearchRequest request) {
        if (request == null) {
            throw new com.wxxm.common.exception.BadRequestException("请求体必填");
        }
        return R.ok(searchService.search(request.query(), request.brand(), request.deviceModel(),
                request.docTypes(), request.topK()));
    }

    /**
     * 索引状态：当前模型、维度、覆盖度、需重建篇数（`T-P403` 二轮）。
     *
     * <p>为什么需要这个端点：换 embedding 模型时，未重建的文档**按设计**检索不到
     * （模型一致性过滤在 SQL 层）。没有状态页，运维只能看到"结果变少了"。
     */
    @GetMapping("/index-status")
    @PreAuthorize("hasAuthority('kb:read')")
    public R<KnowledgeIndexStatusVO> indexStatus() {
        return R.ok(indexStatusService.status());
    }

    /**
     * 发起批量重建（异步；立即返回 runId）。
     *
     * <p>`scope=STALE`（默认）只处理"模型不一致或上次失败"的文档，因此重复调用是安全的：
     * 中途失败后原样再发一次即可续做（单篇替换是单事务，不会重复插入片段）。
     */
    @PostMapping("/reindex")
    @PreAuthorize("hasAuthority('kb:manage')")
    public R<KnowledgeIndexRunVO> rebuild(@RequestBody(required = false) RebuildRequest request) {
        RebuildRequest body = request == null ? new RebuildRequest(null, null, null) : request;
        return R.ok(rebuildService.start(body.scope(), body.scopeValue(), body.maxDocs(),
                AuditActor.current()));
    }

    /** 重建任务进度。 */
    @GetMapping("/reindex/{runId}")
    @PreAuthorize("hasAuthority('kb:manage')")
    public R<KnowledgeIndexRunVO> rebuildStatus(@PathVariable("runId") Long runId) {
        return R.ok(rebuildService.status(runId));
    }

    /**
     * 工单上下文知识助手（`T-P403` 二轮）：围绕一张工单检索维修资料。
     *
     * <p>权限是"`kb:read` **且** 能读这张工单"——由服务层调 `OrderAccessGuard` 完成，
     * 不能只靠注解（注解只管功能码，不管数据范围）。
     */
    @GetMapping("/orders/{orderId}/suggest")
    @PreAuthorize("hasAuthority('kb:read')")
    public R<KnowledgeOrderSuggestionVO> suggestForOrder(
            @PathVariable("orderId") Long orderId,
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "docTypes", required = false) List<Integer> docTypes,
            @RequestParam(name = "topK", required = false) Integer topK,
            @RequestParam(name = "applyScope", required = false) Boolean applyScope,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(orderSuggestionService.suggest(orderId, query, docTypes, topK, applyScope, principal));
    }

    /**
     * 启停请求体。
     *
     * @param enabled true 启用 / false 停用
     */
    public record EnableRequest(Boolean enabled) {
    }

    /**
     * 批量重建请求体。
     *
     * @param scope      STALE（默认）/ ALL / BRAND / DOC_TYPE
     * @param scopeValue BRAND 时为品牌，DOC_TYPE 时为 1~6
     * @param maxDocs    本次最多处理篇数（1~500）
     */
    public record RebuildRequest(String scope, String scopeValue, Integer maxDocs) {
    }
}
