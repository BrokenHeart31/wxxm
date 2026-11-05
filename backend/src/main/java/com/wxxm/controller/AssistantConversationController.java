package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.dto.AssistantAskRequest;
import com.wxxm.dto.AssistantConversationCreateRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.assistant.AssistantConversationService;
import com.wxxm.service.assistant.AssistantStreamService;
import com.wxxm.service.model.RoutingMode;
import com.wxxm.vo.AssistantAskVO;
import com.wxxm.vo.AssistantConversationDetailVO;
import com.wxxm.vo.AssistantConversationVO;
import com.wxxm.vo.PageResult;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 助手对话端点（`T-P502` / 契约 `v2.9` / `ADR-0075`）。
 *
 * <p><b>权限</b>：方法级 `assistant:use`；服务层再校验"对话 → 工单 → 网点/归属"，
 * 知道 `conversationId` 不等于能访问。
 *
 * <p><b>分页口径</b>：`current/size`（`PageQuery` 统一校验）；会话详情 `current=1` 是**最新**一页。
 */
@RestController
@RequestMapping("/assistant")
public class AssistantConversationController {

    private final AssistantConversationService conversationService;
    private final AssistantStreamService streamService;

    public AssistantConversationController(AssistantConversationService conversationService,
                                           AssistantStreamService streamService) {
        this.conversationService = conversationService;
        this.streamService = streamService;
    }

    /**
     * 新建对话（依附工单）。
     *
     * @param orderId   工单 id
     * @param request   标题（可空）
     * @param principal 已认证主体
     * @return 会话
     */
    @PostMapping("/orders/{orderId}/conversations")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantConversationVO> create(@PathVariable("orderId") Long orderId,
                                             @RequestBody(required = false) AssistantConversationCreateRequest request,
                                             @AuthenticationPrincipal AuthPrincipal principal) {
        String title = request == null ? null : request.title();
        if (title != null && title.length() > 120) {
            throw new BadRequestException("标题不得超过 120 字");
        }
        return R.ok(conversationService.create(orderId, title, principal));
    }

    /**
     * 某工单的对话列表（最新在前）。
     *
     * @param orderId   工单 id
     * @param current   页码
     * @param size      条数
     * @param principal 已认证主体
     * @return 分页
     */
    @GetMapping("/orders/{orderId}/conversations")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<PageResult<AssistantConversationVO>> list(@PathVariable("orderId") Long orderId,
                                                       @RequestParam(name = "current", defaultValue = "1") long current,
                                                       @RequestParam(name = "size", defaultValue = "20") long size,
                                                       @AuthenticationPrincipal AuthPrincipal principal) {
        long total = conversationService.count(orderId, principal);
        List<AssistantConversationVO> rows = conversationService.list(orderId, current, size, principal);
        return R.ok(PageResult.of(rows, total, current, size));
    }

    /**
     * 会话详情（含一页消息；`current=1` 为最新一页）。
     *
     * @param conversationId 会话 id
     * @param current        页码
     * @param size           条数
     * @param principal      已认证主体
     * @return 详情
     */
    @GetMapping("/conversations/{conversationId}")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantConversationDetailVO> detail(
            @PathVariable("conversationId") Long conversationId,
            @RequestParam(name = "current", defaultValue = "1") long current,
            @RequestParam(name = "size", defaultValue = "20") long size,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(conversationService.detail(conversationId, current, size, principal));
    }

    /**
     * 继续追问（同步；本地模型 30~90s，建议用流式端点）。
     *
     * @param conversationId 会话 id
     * @param request        问题与过滤
     * @param principal      已认证主体
     * @return 追问结果
     */
    @PostMapping("/conversations/{conversationId}/messages")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantAskVO> ask(@PathVariable("conversationId") Long conversationId,
                                 @RequestBody(required = false) AssistantAskRequest request,
                                 @AuthenticationPrincipal AuthPrincipal principal) {
        String question = request == null ? null : request.question();
        validateQuestion(question);
        validateDocTypes(request == null ? null : request.docTypes());
        return R.ok(conversationService.ask(conversationId, question,
                request == null ? null : request.docTypes(), request == null ? null : request.topK(),
                parseMode(request == null ? null : request.mode()), principal));
    }

    /**
     * 流式追问（SSE）。
     *
     * <p>事件：`request.accepted` → `generation.started` → `generation.progress` →
     * `generation.delta`（预览，未校验）→ `generation.completed` / `generation.failed`。
     * **只有 completed 里的 analysis 是正式回答**（引用卡由后端绑定）。
     *
     * @param conversationId 会话 id
     * @param request        问题与过滤
     * @param principal      已认证主体
     * @return SSE 连接
     */
    @PostMapping(value = "/conversations/{conversationId}/messages/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('assistant:use')")
    public SseEmitter stream(@PathVariable("conversationId") Long conversationId,
                             @RequestBody(required = false) AssistantAskRequest request,
                             @AuthenticationPrincipal AuthPrincipal principal) {
        String question = request == null ? null : request.question();
        validateQuestion(question);
        validateDocTypes(request == null ? null : request.docTypes());
        if (request != null && request.mode() != null) {
            parseMode(request.mode()); // 非法模式在建立 SSE 之前就 400
        }
        return streamService.stream(conversationId, request, principal);
    }

    /**
     * 关闭对话（幂等）。
     *
     * @param conversationId 会话 id
     * @param principal      已认证主体
     * @return 关闭后的会话
     */
    @PostMapping("/conversations/{conversationId}/close")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantConversationVO> close(@PathVariable("conversationId") Long conversationId,
                                            @AuthenticationPrincipal AuthPrincipal principal) {
        return R.ok(conversationService.close(conversationId, principal));
    }

    private static void validateQuestion(String question) {
        if (question != null && question.length() > 500) {
            throw new BadRequestException("问题长度不得超过 500 字");
        }
    }

    private static void validateDocTypes(List<Integer> docTypes) {
        if (docTypes != null) {
            for (Integer type : docTypes) {
                if (type == null || type < 1 || type > 6) {
                    throw new BadRequestException("docTypes 取值必须在 1~6");
                }
            }
        }
    }

    private static RoutingMode parseMode(String mode) {
        return AssistantController.parseMode(mode);
    }
}
