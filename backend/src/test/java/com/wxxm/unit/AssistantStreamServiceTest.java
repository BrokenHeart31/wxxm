package com.wxxm.unit;

import com.wxxm.common.exception.AssistantRateLimitedException;
import com.wxxm.dto.AssistantAskRequest;
import com.wxxm.entity.AssistantConversation;
import com.wxxm.entity.AssistantMessage;
import com.wxxm.entity.RepairOrder;
import com.wxxm.security.AuthPrincipal;
import com.wxxm.service.assistant.AssistantConversationService;
import com.wxxm.service.assistant.AssistantStreamService;
import com.wxxm.service.assistant.RepairAssistantService;
import com.wxxm.vo.AssistantAnalyzeVO;
import com.wxxm.vo.AssistantConversationVO;
import com.wxxm.vo.AssistantMessageVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 流式事件编排单测（`T-P502` / `ADR-0075`）。
 *
 * <p>用记录型 {@link SseEmitter} 捕获事件，不起 HTTP、不连库。要固定的事实：
 * <ol>
 *   <li>事件顺序：accepted → started → progress → delta → completed；</li>
 *   <li>失败只发 `generation.failed`，**不写助手消息**（不伪造回答）；</li>
 *   <li>不可持久化的结果（GENERATION_FAILED）同样不写助手消息。</li>
 * </ol>
 */
@DisplayName("流式事件编排")
class AssistantStreamServiceTest {

    /** 记录事件名与数据；`complete()` 时放行等待。 */
    static class RecordingEmitter extends SseEmitter {
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<Object> payloads = new CopyOnWriteArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);

        @Override
        public void send(SseEventBuilder builder) {
            String event = "message";
            Object payload = null;
            for (ResponseBodyEmitter.DataWithMediaType item : builder.build()) {
                Object data = item.getData();
                if (data instanceof String text && text.startsWith("event:")) {
                    String raw = text.substring(6);
                    int lineEnd = raw.indexOf('\n');
                    event = lineEnd >= 0 ? raw.substring(0, lineEnd) : raw;
                } else if (data != null) {
                    payload = data;
                }
            }
            events.add(event);
            payloads.add(payload);
        }

        @Override
        public void complete() {
            done.countDown();
        }

        @Override
        public void completeWithError(Throwable ex) {
            done.countDown();
        }
    }

    private static AssistantConversation conversation() {
        AssistantConversation conversation = new AssistantConversation();
        conversation.id = 7L;
        conversation.orderId = 11L;
        conversation.status = 1;
        conversation.ownerStaffId = 3L;
        return conversation;
    }

    private AssistantStreamService service(AssistantConversationService conversations,
                                           RepairAssistantService assistant, RecordingEmitter emitter) {
        return new AssistantStreamService(conversations, assistant) {
            @Override
            protected SseEmitter newEmitter() {
                return emitter;
            }
        };
    }

    private static AssistantConversationService.AskContext context() {
        RepairOrder order = new RepairOrder();
        order.id = 11L;
        return new AssistantConversationService.AskContext(conversation(), order, "问题", "问题", "");
    }

    @Test
    @DisplayName("成功：accepted → started → delta → progress → completed")
    void successEmitsFullSequence() throws Exception {
        AssistantConversationService conversations = mock(AssistantConversationService.class);
        RepairAssistantService assistant = mock(RepairAssistantService.class);
        when(conversations.prepareAsk(anyLong(), any(), any())).thenReturn(context());
        AssistantMessage userMessage = new AssistantMessage();
        userMessage.id = 100L;
        when(conversations.appendUserMessage(anyLong(), any())).thenReturn(userMessage);

        RepairAssistantService.AssistantResult result = mock(RepairAssistantService.AssistantResult.class);
        AssistantAnalyzeVO vo = mock(AssistantAnalyzeVO.class);
        AssistantAnalyzeVO.GenerationView generation = mock(AssistantAnalyzeVO.GenerationView.class);
        when(result.persistable()).thenReturn(true);
        when(result.vo()).thenReturn(vo);
        when(result.answerJson()).thenReturn("{}");
        when(result.requestId()).thenReturn("req-1");
        when(vo.generation()).thenReturn(generation);
        when(vo.answerType()).thenReturn("ANSWERED");
        when(vo.answerTypeLabel()).thenReturn("已生成完整分析");
        when(vo.summary()).thenReturn("摘要");
        when(generation.provider()).thenReturn("fake");
        when(generation.model()).thenReturn("fake-assistant");
        when(generation.citationCount()).thenReturn(1);
        when(assistant.run(any())).thenAnswer(invocation -> {
            RepairAssistantService.Command command = invocation.getArgument(0);
            command.onDelta().accept("第一段");
            command.onDelta().accept("第二段");
            return result;
        });
        AssistantMessage assistantMessage = new AssistantMessage();
        assistantMessage.id = 101L;
        when(conversations.appendAssistantResult(anyLong(), any(), anyString())).thenReturn(assistantMessage);
        when(conversations.view(anyLong(), any())).thenReturn(mock(AssistantConversationVO.class));
        when(conversations.messageView(any())).thenReturn(mock(AssistantMessageVO.class));

        RecordingEmitter emitter = new RecordingEmitter();
        service(conversations, assistant, emitter).stream(7L, new AssistantAskRequest("问题", null, null, null),
                mock(AuthPrincipal.class));

        assertThat(emitter.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(emitter.events).containsSubsequence("request.accepted", "generation.started",
                "generation.delta", "generation.progress", "generation.completed");
        assertThat(emitter.events).doesNotContain("generation.failed");
        // 流式在独立线程执行，审计主体必须显式传递（mock principal.username() 为 null → "system"）
        verify(conversations).appendAssistantResult(eq(7L), any(), eq("system"));
    }

    @Test
    @DisplayName("失败：只发 generation.failed，不写助手消息")
    void failureDoesNotPersistAssistantMessage() throws Exception {
        AssistantConversationService conversations = mock(AssistantConversationService.class);
        RepairAssistantService assistant = mock(RepairAssistantService.class);
        when(conversations.prepareAsk(anyLong(), any(), any())).thenReturn(context());
        AssistantMessage userMessage = new AssistantMessage();
        userMessage.id = 200L;
        when(conversations.appendUserMessage(anyLong(), any())).thenReturn(userMessage);
        when(assistant.run(any())).thenThrow(new AssistantRateLimitedException("太快", 9));

        RecordingEmitter emitter = new RecordingEmitter();
        service(conversations, assistant, emitter).stream(7L, new AssistantAskRequest("问题", null, null, null),
                mock(AuthPrincipal.class));

        assertThat(emitter.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(emitter.events).contains("request.accepted", "generation.started", "generation.failed");
        assertThat(emitter.events).doesNotContain("generation.completed");
        verify(conversations, never()).appendAssistantResult(anyLong(), any(), anyString());
        verify(conversations, never()).bumpConversation(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("不可持久化（GENERATION_FAILED）：发 failed，不写助手消息")
    void nonPersistableDoesNotWriteMessage() throws Exception {
        AssistantConversationService conversations = mock(AssistantConversationService.class);
        RepairAssistantService assistant = mock(RepairAssistantService.class);
        when(conversations.prepareAsk(anyLong(), any(), any())).thenReturn(context());
        AssistantMessage userMessage = new AssistantMessage();
        userMessage.id = 300L;
        when(conversations.appendUserMessage(anyLong(), any())).thenReturn(userMessage);

        RepairAssistantService.AssistantResult result = mock(RepairAssistantService.AssistantResult.class);
        AssistantAnalyzeVO vo = mock(AssistantAnalyzeVO.class);
        when(result.persistable()).thenReturn(false);
        when(result.vo()).thenReturn(vo);
        when(vo.answerType()).thenReturn("GENERATION_FAILED");
        when(vo.failureCategory()).thenReturn("STRUCTURE_INVALID");
        when(vo.errorBrief()).thenReturn("坏 JSON");
        when(assistant.run(any())).thenReturn(result);

        RecordingEmitter emitter = new RecordingEmitter();
        service(conversations, assistant, emitter).stream(7L, new AssistantAskRequest("问题", null, null, null),
                mock(AuthPrincipal.class));

        assertThat(emitter.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(emitter.events).contains("generation.failed");
        assertThat(emitter.events).doesNotContain("generation.completed");
        verify(conversations, never()).appendAssistantResult(anyLong(), any(), anyString());
    }
}
