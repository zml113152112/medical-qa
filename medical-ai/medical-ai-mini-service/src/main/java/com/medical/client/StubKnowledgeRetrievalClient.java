package com.medical.client;

import com.medical.ai.KnowledgeCandidate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 单元测试占位客户端（medical.knowledge.client=stub）：不发起 Dubbo 调用，返回空上下文。
 * 集成环境请使用 dubbo 实现（{@link DubboKnowledgeRetrievalClient}）。
 */
@Component
@ConditionalOnProperty(name = "medical.knowledge.client", havingValue = "stub")
public class StubKnowledgeRetrievalClient implements KnowledgeRetrievalClient {

    @Override
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        return List.of();
    }
}
