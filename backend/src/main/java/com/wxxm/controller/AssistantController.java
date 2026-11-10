package com.wxxm.controller;

import com.wxxm.common.R;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.dto.AssistantAnalyzeRequest;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.ai.AiProviderService;
import com.wxxm.service.assistant.RepairAssistantService;
import com.wxxm.service.model.ModelRouter;
import com.wxxm.service.model.RoutingMode;
import com.wxxm.vo.AssistantAnalyzeVO;
import com.wxxm.vo.ai.AiModelSwitchVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能维修助手端点（`T-P504` / 契约 `v2.9` / `ADR-0073`、`ADR-0074`）。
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
    private final ModelRouter router;
    private final AiProviderService aiProviderService;

    public AssistantController(RepairAssistantService assistantService, ModelRouter router,
                               AiProviderService aiProviderService) {
        this.assistantService = assistantService;
        this.router = router;
        this.aiProviderService = aiProviderService;
    }

    /**
     * 围绕工单生成结构化维修分析（一次性，不进入对话）。
     *
     * <p>回答类型见响应 `answerType`：`NO_RELEVANT_KNOWLEDGE`（第一层拒答，未调模型）/
     * `ANSWERED` / `PARTIALLY_ANSWERED` / `INSUFFICIENT_EVIDENCE` / `GENERATION_FAILED`。
     * 模型不可用 / 超时是 HTTP 503（`4701`/`4702`），不伪装成成功回答。
     *
     * @param orderId   工单 id
     * @param request   请求（question/docTypes/topK/mode）
     * @param principal 已认证主体
     * @return 分析
     */
    @PostMapping("/orders/{orderId}/analyze")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AssistantAnalyzeVO> analyze(@PathVariable("orderId") Long orderId,
                                         @RequestBody(required = false) AssistantAnalyzeRequest request,
                                         @AuthenticationPrincipal AuthPrincipal principal) {
        String question = request == null ? null : request.question();
        List<Integer> docTypes = request == null ? null : request.docTypes();
        Integer topK = request == null ? null : request.topK();
        String mode = request == null ? null : request.mode();
        validateQuestion(question);
        validateDocTypes(docTypes);
        RoutingMode routingMode = parseMode(mode);
        return R.ok(assistantService.run(new RepairAssistantService.Command(orderId, null, question,
                docTypes, topK, routingMode, "", false, null, principal)).vo());
    }

    /**
     * 当前部署允许的路由模式（前端据此渲染模式选择器；不暴露任何凭据）。
     *
     * @return 模式信息
     */
    @GetMapping("/options")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<Map<String, Object>> options() {
        List<String> modes = new ArrayList<>(router.allowedModes().stream().map(RoutingMode::name).toList());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("allowedModes", modes);
        data.put("defaultMode", router.defaultMode().name());
        data.put("newConversationMode", router.newConversationDefault().name());
        data.put("cloudFallbackEnabled", router.cloudFallbackEnabled());
        return R.ok(data);
    }

    /**
     * 可切换的模型来源（`ROUND-2` / 三 / 3.1）。
     *
     * <p>这是助手窗口顶部那个双选控件的唯一数据源：每个来源的在线状态、当前模型、
     * 是否可选，都由服务端判定。**不含服务地址与密钥**——技师不需要知道这些。
     *
     * @return 切换视图
     */
    @GetMapping("/models")
    @PreAuthorize("hasAuthority('assistant:use')")
    public R<AiModelSwitchVO> models() {
        return R.ok(aiProviderService.switchView());
    }

    private static void validateQuestion(String question) {
        if (question != null && question.length() > MAX_QUESTION) {
            throw new BadRequestException("问题长度不得超过 " + MAX_QUESTION + " 字");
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

    /** 解析路由模式：null/空 = 配置默认；非法值 = 400（不猜、不静默回落）。 */
    static RoutingMode parseMode(String mode) {
        if (mode == null || mode.isBlank()) {
            return null;
        }
        RoutingMode parsed = RoutingMode.parse(mode);
        if (parsed == null) {
            throw new BadRequestException("mode 只能是 LOCAL_ONLY / CLOUD_ONLY / AUTO");
        }
        return parsed;
    }
}
