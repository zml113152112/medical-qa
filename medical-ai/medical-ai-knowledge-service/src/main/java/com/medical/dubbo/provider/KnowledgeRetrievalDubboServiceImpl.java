package com.medical.dubbo.provider;

import com.medical.ai.KnowledgeCandidate;
import com.medical.dubbo.api.KnowledgeRetrievalDubboService;
import com.medical.dubbo.constant.DubboConstants;
import com.medical.service.RagRetrievalService;
import lombok.extern.slf4j.Slf4j;
import org.apache.dubbo.config.annotation.DubboService;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Resource;
/**
 * 知识召回 Dubbo 服务提供方实现（knowledge-service 侧）。
 *
 * <p>把内部的 {@link RagRetrievalService}（混合检索召回 → Rerank 重排 → 截断 topK）通过 Dubbo
 * 暴露给 mini-service；不再暴露任何 HTTP 内部接口。注册到 Nacos：
 * {@code providers:com.medical.dubbo.api.KnowledgeRetrievalDubboService:1.0.0:medical-ai}。</p>
 *
 * <p>由 {@code com.medical.config.DubboProviderConfig} 上的 {@code @EnableDubbo(scanBasePackages="com.medical.dubbo.provider")}
 * 扫描并注册为 Spring Bean（支持构造器注入 {@link RagRetrievalService}）；测试 profile 通过
 * {@code medical.dubbo.enabled=false} + {@code dubbo.enabled=false} 关闭 Dubbo 时不注册、不监听端口。</p>
 */
@DubboService(
        version = DubboConstants.KNOWLEDGE_RETRIEVAL_VERSION,
        group = DubboConstants.KNOWLEDGE_RETRIEVAL_GROUP,
        timeout = DubboConstants.DEFAULT_TIMEOUT_MS)
@Slf4j
public class KnowledgeRetrievalDubboServiceImpl implements KnowledgeRetrievalDubboService {

    @Resource
    public RagRetrievalService ragRetrievalService;

    @Override
    public List<KnowledgeCandidate> retrieve(String question, int topK) {
        int size = topK <= 0 ? DubboConstants.DEFAULT_TOP_K : topK;
        List<KnowledgeCandidate> result = ragRetrievalService.retrieve(question, size);
        if (log.isDebugEnabled()) {
            log.debug("Dubbo 召回调用：questionLength={}, topK={}, hits={}",
                    question == null ? 0 : question.length(), size, result == null ? 0 : result.size());
        }
        // 返回可变 ArrayList（可序列化集合），避免不可变集合在 Hessian2 序列化时的兼容问题
        return result == null ? new ArrayList<>() : new ArrayList<>(result);
    }

    @Override
    public String ping() {
        return DubboConstants.KNOWLEDGE_APPLICATION + "/dubbo/" + DubboConstants.KNOWLEDGE_RETRIEVAL_VERSION;
    }
}
