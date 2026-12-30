package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 原始知识文件元数据（V2 新增表）：SHA-256 去重、存储位置、解析状态。
 * 文件二进制不入库，只保存 storage_path。
 */
@TableName("medical_document_file")
@Data
public class MedicalDocumentFile {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long documentId;
    private String versionNo;
    private String fileName;
    /** PDF / DOC / DOCX / TXT / HTML / HTM / XLS / XLSX */
    private String fileType;
    private String mimeType;
    private Long fileSize;
    /** SHA-256，同文档内唯一（uq_doc_file） */
    private String fileHash;
    /** LOCAL / MINIO */
    private String storageType;
    private String storagePath;
    /** PENDING / PARSING / PARSED / FAILED */
    private String parseStatus;
    private String parseError;
    private String uploadedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
