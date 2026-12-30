package com.medical.ai;

import com.medical.utils.KeywordMatcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 第一阶段 Mock Rerank：使用字符二元组重叠度做轻量重排序。
 * 后续可替换为 Cross-Encoder 等真实重排序模型，业务层无需改动。
 */
@Component
@ConditionalOnProperty(prefix = "medical.rag", name = "rerank", havingValue = "mock")
public class MockRerankProvider implements RerankProvider {

    private static final double RETRIEVAL_WEIGHT = 0.6d;
    private static final double LEXICAL_WEIGHT = 0.4d;

    @Override
    public List<KnowledgeCandidate> rerank(String question, List<KnowledgeCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        return candidates.stream()
                .map(c -> c.withScore(RETRIEVAL_WEIGHT * c.score()
                        + LEXICAL_WEIGHT * KeywordMatcher.bigramSimilarity(question, c.title() + " " + c.content())))
                .sorted(Comparator.comparingDouble(KnowledgeCandidate::score).reversed())
                .toList();
    }

    @Override
    public String getProviderName() {
        return "mock-rerank";
    }
}
