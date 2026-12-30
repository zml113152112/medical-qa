package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

import jakarta.annotation.Resource;
/**
 * 第三阶段真实知识检索实现：委托 HybridSearchService 做词法 + pgvector 混合召回。
 *
 * <p>替换第一阶段 MockKnowledgeRetriever，但 KnowledgeRetriever 接口、RagPipeline、
 * QaService 与 7.2 接口均保持不变（架构文档第 10 节）。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.rag", name = "retriever", havingValue = "pgvector", matchIfMissing = true)
public class PgVectorKnowledgeRetriever implements KnowledgeRetriever {

    @Resource
    public HybridSearchService hybridSearchService;

    @Override
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        return hybridSearchService.search(question, topK).stream()
                .map(HybridHit::toCandidate)
                .toList();
    }
}
