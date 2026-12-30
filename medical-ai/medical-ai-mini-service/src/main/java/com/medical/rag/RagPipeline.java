package com.medical.rag;

import com.medical.ai.ChatTurn;
import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.ModelProvider;
import com.medical.client.KnowledgeRetrievalClient;
import com.medical.config.QaProperties;
import com.medical.security.MedicalSafetyGuard;
import com.medical.security.SafetyCheckResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

import jakarta.annotation.Resource;
/**
 * RAG 流水线（小程序服务侧）。
 *
 * <pre>
 * 知识库召回（HTTP 调用 knowledge-service /internal/rag/retrieve，含混合检索 + Rerank）
 *   → 构建 Prompt（含连续对话历史）→ 调用 ModelProvider → 回答安全检查 → 返回答案及来源
 * </pre>
 *
 * <p>微服务拆分后，检索与重排位于 knowledge-service 的 {@code RagRetrievalService}，
 * 本类通过 {@link KnowledgeRetrievalClient} 获取已重排的上下文片段；
 * 问题校验、输入安全检测、脱敏由 {@link com.medical.service.QaService} 在入口完成。</p>
 */
@Component
@Slf4j
public class RagPipeline {

    private static final int CONTEXT_SIZE = 3;

    @Resource
    public KnowledgeRetrievalClient retrievalClient;
    @Resource
    public PromptTemplate promptTemplate;
    @Resource
    public ModelProvider modelProvider;
    @Resource
    public MedicalSafetyGuard safetyGuard;
    @Resource
    public QaProperties qaProperties;

    public RagResult execute(String sanitizedQuestion) {
        return execute(sanitizedQuestion, List.of());
    }

    /** 带连续对话历史的 RAG 执行 */
    public RagResult execute(String sanitizedQuestion, List<ChatTurn> history) {
        // 1. 知识库召回（knowledge-service 内完成混合检索 + Rerank，返回 top CONTEXT_SIZE 片段）
        List<KnowledgeCandidate> context = retrievalClient.retrieve(sanitizedQuestion, CONTEXT_SIZE);
        if (context == null) {
            context = List.of();
        }
        // 2. 构建 Prompt（含可配置系统规则与历史对话）
        String prompt = promptTemplate.build(sanitizedQuestion, context, qaProperties.getDisclaimer(), history);
        // 3. 调用统一模型接口（含真实 Token 用量）
        com.medical.ai.ModelResponse response = modelProvider.chatWithUsage(sanitizedQuestion, prompt, history);
        String rawAnswer = response.answer();
        // 4. 回答安全检查 + 异常拒答（用量仍返回，模型调用已实际发生）
        SafetyCheckResult outputCheck = safetyGuard.checkOutput(rawAnswer);
        if (!outputCheck.passed()) {
            log.warn("回答未通过输出安全检测，命中规则: {}", outputCheck.matchedKeywords());
            return new RagResult(safetyGuard.insufficientAnswer(), prompt, List.of(),
                    modelProvider.getProviderName(), false, response);
        }
        // 5. 返回答案、来源与真实用量
        return new RagResult(rawAnswer, prompt, context, modelProvider.getProviderName(), true, response);
    }
}
