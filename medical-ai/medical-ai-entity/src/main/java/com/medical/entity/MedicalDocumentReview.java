package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 文档审核记录（V2 新增表）：每次审核追加一行，不覆盖，支持专业审核追溯。
 * reviewer 只存登录名，不存患者身份信息。
 */
@TableName("medical_document_review")
@Data
public class MedicalDocumentReview {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long documentId;
    private String versionNo;
    /** SUBMIT / APPROVE / REJECT */
    private String action;
    /** PENDING / APPROVED / REJECTED */
    private String result;
    private String reviewer;
    private String opinion;
    /** 审核时切片数快照 */
    private Integer chunkSnapshotCount;
    private LocalDateTime reviewedAt;
    private LocalDateTime createTime;
}
