package com.medical.service;

import com.medical.ai.KnowledgeCandidate;
import java.util.List;

/**
 * RAG 召回服务（知识库域）：混合检索召回 → Rerank 重排 → 截取上下文片段。
 *
 * <p>微服务拆分后，原 RagPipeline 中的检索与重排两步留在 knowledge-service，
 * 由 {@code KnowledgeRetrievalDubboServiceImpl} 经 Dubbo（{@code KnowledgeRetrievalDubboService}）
 * 暴露给 mini-service；Prompt 组装、LLM 调用、输出安全审核与会话落库仍由 mini-service 的 RagPipeline 负责。</p>
 */
public interface RagRetrievalService {

    List<KnowledgeCandidate> retrieve(String question, int topK);

}
