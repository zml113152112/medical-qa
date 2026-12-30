package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Data;

/**
 * 医疗知识文档实体（支持审核、版本控制与来源追溯）。
 * V2 追加 17 列：解析 / 审核 / 发布 / 文件摘要 / 审计（派生冗余，真值以子表为准）。
 */
@TableName("medical_document")
@Data
public class MedicalDocument {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String title;
    private Long categoryId;
    private String source;
    private String publisher;
    private String sourceUrl;
    private String version;
    private LocalDate publishDate;
    private LocalDate effectiveDate;
    private LocalDate expireDate;
    /** PENDING / APPROVED / REJECTED */
    private String reviewStatus;
    /** DRAFT / PUBLISHED / OFFLINE */
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    // ---------------- V2 扩列（17） ----------------
    /** NONE / PENDING / PARSING / PARSED / FAILED */
    private String parseStatus;
    /** 当前切片数，解析完成后回填；真值以 medical_chunk 为准 */
    private Integer chunkCount;
    /** 当前解析任务 ID */
    private Long currentParseTaskId;
    /** 当前文件 SHA-256 摘要 */
    private String fileHash;
    /** PDF / DOC / DOCX / TXT / HTML / XLS / XLSX */
    private String fileType;
    /** 当前文件字节数 */
    private Long fileSize;
    private String reviewBy;
    private LocalDateTime reviewTime;
    private String reviewOpinion;
    private String publishBy;
    private LocalDateTime publishTime;
    private String offlineBy;
    private LocalDateTime offlineTime;
    private String offlineReason;
    private String createdBy;
    private String updatedBy;
    /** 最近解析失败原因，不暴露堆栈 */
    private String parseError;
}
