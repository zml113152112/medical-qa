package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.MockModelProvider;
import com.medical.client.KnowledgeRetrievalClient;
import com.medical.config.QaProperties;
import com.medical.config.SecurityProperties;
import com.medical.security.MedicalSafetyGuard;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RAG 流水线单元测试（小程序服务侧）：召回由 KnowledgeRetrievalClient 注入（此处用内存桩模拟
 * knowledge-service 返回已重排片段），验证 Prompt、模型答案、输出安全检测与引用透传。
 */
class RagPipelineTest {

    private RagPipeline pipeline() {
        SecurityProperties securityProperties = new SecurityProperties();
        securityProperties.setRestrictedKeywords(List.of("给我开药"));
        MedicalSafetyGuard guard = new MedicalSafetyGuard();
        guard.properties = securityProperties;
        KnowledgeRetrievalClient stubClient = (question, topK) -> {
            if (question != null && question.contains("高血压")) {
                return List.of(new KnowledgeCandidate(
                        "c1", "d1", "高血压的基本概念",
                        "高血压是以体循环动脉血压持续升高为主要特征的常见慢性疾病。",
                        "《中国高血压防治指南》科普摘要", "国家心血管病中心", "v1.0", "第 1 章", 0.82d));
            }
            return List.of();
        };
        RagPipeline pipeline = new RagPipeline();
        pipeline.retrievalClient = stubClient;
        pipeline.promptTemplate = new PromptTemplate();
        pipeline.modelProvider = new MockModelProvider();
        pipeline.safetyGuard = guard;
        pipeline.qaProperties = new QaProperties();
        return pipeline;
    }

    @Test
    void shouldProduceAnswerPromptAndReferences() {
        RagResult result = pipeline().execute("什么是高血压？");
        assertTrue(result.outputSafe());
        assertFalse(result.answer().isBlank());
        assertTrue(result.prompt().contains("不进行疾病诊断"));
        assertTrue(result.prompt().contains("【已审核参考资料】"));
        assertFalse(result.references().isEmpty());
        assertTrue(result.references().stream().allMatch(c -> c.sourcePage() != null && c.version() != null));
    }

    @Test
    void shouldHandleInsufficientKnowledge() {
        RagResult result = pipeline().execute("一个完全不相关的随机问题xyz");
        assertTrue(result.outputSafe());
        assertTrue(result.prompt().contains("无可用参考资料"));
    }
}
