package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.medical.common.JsonbStringTypeHandler;

import java.time.LocalDate;
import lombok.Data;

/**
 * 检索白名单视图 v_rag_eligible_chunks 的只读映射（V2 后共 24 列）。
 * 前 15 列与第一阶段一致，后 9 列为 V2 追加的切片元数据与向量化状态；
 * 过滤条件由视图保证：切片启用 + 文档审核通过 + 已发布 + 未过期。
 */
@TableName(value = "v_rag_eligible_chunks", autoResultMap = true)
@Data
public class RagEligibleChunk {

    @TableId(type = IdType.ASSIGN_ID)
    private Long chunkId;
    private Long documentId;
    private Integer chunkIndex;
    private String chunkTitle;
    private String content;
    private String sourcePage;
    private String documentTitle;
    private String source;
    private String publisher;
    private String sourceUrl;
    private String version;
    private LocalDate publishDate;
    private LocalDate effectiveDate;
    private LocalDate expireDate;
    private Long categoryId;

    // ---------------- V2 追加列（9） ----------------
    private Integer tokenCount;
    private Integer overlapTokenCount;
    private String sectionPath;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String contextMeta;
    private String embeddingStatus;
    private String contentHash;
    private Integer chunkCount;
    private String reviewStatus;
    private String status;
}
