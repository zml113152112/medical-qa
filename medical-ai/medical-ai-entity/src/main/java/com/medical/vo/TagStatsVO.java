package com.medical.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 标签容量监控与热度 Top N（GET /knowledge/tag/stats） */
@Data
public class TagStatsVO {

    private long totalTags;
    private long autoTags;
    private long manualTags;
    /** 无文档引用且为 COLLECT_ 前缀的自动标签数 */
    private long orphanAutoTags;
    private long taggedDocuments;
    private long totalRelations;
    /** 单篇文档当前绑定标签数峰值 */
    private long maxTagsPerDocument;
    /** 单篇文档允许绑定的标签上限 */
    private int maxDocumentTags;
    /** NORMAL / WARNING / CRITICAL */
    private String capacityLevel = "NORMAL";
    private List<String> alerts = new ArrayList<>();
    private List<TagHotVO> hotTags = new ArrayList<>();
    private String generatedAt;
}
