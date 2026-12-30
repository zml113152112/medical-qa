package com.medical.rag;

import java.util.List;

/**
 * 混合检索统一抽象：PostgreSQL（pg_trgm + pgvector）与 Elasticsearch（BM25 + kNN）两种引擎实现。
 *
 * <p>由 {@code medical.rag.retriever} 选择主引擎；两种实现产出同一 {@link HybridHit} 结构，
 * 下游 {@code RagRetrievalService} 与 Rerank 权重无需区分引擎。</p>
 */
public interface HybridSearchEngine {

    /**
     * 混合检索。
     *
     * @param question 已脱敏的用户问题
     * @param topK     返回条数
     * @return 命中列表（按融合分降序，已过白名单合规过滤）
     */
    List<HybridHit> search(String question, int topK);

    /** 引擎标识：pgvector | es */
    String name();
}
