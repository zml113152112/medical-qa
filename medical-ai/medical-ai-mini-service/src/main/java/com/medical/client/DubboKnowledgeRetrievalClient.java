package com.medical.client;

import com.medical.ai.KnowledgeCandidate;
import com.medical.dubbo.api.KnowledgeRetrievalDubboService;
import com.medical.dubbo.constant.DubboConstants;
import lombok.extern.slf4j.Slf4j;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 运行期实现（Dubbo 消费端）：通过 {@link DubboReference} 引用 knowledge-service 暴露的
 * {@link KnowledgeRetrievalDubboService}（版本 1.0.0 / 分组 medical-ai），完成 RAG 召回调用。
 *
 * <p>注册中心为 Nacos（{@code dubbo.registry.address=nacos://nacos:8848}），接口级注册模式：
 * provider 注册 {@code providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai}，
 * 消费端订阅同一服务键后直连 provider 容器 IP:20883。</p>
 *
 * <p>治理策略：{@code timeout=10000ms}、{@code retries=0}（只读召回不重试）、{@code check=false}
 * （provider 未就绪不阻塞启动）。任何调用异常都记录日志并降级为空上下文，保证问答仍可回复
 * “资料不足”，不伪造引用。</p>
 */
@Component
@ConditionalOnProperty(name = "medical.knowledge.client", havingValue = "dubbo", matchIfMissing = true)
@Slf4j
public class DubboKnowledgeRetrievalClient implements KnowledgeRetrievalClient {

    @DubboReference(
            version = DubboConstants.KNOWLEDGE_RETRIEVAL_VERSION,
            group = DubboConstants.KNOWLEDGE_RETRIEVAL_GROUP,
            timeout = DubboConstants.DEFAULT_TIMEOUT_MS,
            retries = DubboConstants.NO_RETRY,
            check = false)
    private KnowledgeRetrievalDubboService knowledgeRetrievalService;

    /** Spring 使用无参构造器创建 Bean，代理字段由 Dubbo @DubboReference 注入 */
    public DubboKnowledgeRetrievalClient() {
    }

    /** 仅单元测试使用：注入桩实现验证透传与降级逻辑 */
    DubboKnowledgeRetrievalClient(KnowledgeRetrievalDubboService knowledgeRetrievalService) {
        this.knowledgeRetrievalService = knowledgeRetrievalService;
    }

    @Override
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        if (knowledgeRetrievalService == null) {
            log.warn("知识库 Dubbo 服务尚未注入（Dubbo 未启用或引用初始化失败），降级为空上下文");
            return List.of();
        }
        try {
            List<KnowledgeCandidate> result = knowledgeRetrievalService.retrieve(question, topK);
            return result == null ? List.of() : result;
        } catch (Exception e) {
            log.warn("Dubbo 调用知识库服务召回失败，降级为空上下文: {}", e.getMessage());
            return List.of();
        }
    }
}
