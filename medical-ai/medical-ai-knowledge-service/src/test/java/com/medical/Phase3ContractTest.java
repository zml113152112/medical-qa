package com.medical;

import com.medical.ai.LocalHashEmbeddingProvider;
import com.medical.ai.MockEmbeddingProvider;
import com.medical.ai.OpenAiCompatibleEmbeddingProvider;
import com.medical.common.ResultCode;
import com.medical.config.EmbeddingProperties;
import com.medical.config.RagProperties;
import com.medical.rag.HybridRerankProvider;
import com.medical.rag.MockKnowledgeRetriever;
import com.medical.rag.PgVectorKnowledgeRetriever;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 第三阶段契约核对（纯反射 + 本地算法单测，不依赖 Spring 上下文与 pgvector）：
 * 条件化装配、新增端点、错误码、1536 维向量特性与 Rerank 行为。
 */
class Phase3ContractTest {

    @Test
    void phase3InfrastructureClassesExist() throws ClassNotFoundException {
        for (String name : Arrays.asList(
                "com.medical.common.VectorStringTypeHandler",
                "com.medical.mapper.VectorizationMapper",
                "com.medical.mapper.RagSearchMapper",
                "com.medical.knowledge.VectorizationService",
                "com.medical.config.VectorizationScheduler",
                "com.medical.rag.HybridSearchService",
                "com.medical.rag.HybridHit",
                "com.medical.controller.VectorizationController",
                "com.medical.controller.RagDebugController",
                "com.medical.vo.VectorizationStatusVO",
                "com.medical.vo.BackfillResultVO",
                "com.medical.vo.RagSearchHitVO",
                "com.medical.bo.BackfillBo")) {
            assertNotNull(Class.forName(name), "缺少类 " + name);
        }
    }

    @Test
    void phase3ErrorCodesAreDefined() {
        Set<Integer> codes = Arrays.stream(ResultCode.values())
                .map(ResultCode::getCode).collect(Collectors.toSet());
        for (int code = 3101; code <= 3103; code++) {
            assertTrue(codes.contains(code), "缺少错误码 " + code);
        }
    }

    @Test
    void implementationSwitchIsMutuallyExclusive() {
        assertEquals("pgvector", condition(PgVectorKnowledgeRetriever.class).havingValue());
        assertEquals("mock", condition(MockKnowledgeRetriever.class).havingValue());
        assertEquals("hybrid", condition(HybridRerankProvider.class).havingValue());
        assertEquals("local-hash", condition(LocalHashEmbeddingProvider.class).havingValue());
        assertEquals("openai-compatible", condition(OpenAiCompatibleEmbeddingProvider.class).havingValue());
        assertEquals("mock", condition(MockEmbeddingProvider.class).havingValue());
    }

    @Test
    void vectorizationAndRagDebugEndpointsAreMapped() {
        assertTrue(hasMapping("com.medical.controller.VectorizationController", "status", GetMapping.class));
        assertTrue(hasMapping("com.medical.controller.VectorizationController", "backfill", PostMapping.class));
        assertTrue(hasMapping("com.medical.controller.VectorizationController", "reindex", PostMapping.class));
        assertTrue(hasMapping("com.medical.controller.RagDebugController", "search", GetMapping.class));
    }

    @Test
    void localHashEmbeddingIsDeterministicNormalizedAnd1536() {
        EmbeddingProperties properties = new EmbeddingProperties();
        assertEquals(512, properties.getDimension(), "默认维度应为本地中文语义模型的 512 维");
        // 回退到离线哈希实现时，需显式把维度设回 V1 迁移的 vector(1536)
        properties.setDimension(1536);
        LocalHashEmbeddingProvider provider = new LocalHashEmbeddingProvider();
        provider.properties = properties;
        provider.init();
        float[] a = provider.embed("高血压是以体循环动脉血压持续升高为主要特征的慢性疾病");
        float[] b = provider.embed("高血压是以体循环动脉血压持续升高为主要特征的慢性疾病");
        float[] c = provider.embed("血常规检查包含白细胞与血小板指标");
        assertEquals(1536, a.length);
        double norm = 0.0d;
        for (int i = 0; i < a.length; i++) {
            assertEquals(a[i], b[i], 1e-7f, "同文本必须得到相同向量");
            norm += a[i] * a[i];
        }
        assertEquals(1.0d, norm, 1e-4, "向量应 L2 归一化");
        assertTrue(cosine(a, b) > cosine(a, c), "相同文本相似度应高于不同文本");
        assertEquals("local-hash-1536", provider.getProviderName());
    }

    @Test
    void ragPropertiesDefaultsMatchDesign() {
        RagProperties p = new RagProperties();
        assertEquals("pgvector", p.getRetriever());
        assertEquals("hybrid", p.getRerank());
        assertEquals(20, p.getCandidateSize());
        assertEquals(0.45d, p.getLexicalWeight(), 1e-9);
        assertEquals(0.55d, p.getVectorWeight(), 1e-9);
        assertEquals(0.12d, p.getMinScore(), 1e-9);
        assertTrue(p.getVectorization().isEnabled());
        assertTrue(p.getVectorization().isOnStartup());
    }

    private ConditionalOnProperty condition(Class<?> type) {
        ConditionalOnProperty annotation = type.getAnnotation(ConditionalOnProperty.class);
        assertNotNull(annotation, type.getSimpleName() + " 缺少 @ConditionalOnProperty");
        return annotation;
    }

    private boolean hasMapping(String className, String methodName, Class<? extends java.lang.annotation.Annotation> annotation) {
        try {
            Class<?> type = Class.forName(className);
            for (Method method : type.getDeclaredMethods()) {
                if (method.getName().equals(methodName) && method.isAnnotationPresent(annotation)) return true;
            }
            return false;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0.0d;
        for (int i = 0; i < a.length; i++) dot += a[i] * b[i];
        return dot;
    }
}
