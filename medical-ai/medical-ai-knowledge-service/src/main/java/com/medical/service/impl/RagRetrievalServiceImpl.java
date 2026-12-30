package com.medical.service.impl;

import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.RerankProvider;
import com.medical.rag.KnowledgeRetriever;
import org.springframework.stereotype.Service;

import java.util.List;
import com.medical.service.RagRetrievalService;

import jakarta.annotation.Resource;
/**
 * RAG 召回服务（知识库域）：混合检索召回 → Rerank 重排 → 截取上下文片段。
 *
 * <p>微服务拆分后，原 RagPipeline 中的检索与重排两步留在 knowledge-service，
 * 由 {@code KnowledgeRetrievalDubboServiceImpl} 经 Dubbo（{@code KnowledgeRetrievalDubboService}）
 * 暴露给 mini-service；Prompt 组装、LLM 调用、输出安全审核与会话落库仍由 mini-service 的 RagPipeline 负责。</p>
 */
@Service
public class RagRetrievalServiceImpl implements RagRetrievalService {

    /** 单次召回的候选数量（与原 RagPipeline.RETRIEVE_CANDIDATES 一致） */
    private static final int RETRIEVE_CANDIDATES = 6;
    /** 单次问答最多返回的上下文片段（与原 RagPipeline.CONTEXT_SIZE 一致） */
    public static final int DEFAULT_CONTEXT_SIZE = 3;
    private static final int MAX_CONTEXT_SIZE = 10;

    @Resource
    public KnowledgeRetriever knowledgeRetriever;
    @Resource
    public RerankProvider rerankProvider;

    /**
     * 召回并重排，返回相关性最高的 topK 片段（已过白名单视图过滤）。
     *
     * @param question 已脱敏的用户问题
     * @param topK     需要的上下文片段数（1~10，默认 3）
     */
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        int size = Math.max(1, Math.min(topK, MAX_CONTEXT_SIZE));
        int retrieveCount = Math.max(RETRIEVE_CANDIDATES, size * 2);
        List<KnowledgeCandidate> candidates = knowledgeRetriever.retrieve(question, retrieveCount);
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<KnowledgeCandidate> reranked = rerankProvider.rerank(question, candidates);
        if (reranked == null) {
            return List.of();
        }
        return reranked.stream().limit(size).toList();
    }
}
