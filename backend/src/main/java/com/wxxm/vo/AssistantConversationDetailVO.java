package com.wxxm.vo;

import java.util.List;

/**
 * 会话详情（含一页消息）。`messages` 按 sequence **升序**返回（前端直接渲染）。
 *
 * <p>分页口径：`current=1` 是**最新**一页（服务端按 sequence 倒序取，再反转）；
 * 这样"打开对话就看到最近内容"，历史向前翻页。
 */
public record AssistantConversationDetailVO(AssistantConversationVO conversation,
                                            List<AssistantMessageVO> messages,
                                            long total, long current, long size) {
}
