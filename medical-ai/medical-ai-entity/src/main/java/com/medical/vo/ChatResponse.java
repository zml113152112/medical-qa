package com.medical.vo;

import java.util.List;
import lombok.Data;

/**
 * AI 问答响应（需求文档 7.4）。
 */
@Data
public class ChatResponse {

    private String answer;
    private List<ReferenceVO> references;
    private String disclaimer;
    private String provider;
    private String sessionId;
    /** 本次 AI 回答的消息 ID（雪花 ID，用于提交用户反馈），无消息时为 null */
    private String messageId;
    /** 安全提示（如紧急症状就医提示），无提示时为 null */
    private String notice;
    /** 是否由安全规则拒答 */
    private boolean blocked;

    public static ChatResponse blocked(String sessionId, String answer, String disclaimer, String provider) {
        ChatResponse response = new ChatResponse();
        response.sessionId = sessionId;
        response.answer = answer;
        response.references = List.of();
        response.disclaimer = disclaimer;
        response.provider = provider;
        response.blocked = true;
        return response;
    }
}
