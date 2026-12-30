package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Data;

/**
 * 文档版本实体。V2 追加 4 列，快照完整化；部分唯一索引保证每文档唯一当前版本。
 */
@TableName("medical_document_version")
@Data
public class MedicalDocumentVersion {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long documentId;
    private String versionNo;
    private String title;
    private String contentSnapshot;
    private String source;
    private String publisher;
    private String sourceUrl;
    private LocalDate publishDate;
    private LocalDate effectiveDate;
    private LocalDate expireDate;
    private String changeNote;
    private String createdBy;
    private LocalDateTime createTime;

    // ---------------- V2 扩列（4） ----------------
    /** 该版本对应原始文件 SHA-256 */
    private String fileHash;
    /** 该版本切片数 */
    private Integer chunkCount;
    /** 是否当前版本，uq_doc_version_current 保证每文档唯一 */
    private Boolean isCurrent;
    /** 更新时间（is_current 切换时由触发器维护） */
    private LocalDateTime updateTime;
}
