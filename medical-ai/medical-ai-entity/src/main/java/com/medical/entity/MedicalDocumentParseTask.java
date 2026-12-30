package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 异步文档解析任务（V2 新增表）。
 * 对应需求 8 章流程：上传 → 类型检查 → 解析 → 清洗 → 结构化提取 → 切片。
 */
@TableName("medical_document_parse_task")
@Data
public class MedicalDocumentParseTask {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long documentId;
    private Long fileId;
    /** PENDING / PARSING / PARSED / FAILED */
    private String status;
    /** UPLOADED / TYPE_CHECK / PARSE / CLEAN / EXTRACT / CHUNK / DONE */
    private String stage;
    /** 0~100 */
    private Integer progress;
    private Integer retryCount;
    private Integer maxRetry;
    private Integer chunkCount;
    private Integer tokenTotal;
    /** 失败原因，不向前端暴露堆栈 */
    private String errorMessage;
    private LocalDateTime startTime;
    private LocalDateTime finishTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
