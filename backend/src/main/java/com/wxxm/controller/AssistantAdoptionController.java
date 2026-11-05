package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.dto.AssistantAdoptionRequest;
import com.wxxm.dto.AssistantAdoptionUpdateRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.assistant.AssistantAdoptionService;
import com.wxxm.vo.AssistantAdoptionVO;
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

import java.util.List;

/**
 * AI 建议采纳端点（契约 `v2.9` / `ADR-0075`）。
 *
 * <p><b>边界</b>：这些端点只创建/编辑**草稿**，不改变任何业务状态。
 * 正式诊断仍由 `POST /orders/{id}/diagnoses` 提交（可带 `adoptionId` 回填追溯）。
 */
@RestController
@RequestMapping("/assistant")
public class AssistantAdoptionController {

    private final AssistantAdoptionService adoptionService;

    public AssistantAdoptionController(AssistantAdoptionService adoptionService) {
        this.adoptionService = adoptionService;
    }

    /**
     * 采纳一条建议为诊断草稿（幂等：重复点击返回同一草稿）。
     *
     * @param messageId 助手消息 id
     * @param request   类别与下标
     * @param principal 已认证主体
     * @return 草稿
     */
    @PostMapping("/messages/{messageId}/adoptions")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantAdoptionVO> adopt(@PathVariable("messageId") Long messageId,
                                        @RequestBody(required = false) AssistantAdoptionRequest request,
                                        @AuthenticationPrincipal AuthPrincipal principal) {
        if (request == null) {
            throw new BadRequestException("请求体必填：kind + index");
        }
        return R.ok(adoptionService.adopt(messageId, request.kind(), request.index(), principal));
    }

    /**
     * 某工单下的采纳草稿列表。
     *
     * @param orderId   工单 id
     * @param current   页码
     * @param size      条数
     * @param principal 已认证主体
     * @return 分页
     */
    @GetMapping("/orders/{orderId}/adoptions")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<PageResult<AssistantAdoptionVO>> list(@PathVariable("orderId") Long orderId,
                                                   @RequestParam(name = "current", defaultValue = "1") long current,
                                                   @RequestParam(name = "size", defaultValue = "20") long size,
                                                   @AuthenticationPrincipal AuthPrincipal principal) {
        long total = adoptionService.count(orderId, principal);
        List<AssistantAdoptionVO> rows = adoptionService.list(orderId, current, size, principal);
        return R.ok(PageResult.of(rows, total, current, size));
    }

    /**
     * 编辑草稿文本（仅草稿态；已用于诊断的不可改）。
     *
     * @param adoptionId 草稿 id
     * @param body       `{ "draftText": "..." }`
     * @param principal  已认证主体
     * @return 更新后的草稿
     */
    @PatchMapping("/adoptions/{adoptionId}")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantAdoptionVO> update(@PathVariable("adoptionId") Long adoptionId,
                                         @RequestBody(required = false) AssistantAdoptionUpdateRequest body,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        if (body == null) {
            throw new BadRequestException("请求体必填：draftText");
        }
        return R.ok(adoptionService.updateDraft(adoptionId, body.draftText(), principal));
    }
}
