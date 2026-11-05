package com.wxxm.service.assistant;

import com.wxxm.common.JsonSupport;
import com.wxxm.common.PageQuery;
import com.wxxm.common.audit.AuditActor;
import com.wxxm.common.exception.BadRequestException;
import com.wxxm.common.exception.BusinessException;
import com.wxxm.common.exception.ConcurrentInsertConflictException;
import com.wxxm.common.exception.NotFoundException;
import com.wxxm.common.ApiCode;
import com.wxxm.config.AssistantProperties;
import com.wxxm.entity.AssistantConversation;
import com.wxxm.entity.AssistantMessage;
import com.wxxm.entity.RepairOrder;
import com.wxxm.mapper.AssistantConversationMapper;
import com.wxxm.mapper.AssistantMessageMapper;
import com.wxxm.mapper.RepairOrderMapper;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.model.RoutingMode;
import com.wxxm.service.order.OrderAccessGuard;
import com.wxxm.vo.AssistantAnalyzeVO;
import com.wxxm.vo.AssistantAskVO;
import com.wxxm.vo.AssistantConversationDetailVO;
import com.wxxm.vo.AssistantConversationVO;
import com.wxxm.vo.AssistantMessageVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 助手对话（`V14` / `ADR-0075`）。
 *
 * <p><b>权限四层</b>（每层都必须过，缺一不可）：
 * <ol>
 *   <li>方法级 `assistant:use`（控制器）；</li>
 *   <li>对话存在性（404，不泄露存在性给无权者——先查对话再查工单，工单权限失败也是 403/404）；</li>
 *   <li>工单读/写权限（{@link OrderAccessGuard}，含网点数据范围）；</li>
 *   <li>对话所属工单必须与请求工单一致（不存在"借对话 id 访问别的工单"）。</li>
 * </ol>
 *
 * <p><b>为什么"知道 conversationId"不等于能访问</b>：每次操作都从对话行反查 `order_id`，
 * 再走一遍工单权限；对话行本身**不携带授权**。
 */
@Service
public class AssistantConversationService {

    private static final Logger log = LoggerFactory.getLogger(AssistantConversationService.class);

    private static final int MAX_TITLE = 120;

    private final AssistantConversationMapper conversationMapper;
    private final AssistantMessageMapper messageMapper;
    private final RepairOrderMapper orderMapper;
    private final OrderAccessGuard accessGuard;
    private final RepairAssistantService assistantService;
    private final AssistantProperties properties;

    public AssistantConversationService(AssistantConversationMapper conversationMapper,
                                        AssistantMessageMapper messageMapper,
                                        RepairOrderMapper orderMapper,
                                        OrderAccessGuard accessGuard,
                                        RepairAssistantService assistantService,
                                        AssistantProperties properties) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.orderMapper = orderMapper;
        this.accessGuard = accessGuard;
        this.assistantService = assistantService;
        this.properties = properties;
    }

    /**
     * 新建对话（依附工单）。
     *
     * @param orderId   工单 id
     * @param title     标题（可空；默认按工单号生成）
     * @param principal 已认证主体
     * @return 会话
     */
    public AssistantConversationVO create(Long orderId, String title, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireWrite(order, principal);

        AssistantConversation conversation = new AssistantConversation();
        conversation.orderId = orderId;
        conversation.ownerStaffId = principal.id();
        conversation.branchId = order.branchId;
        conversation.title = normalizeTitle(title, order.orderNo);
        conversation.createdBy = AuditActor.current();
        conversationMapper.insert(conversation);
        log.info("助手会话创建 id={} orderId={} owner={}", conversation.id, orderId, principal.id());
        return toVO(conversationMapper.findById(conversation.id), principal);
    }

    /** 某工单下的会话列表（最新在前）。 */
    public List<AssistantConversationVO> list(Long orderId, long current, long size, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        PageQuery page = PageQuery.of(current, size);
        List<AssistantConversation> rows = conversationMapper.findPageByOrder(orderId, page.offset(), (int) size);
        List<AssistantConversationVO> out = new ArrayList<>(rows.size());
        for (AssistantConversation row : rows) {
            out.add(toVO(row, principal));
        }
        return out;
    }

    /** 会话数量（分页元信息）。 */
    public long count(Long orderId, AuthPrincipal principal) {
        RepairOrder order = accessGuard.requireExisting(orderId);
        accessGuard.requireRead(order, principal);
        return conversationMapper.countByOrder(orderId);
    }

    /**
     * 会话详情（含一页消息，最新一页在前端展示为正序）。
     *
     * @param conversationId 会话 id
     * @param current        页码（1 = 最新一页）
     * @param size           每页条数
     * @param principal      已认证主体
     * @return 详情
     */
    public AssistantConversationDetailVO detail(Long conversationId, long current, long size,
                                                AuthPrincipal principal) {
        AssistantConversation conversation = require(conversationId);
        RepairOrder order = accessGuard.requireExisting(conversation.orderId);
        accessGuard.requireRead(order, principal);
        PageQuery page = PageQuery.of(current, size);
        long total = messageMapper.countByConversation(conversationId);
        List<AssistantMessage> rows = messageMapper.findPageDesc(conversationId, page.offset(), (int) size);
        Collections.reverse(rows);
        List<AssistantMessageVO> messages = new ArrayList<>(rows.size());
        for (AssistantMessage row : rows) {
            messages.add(toVO(row));
        }
        return new AssistantConversationDetailVO(toVO(conversation, principal), messages, total, current, size);
    }

    /**
     * 继续追问（同步）。
     *
     * <p>先落用户消息，再调模型：**生成失败时用户问题仍在**（不伪造回答），
     * 助手消息只在拿到可持久化的结构化回答时写入。
     *
     * @param conversationId 会话 id
     * @param question       问题（可空 = 按工单背景分析）
     * @param docTypes       知识类型过滤
     * @param topK           检索条数
     * @param mode           路由模式（null = 配置默认）
     * @param principal      已认证主体
     * @return 追问结果
     */
    public AssistantAskVO ask(Long conversationId, String question, List<Integer> docTypes, Integer topK,
                              RoutingMode mode, AuthPrincipal principal) {
        AskContext context = prepareAsk(conversationId, question, principal);
        AssistantMessage userMessage = appendUserMessage(conversationId, context.userText());

        RepairAssistantService.AssistantResult result = assistantService.run(
                new RepairAssistantService.Command(context.conversation().orderId, conversationId,
                        context.question(), docTypes, topK, mode, context.historyBlock(), false, null, principal));

        AssistantMessage assistantMessage = result.persistable()
                ? appendAssistantResult(conversationId, result) : null;
        conversationMapper.bumpStats(conversationId, assistantMessage == null ? 1 : 2,
                LocalDateTime.now(), AuditActor.current());

        AssistantConversation updated = conversationMapper.findById(conversationId);
        return new AssistantAskVO(toVO(updated, principal), toVO(userMessage),
                assistantMessage == null ? null : toVO(assistantMessage), result.vo());
    }

    /**
     * 追问前置校验（同步执行，保证 404/403/400 是真实 HTTP 状态，而不是流里的一条错误事件）。
     *
     * @param conversationId 会话
     * @param question       问题
     * @param principal      已认证主体
     * @return 上下文（会话、工单、历史块、用户消息文本）
     */
    public AskContext prepareAsk(Long conversationId, String question, AuthPrincipal principal) {
        AssistantConversation conversation = require(conversationId);
        RepairOrder order = accessGuard.requireExisting(conversation.orderId);
        accessGuard.requireWrite(order, principal);
        if (conversation.closed()) {
            throw new BusinessException(ApiCode.PRECONDITION_FAILED, "对话已关闭，不能继续追问");
        }
        String safeQuestion = question == null ? null : question.trim();
        if (safeQuestion != null && safeQuestion.length() > properties.getContext().getQuestionMaxChars()) {
            throw new BadRequestException("问题长度不得超过 " + properties.getContext().getQuestionMaxChars() + " 字");
        }
        String userText = safeQuestion == null || safeQuestion.isBlank() ? "（按工单背景分析）" : safeQuestion;
        return new AskContext(conversation, order, safeQuestion, userText, buildHistoryBlock(conversationId));
    }

    /** 追加用户消息（流式与同步共用；先落库，生成失败也不会丢问题）。 */
    public AssistantMessage appendUserMessage(Long conversationId, String userText) {
        return appendMessage(conversationId, AssistantMessage.ROLE_USER, userText,
                null, null, null, null, null, 0);
    }

    /** 追加助手消息（只在拿到可持久化的结构化回答时调用）。 */
    public AssistantMessage appendAssistantResult(Long conversationId,
                                                  RepairAssistantService.AssistantResult result) {
        return appendAssistantResult(conversationId, result, AuditActor.current());
    }

    /**
     * 追加助手消息（显式指定审计主体）。
     *
     * <p>流式生成在独立线程执行，`SecurityContext` 不会自动传播；这里显式传 actor，
     * 避免把"谁触发的生成"记成 `system`。
     */
    public AssistantMessage appendAssistantResult(Long conversationId,
                                                  RepairAssistantService.AssistantResult result,
                                                  String actor) {
        String summary = result.vo().summary() == null || result.vo().summary().isBlank()
                ? result.vo().answerTypeLabel() : result.vo().summary();
        return appendMessage(conversationId, AssistantMessage.ROLE_ASSISTANT, summary,
                result.vo().answerType(), result.vo().generation().provider(),
                result.vo().generation().model(), result.requestId(), result.answerJson(),
                result.vo().generation().citationCount(), actor);
    }

    /** 会话计数 +N（同步与流式共用）。 */
    public void bumpConversation(Long conversationId, int delta) {
        bumpConversation(conversationId, delta, AuditActor.current());
    }

    /** 会话计数 +N（显式审计主体，流式线程用）。 */
    public void bumpConversation(Long conversationId, int delta, String actor) {
        conversationMapper.bumpStats(conversationId, delta, LocalDateTime.now(), actor);
    }

    /** 会话视图（流式完成事件用）。 */
    public AssistantConversationVO view(Long conversationId, AuthPrincipal principal) {
        return toVO(conversationMapper.findById(conversationId), principal);
    }

    /** 消息视图（流式完成事件用）。 */
    public AssistantMessageVO messageView(AssistantMessage message) {
        return toVO(message);
    }

    /** 追问前置上下文。 */
    public record AskContext(AssistantConversation conversation, RepairOrder order, String question,
                             String userText, String historyBlock) {
    }

    /**
     * 关闭对话（幂等：已关闭时返回当前状态，不报错）。
     *
     * @param conversationId 会话 id
     * @param principal      已认证主体
     * @return 关闭后的会话
     */
    public AssistantConversationVO close(Long conversationId, AuthPrincipal principal) {
        AssistantConversation conversation = require(conversationId);
        RepairOrder order = accessGuard.requireExisting(conversation.orderId);
        accessGuard.requireWrite(order, principal);
        conversationMapper.close(conversationId, AuditActor.current());
        return toVO(conversationMapper.findById(conversationId), principal);
    }

    /** 取会话或 404（不存在/已逻辑删除，统一 404，不泄露存在性）。 */
    public AssistantConversation require(Long conversationId) {
        AssistantConversation conversation = conversationId == null ? null : conversationMapper.findById(conversationId);
        if (conversation == null) {
            throw new NotFoundException("对话不存在");
        }
        return conversation;
    }

    /**
     * 多轮历史块（最近 N 条，超长截断）。
     *
     * <p>只取**已持久化**的消息：生成失败没有助手消息，历史里也就不会出现"半截回答"。
     */
    String buildHistoryBlock(Long conversationId) {
        int limit = Math.max(0, properties.getLimits().getHistoryMessages());
        if (limit == 0) {
            return "";
        }
        List<AssistantMessage> recent = messageMapper.findRecent(conversationId, limit);
        if (recent.isEmpty()) {
            return "";
        }
        int maxChars = Math.max(50, properties.getLimits().getHistoryMessageChars());
        StringBuilder sb = new StringBuilder("<对话历史>\n");
        for (AssistantMessage message : recent) {
            String who = message.role != null && message.role == AssistantMessage.ROLE_ASSISTANT ? "助手" : "技师";
            String text = message.content == null ? "" : message.content.trim();
            if (text.length() > maxChars) {
                text = text.substring(0, maxChars) + "…";
            }
            sb.append(who).append("：").append(text).append('\n');
        }
        sb.append("</对话历史>");
        return sb.toString();
    }

    /** 追加一条消息（序号 MAX+1；并发撞唯一键重试一次）。 */
    private AssistantMessage appendMessage(Long conversationId, int role, String content, String answerType,
                                            String provider, String model, String requestId,
                                            String answerJson, int citationCount) {
        return appendMessage(conversationId, role, content, answerType, provider, model, requestId,
                answerJson, citationCount, AuditActor.current());
    }

    private AssistantMessage appendMessage(Long conversationId, int role, String content, String answerType,
                                           String provider, String model, String requestId,
                                           String answerJson, int citationCount, String actor) {
        AssistantMessage message = new AssistantMessage();
        message.conversationId = conversationId;
        message.role = role;
        message.content = content;
        message.answerType = answerType;
        message.provider = provider;
        message.model = model;
        message.requestId = requestId;
        message.answerJson = answerJson;
        message.citationCount = citationCount;
        message.createdBy = actor;
        for (int attempt = 0; attempt < 2; attempt++) {
            message.sequence = messageMapper.findMaxSequence(conversationId) + 1;
            try {
                messageMapper.insert(message);
                return message;
            } catch (DataIntegrityViolationException duplicate) {
                // uk_am_conv_seq 冲突：重算序号再试一次；仍冲突 → 409（可重试）
                log.debug("对话消息写入冲突 conv={} seq={} attempt={} cause={}",
                        conversationId, message.sequence, attempt,
                        duplicate.getMostSpecificCause().getMessage());
                if (attempt == 1) {
                    throw new ConcurrentInsertConflictException("对话消息并发写入冲突，请重试");
                }
            }
        }
        throw new ConcurrentInsertConflictException("对话消息并发写入冲突，请重试");
    }

    private AssistantConversationVO toVO(AssistantConversation conversation, AuthPrincipal principal) {
        if (conversation == null) {
            return null;
        }
        boolean mine = principal != null && principal.id() != null
                && principal.id().equals(conversation.ownerStaffId);
        return new AssistantConversationVO(conversation.id, conversation.orderId, conversation.ownerStaffId,
                conversation.ownerName, conversation.branchId, conversation.title,
                conversation.status != null && conversation.status == 2 ? "CLOSED" : "OPEN",
                conversation.status != null && conversation.status == 2 ? "已关闭" : "进行中",
                conversation.messageCount == null ? 0 : conversation.messageCount,
                conversation.lastMessageAt, conversation.createdAt, mine);
    }

    private AssistantMessageVO toVO(AssistantMessage message) {
        if (message == null) {
            return null;
        }
        AssistantAnalyzeVO analysis = null;
        if (message.answerJson != null && !message.answerJson.isBlank()) {
            try {
                analysis = JsonSupport.fromJson(message.answerJson, AssistantAnalyzeVO.class);
            } catch (RuntimeException ex) {
                // 历史 JSON 损坏：保留文本与追溯字段，不伪造结构化回答
                log.warn("助手消息结构化回答解析失败 messageId={}", message.id, ex);
            }
        }
        return new AssistantMessageVO(message.id, message.conversationId,
                message.sequence == null ? 0 : message.sequence,
                message.role != null && message.role == AssistantMessage.ROLE_ASSISTANT
                        ? AssistantMessageVO.ROLE_ASSISTANT : AssistantMessageVO.ROLE_USER,
                message.content, message.answerType, message.provider, message.model, message.requestId,
                message.citationCount == null ? 0 : message.citationCount, message.createdAt, analysis);
    }

    private static String normalizeTitle(String title, String orderNo) {
        String value = title == null ? "" : title.trim();
        if (value.isEmpty()) {
            value = "工单 " + (orderNo == null ? "" : orderNo) + " 的助手对话";
        }
        return value.length() > MAX_TITLE ? value.substring(0, MAX_TITLE) : value;
    }
}
