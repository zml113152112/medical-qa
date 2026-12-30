package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * AI 问答请求（POST /api/v1/ai/chat）。
 */
@Data
public class ChatBo {

    /** 会话 ID，为空时自动创建新会话 */
    private String sessionId;

    @NotBlank(message = "问题不能为空")
    @Size(max = 500, message = "问题长度不能超过 500 字符")
    private String question;
}
