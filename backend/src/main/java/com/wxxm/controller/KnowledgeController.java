package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.dto.KnowledgeSearchRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.knowledge.KnowledgeDocumentService;
import com.wxxm.service.knowledge.KnowledgeImportMeta;
import com.wxxm.service.knowledge.KnowledgeSearchService;
import com.wxxm.vo.KnowledgeDocumentVO;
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

    public KnowledgeController(KnowledgeDocumentService documentService, KnowledgeSearchService searchService) {
        this.documentService = documentService;
        this.searchService = searchService;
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
     * 启停请求体。
     *
     * @param enabled true 启用 / false 停用
     */
    public record EnableRequest(Boolean enabled) {
    }
}
