package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/** 用户反馈实体 */
@TableName("qa_feedback")
@Data
public class QaFeedback {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long messageId;
    private Long sessionId;
    private Long userId;
    private Integer rating;
    private String comment;
    private LocalDateTime createTime;
}
