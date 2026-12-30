package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/** 回答参考资料实体 */
@TableName("qa_reference")
@Data
public class QaReference {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long messageId;
    private Long documentId;
    private Long chunkId;
    private String title;
    private String publisher;
    private String version;
    private String sourcePage;
    private String sourceUrl;
    private LocalDateTime createTime;
}
