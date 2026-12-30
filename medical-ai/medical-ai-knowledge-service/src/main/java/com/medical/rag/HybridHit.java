package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;

/** 混合检索的一路命中结果（含词法分、向量分与融合分），供 RAG 流水线与调试接口共用。 */
public record HybridHit(
        String chunkId,
        String documentId,
        String title,
        String content,
        String documentTitle,
        String source,
        String publisher,
        String version,
        String sourcePage,
        String sectionPath,
        double lexicalScore,
        double vectorScore,
        double score
) {
    public KnowledgeCandidate toCandidate() {
        return new KnowledgeCandidate(chunkId, documentId, title, content,
                source, publisher, version, sourcePage, score);
    }
}
