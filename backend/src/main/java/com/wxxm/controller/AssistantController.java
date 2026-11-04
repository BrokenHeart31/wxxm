package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.dto.AssistantAnalyzeRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.assistant.RepairAssistantService;
import com.wxxm.vo.AssistantAnalyzeVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 智能维修助手端点（`T-P504` 生成侧 / 契约 `v2.8` / `ADR-0073`）。
 *
 * <p><b>权限双重门</b>：`assistant:use`（方法级）+ 工单可读（服务层 `OrderAccessGuard`）。
 * 只校验前者等于用工单助手做工单枚举——P4 已在检索侧证明过这个错误，这里不重犯。
 *
 * <p><b>POST 而非 GET</b>：生成是昂贵且非幂等的动作（同一问题两次生成的引用与结论可能不同，
 * 且每次都消耗模型算力），不放在可被预取/缓存的 GET 上。
 */
@RestController
@RequestMapping("/assistant")
public class AssistantController {

    private static final int MAX_QUESTION = 500;

    private final RepairAssistantService assistantService;

    public AssistantController(RepairAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    /**
     * 围绕工单生成结构化维修分析。
     *
     * <p>回答类型见响应 `answerType`：`NO_RELEVANT_KNOWLEDGE`（第一层拒答，未调模型）/
     * `ANSWERED` / `PARTIALLY_ANSWERED` / `INSUFFICIENT_EVIDENCE` / `GENERATION_FAILED`。
     * 模型不可用 / 超时是 HTTP 503（`4701`/`4702`），不伪装成成功回答。
     */
    @PostMapping("/orders/{orderId}/analyze")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantAnalyzeVO> analyze(@PathVariable("orderId") Long orderId,
                                         @RequestBody(required = false) AssistantAnalyzeRequest request,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        String question = request == null ? null : request.question();
        List<Integer> docTypes = request == null ? null : request.docTypes();
        Integer topK = request == null ? null : request.topK();
        if (docTypes != null) {
            for (Integer type : docTypes) {
                if (type == null || type < 1 || type > 6) {
                    throw new BadRequestException("docTypes 取值必须在 1~6");
                }
            }
        }
        if (question != null && question.length() > MAX_QUESTION) {
            throw new BadRequestException("问题长度不得超过 " + MAX_QUESTION + " 字");
        }
        return R.ok(assistantService.analyze(orderId, question, docTypes, topK, principal));
    }
}
