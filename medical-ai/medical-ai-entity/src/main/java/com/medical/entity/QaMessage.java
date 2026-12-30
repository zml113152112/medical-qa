package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/** 问答消息实体 */
@TableName("qa_message")
@Data
public class QaMessage {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long sessionId;
    /** USER / ASSISTANT / SYSTEM */
    private String role;
    private String content;
    /** 模型返回的真实 Prompt Token（含 system 与历史上下文）；历史数据为 null */
    private Long promptTokens;
    /** 模型返回的真实 Completion Token；历史数据为 null */
    private Long completionTokens;
    /** 模型返回的真实总 Token；历史数据为 null */
    private Long totalTokens;
    /** 实际调用的模型名 */
    private String model;
    private LocalDateTime createTime;
}
