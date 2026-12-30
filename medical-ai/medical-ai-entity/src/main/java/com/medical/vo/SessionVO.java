package com.medical.vo;

import java.util.List;
import lombok.Data;

/**
 * 会话详情（GET /api/v1/ai/session/{id}）。
 */
@Data
public class SessionVO {

    private String sessionId;
    private String title;
    private String createTime;
    private List<MessageVO> messages;
}
