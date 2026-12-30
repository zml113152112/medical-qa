package com.medical.vo;

import lombok.Data;

/**
 * 用户反馈视图（第四阶段）。
 */
@Data
public class QaFeedbackVO {

    /** 雪花 ID 统一以字符串返回，避免前端 JS 数字精度丢失 */
    private String id;
    private String messageId;
    private String sessionId;
    private Integer rating;
    private String comment;
    private String createTime;
}
