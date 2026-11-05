package com.wxxm.service.assistant;

import com.wxxm.common.exception.ApiException;
import com.wxxm.dto.AssistantAskRequest;
import com.wxxm.entity.AssistantMessage;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.model.RoutingMode;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 流式追问（SSE；`T-P502` / `ADR-0075`）。
 *
 * <p><b>事件闭集</b>（名称固定，前端按名分支）：
 * <pre>
 * request.accepted → generation.started → generation.progress* → generation.delta*
 *                  → generation.completed | generation.failed
 * </pre>
 *
 * <p><b>结构化安全</b>：`generation.delta` 只是"生成中的预览"，**不是可信回答**——
 * 服务端把完整输出收齐后仍要走 JSON 解析 → schema 校验 → 引用绑定，
 * 只有 `generation.completed` 里的 `analysis` 才是正式回答（引用卡来自后端绑定）。
 *
 * <p><b>断连/取消</b>：客户端断开时 `emitter.send` 抛异常 → 转成 {@code ClientGone}
 * → Provider 中止生成（{@code STREAM_ABORTED}）→ **不写助手消息**；
 * 用户消息在生成开始前已落库，所以"问题不会丢，回答不会假"。
 */
@Service
public class AssistantStreamService {

    private static final Logger log = LoggerFactory.getLogger(AssistantStreamService.class);

    /** SSE 连接上限：本地 4B 模型最长 180s，留足余量。 */
    private static final long EMITTER_TIMEOUT_MS = 300_000L;
    /** 增量缓冲：每 32 字符或 120ms 发一次（避免云端逐 token 打出上千个事件）。 */
    private static final int DELTA_FLUSH_CHARS = 32;
    private static final long DELTA_FLUSH_MS = 120L;

    private final AssistantConversationService conversations;
    private final RepairAssistantService assistantService;
    private final ThreadPoolExecutor executor;

    public AssistantStreamService(AssistantConversationService conversations,
                                  RepairAssistantService assistantService) {
        this.conversations = conversations;
        this.assistantService = assistantService;
        this.executor = new ThreadPoolExecutor(2, 4, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(20), runnable -> {
                    Thread thread = new Thread(runnable, "assistant-sse");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * 发起一次流式追问。
     *
     * <p>权限/存在性/关闭态在**当前线程**同步校验：失败返回真实 404/403/200+code，
     * 不会先建 SSE 再在流里报"没权限"。
     *
     * @param conversationId 会话
     * @param request        请求
     * @param principal      已认证主体
     * @return SSE 连接
     */
    public SseEmitter stream(Long conversationId, AssistantAskRequest request, AuthPrincipal principal) {
        AssistantConversationService.AskContext context =
                conversations.prepareAsk(conversationId, request == null ? null : request.question(), principal);
        String userText = context.userText();
        AssistantMessage userMessage = conversations.appendUserMessage(conversationId, userText);

        SseEmitter emitter = newEmitter();
        AtomicBoolean closed = new AtomicBoolean(false);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> {
            closed.set(true);
            log.warn("SSE 超时 conversationId={}", conversationId);
        });
        emitter.onError(ex -> closed.set(true));

        String streamId = UUID.randomUUID().toString();
        try {
            send(emitter, "request.accepted", Map.of(
                    "streamId", streamId,
                    "conversationId", conversationId,
                    "userMessageId", userMessage.id));
        } catch (ClientGone ex) {
            closed.set(true);
            emitter.completeWithError(ex);
            return emitter;
        }

        String traceId = MDC.get("traceId");
        try {
            executor.execute(() -> run(emitter, closed, streamId, traceId, conversationId, context, request,
                    principal, userMessage));
        } catch (RejectedExecutionException ex) {
            log.error("SSE 线程池已满，拒绝流式请求 conversationId={}", conversationId, ex);
            safeSend(emitter, "generation.failed", Map.of(
                    "answerType", "GENERATION_FAILED",
                    "failureCategory", "STREAM_REJECTED",
                    "message", "当前生成任务过多，请稍后重试"));
            emitter.complete();
        }
        return emitter;
    }

    /** 工厂方法（测试可替换为记录型 emitter，不影响生产行为）。 */
    protected SseEmitter newEmitter() {
        return new SseEmitter(EMITTER_TIMEOUT_MS);
    }

    private void run(SseEmitter emitter, AtomicBoolean closed, String streamId, String traceId,
                     Long conversationId, AssistantConversationService.AskContext context,
                     AssistantAskRequest request, AuthPrincipal principal, AssistantMessage userMessage) {
        boolean traceSet = false;
        if (traceId != null && !traceId.isBlank()) {
            MDC.put("traceId", traceId);
            traceSet = true;
        }
        try {
            safeSend(emitter, "generation.started", Map.of(
                    "streamId", streamId,
                    "orderId", context.conversation().orderId,
                    "mode", request == null || request.mode() == null ? "" : request.mode()));

            // 只发"已生成多少字"，**不发原文**：流式阶段拿到的是模型正在拼的 JSON，
            // 既不是正式回答，也不该出现在界面上（P5 四轮 / ADR-0079）。
            AtomicLong received = new AtomicLong();
            AtomicLong lastFlush = new AtomicLong(System.currentTimeMillis());
            AtomicLong lastSent = new AtomicLong(-1);
            Runnable[] flush = new Runnable[1];
            flush[0] = () -> {
                long chars = received.get();
                if (chars == lastSent.get()) {
                    return;
                }
                lastSent.set(chars);
                lastFlush.set(System.currentTimeMillis());
                send(emitter, "generation.delta", Map.of("receivedChars", chars, "preview", true));
            };

            RepairAssistantService.AssistantResult result = assistantService.run(
                    new RepairAssistantService.Command(context.conversation().orderId, conversationId,
                            context.question(), request == null ? null : request.docTypes(),
                            request == null ? null : request.topK(),
                            RoutingMode.parse(request == null ? null : request.mode()),
                            context.historyBlock(), true,
                            delta -> {
                                long total = received.addAndGet(delta.length());
                                long now = System.currentTimeMillis();
                                if (total % DELTA_FLUSH_CHARS < delta.length()
                                        || now - lastFlush.get() >= DELTA_FLUSH_MS) {
                                    flush[0].run();
                                }
                            }, principal));

            flush[0].run();
            safeSend(emitter, "generation.progress", Map.of("stage", "validating",
                    "message", "正在校验结构化回答并绑定引用"));

            if (!result.persistable()) {
                safeSend(emitter, "generation.failed", failurePayload(result.vo().answerType(),
                        result.vo().failureCategory(), result.vo().errorBrief(), "本次生成未产生可用结果"));
                emitter.complete();
                return;
            }

            String actor = principal == null || principal.username() == null ? "system" : principal.username();
            AssistantMessage assistantMessage = conversations.appendAssistantResult(conversationId, result, actor);
            conversations.bumpConversation(conversationId, 2, actor);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("conversation", conversations.view(conversationId, principal));
            payload.put("userMessage", conversations.messageView(userMessage));
            payload.put("assistantMessage", conversations.messageView(assistantMessage));
            payload.put("analysis", result.vo());
            safeSend(emitter, "generation.completed", payload);
            emitter.complete();
        } catch (ClientGone ex) {
            // 客户端已断开：中止生成，不写助手消息（用户消息已落库）
            log.info("SSE 客户端断开，生成中止 conversationId={}", conversationId);
            closed.set(true);
            emitter.complete();
        } catch (RuntimeException ex) {
            log.error("SSE 生成失败 conversationId={}", conversationId, ex);
            if (!closed.get()) {
                safeSend(emitter, "generation.failed", failurePayload("GENERATION_FAILED",
                        failureCategory(ex), brief(ex.getMessage()), "生成失败，请稍后重试"));
            }
            emitter.complete();
        } finally {
            if (traceSet) {
                MDC.remove("traceId");
            }
        }
    }

    /** 客户端已断开（写 SSE 失败）。 */
    private static final class ClientGone extends RuntimeException {
        ClientGone(Throwable cause) {
            super(cause);
        }
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, org.springframework.http.MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            throw new ClientGone(ex);
        }
    }

    private static void safeSend(SseEmitter emitter, String event, Object data) {
        try {
            send(emitter, event, data);
        } catch (ClientGone ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.debug("SSE 事件发送失败（已忽略）：{}", event);
        }
    }

    private static Map<String, Object> failurePayload(String answerType, String failureCategory,
                                                      String errorBrief, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("answerType", answerType);
        data.put("failureCategory", failureCategory);
        data.put("errorBrief", errorBrief);
        data.put("message", message);
        return data;
    }

    private static String failureCategory(RuntimeException ex) {
        if (ex instanceof ApiException api) {
            return switch (api.getCode()) {
                case 4701 -> "MODEL_OFFLINE";
                case 4702 -> "MODEL_TIMEOUT";
                case 4703 -> "CLOUD_UNAVAILABLE";
                case 4704 -> "BUDGET_EXCEEDED";
                case 4705 -> "RATE_LIMITED";
                case 4706 -> "STREAM_ABORTED";
                default -> "GENERATION_FAILED";
            };
        }
        return "GENERATION_FAILED";
    }

    private static String brief(String text) {
        if (text == null) {
            return null;
        }
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
