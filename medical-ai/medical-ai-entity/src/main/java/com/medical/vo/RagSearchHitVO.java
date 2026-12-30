package com.medical.vo;

import lombok.Data;

/** GET /knowledge/rag/search 调试响应：混合检索命中与打分明细。 */
@Data
public class RagSearchHitVO {

    private String chunkId;
    private String documentId;
    private String documentTitle;
    private String chunkTitle;
    private String contentPreview;
    private String sectionPath;
    private String sourcePage;
    private String publisher;
    private String version;
    private double lexicalScore;
    private double vectorScore;
    private double score;
    /** 实际生效的召回引擎：pgvector | es */
    private String retriever;
}
