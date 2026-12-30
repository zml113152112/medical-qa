package com.medical.client;

import com.medical.ai.KnowledgeCandidate;

import java.util.List;

/**
 * 知识召回客户端：mini-service 调用 knowledge-service 获取重排后的上下文片段。
 *
 * <p>实现：{@link DubboKnowledgeRetrievalClient}（运行期，Dubbo RPC 调用 knowledge-service 的
 * {@code KnowledgeRetrievalDubboService}，契约维护在 medical-ai-dubbo 模块）、
 * {@link StubKnowledgeRetrievalClient}（单元测试 profile）。</p>
 */
public interface KnowledgeRetrievalClient {

    /**
     * 召回并重排后的上下文片段；服务不可用时降级返回空列表（不抛异常，保证问答仍可回复"资料不足"）。
     *
     * @param question 已脱敏的问题
     * @param topK     需要的上下文片段数
     */
    List<KnowledgeCandidate> retrieve(String question, int topK);
}
