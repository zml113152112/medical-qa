package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.RerankProvider;
import com.medical.utils.KeywordMatcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 第三阶段 Rerank：在混合召回分上叠加标题命中、关键词覆盖率与二元组相似度做精排。
 * 真实 Cross-Encoder 属第四阶段「接入选定的大模型」，接口已预留。
 */
@Component
@ConditionalOnProperty(prefix = "medical.rag", name = "rerank", havingValue = "hybrid", matchIfMissing = true)
public class HybridRerankProvider implements RerankProvider {

    private static final double RETRIEVAL_WEIGHT = 0.65d;
    private static final double TITLE_WEIGHT = 0.15d;
    private static final double COVERAGE_WEIGHT = 0.10d;
    private static final double BIGRAM_WEIGHT = 0.10d;

    @Override
    public List<KnowledgeCandidate> rerank(String question, List<KnowledgeCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        return candidates.stream()
                .map(c -> c.withScore(
                        RETRIEVAL_WEIGHT * c.score()
                                + TITLE_WEIGHT * KeywordMatcher.keywordScore(c.title(), question)
                                + COVERAGE_WEIGHT * KeywordMatcher.keywordScore(c.content(), question)
                                + BIGRAM_WEIGHT * KeywordMatcher.bigramSimilarity(question, c.title() + " " + c.content())))
                .sorted(Comparator.comparingDouble(KnowledgeCandidate::score).reversed())
                .toList();
    }

    @Override
    public String getProviderName() {
        return "hybrid-rerank";
    }
}
