package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 文档标签关联（删除文档时由外键级联清理）。
 */
@TableName("medical_document_tag")
@Data
public class MedicalDocumentTag {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long documentId;
    private Long tagId;
    private LocalDateTime createTime;
}
