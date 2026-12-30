package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.medical.common.JsonbStringTypeHandler;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 知识切片实体。embedding 第一阶段为 TEXT 占位，第三阶段迁移为 vector(1536)。
 * V2 追加 7 列：切片元数据与向量化状态（不触碰 embedding 列本身）。
 */
@TableName(value = "medical_chunk", autoResultMap = true)
@Data
public class MedicalChunk {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long documentId;
    private Integer chunkIndex;
    private String title;
    private String content;
    private String embedding;
    private String sourcePage;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    // ---------------- V2 扩列（7） ----------------
    /** 切片 Token 数（需求 8 章：500~800） */
    private Integer tokenCount;
    /** 相邻切片重叠 Token 数（80~120） */
    private Integer overlapTokenCount;
    /** 章节路径，如「第 2 章 / 2.1 临床表现」 */
    private String sectionPath;
    /** JSONB：scope 适用范围 / contraindication 禁忌 / evidenceLevel 证据等级 / keywords */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String contextMeta;
    /** 切片内容 SHA-256，用于增量向量化与变更检测 */
    private String contentHash;
    /** NOT_INDEXED / INDEXED / FAILED（第三阶段使用） */
    private String embeddingStatus;
    /** 向量化完成时间 */
    private LocalDateTime indexedTime;
}
