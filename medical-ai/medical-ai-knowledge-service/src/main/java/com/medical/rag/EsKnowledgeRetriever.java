package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

import jakarta.annotation.Resource;
/**
 * Elasticsearch 检索实现（medical.rag.retriever=es）：委托 {@link EsHybridSearchService}。
 *
 * <p>与 {@link PgVectorKnowledgeRetriever} 产出同一 {@link KnowledgeCandidate} 结构，
 * Dubbo 契约、RagPipeline 与 Rerank 均无需改动。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.rag", name = "retriever", havingValue = "es")
public class EsKnowledgeRetriever implements KnowledgeRetriever {

    @Resource
    public EsHybridSearchService esHybridSearchService;

    @Override
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        return esHybridSearchService.search(question, topK).stream()
                .map(HybridHit::toCandidate)
                .toList();
    }
}
