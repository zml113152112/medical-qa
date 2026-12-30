package com.medical.ai;


import com.medical.common.enums.MessageRoleEnum;
/**
 * 连续对话历史轮次（role 仅 USER / ASSISTANT）。
 */
public record ChatTurn(String role, String content) {

    public ChatTurn {
        if (!MessageRoleEnum.isChatRole(role)) {
            throw new IllegalArgumentException("history role must be USER or ASSISTANT");
        }
        content = content == null ? "" : content;
    }

    public static ChatTurn of(String role, String content) {
        return new ChatTurn(role, content);
    }
}
