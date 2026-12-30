package com.medical.dubbo;

import com.medical.ai.KnowledgeCandidate;
import com.medical.dubbo.api.KnowledgeRetrievalDubboService;
import com.medical.dubbo.constant.DubboConstants;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dubbo 契约维护测试：接口签名、RPC 模型可序列化、版本/超时常量稳定。
 * 修改本测试所断言的任何内容（接口方法、版本号、KnowledgeCandidate 构造/字段）都意味着契约变化，
 * 必须同步升级 {@link DubboConstants#KNOWLEDGE_RETRIEVAL_VERSION} 并通知所有消费方。
 */
class DubboContractTest {

    @Test
    void retrievalContractMethodsAreStable() throws NoSuchMethodException {
        Method retrieve = KnowledgeRetrievalDubboService.class.getMethod("retrieve", String.class, int.class);
        assertEquals(List.class, retrieve.getReturnType(), "retrieve 返回 List<KnowledgeCandidate>");
        assertEquals("retrieve", retrieve.getName());

        Method ping = KnowledgeRetrievalDubboService.class.getMethod("ping");
        assertEquals(String.class, ping.getReturnType(), "ping 用于维护探活");
    }

    @Test
    void knowledgeCandidateIsDubboSerializablePojo() throws NoSuchMethodException {
        assertTrue(Serializable.class.isAssignableFrom(KnowledgeCandidate.class),
                "KnowledgeCandidate 必须实现 Serializable 才能经 Dubbo/Hessian2 传输");
        assertNotNull(KnowledgeCandidate.class.getConstructor(), "Hessian2 反序列化需要无参构造器");
        assertNotNull(KnowledgeCandidate.class.getConstructor(
                String.class, String.class, String.class, String.class,
                String.class, String.class, String.class, String.class, double.class));

        KnowledgeCandidate candidate = new KnowledgeCandidate(
                "c1", "d1", "标题", "内容", "来源", "机构", "v1", "第 1 章", 0.42d);
        assertEquals("c1", candidate.chunkId());
        assertEquals("c1", candidate.getChunkId());
        assertEquals(0.42d, candidate.score());
        assertEquals(0.87d, candidate.withScore(0.87d).score());
        assertEquals(0.42d, candidate.withScore(0.87d).withScore(0.42d).score());
    }

    @Test
    void contractConstantsAreAlignedWithDeployment() {
        assertEquals("1.0.0", DubboConstants.KNOWLEDGE_RETRIEVAL_VERSION);
        assertEquals("medical-ai", DubboConstants.KNOWLEDGE_RETRIEVAL_GROUP);
        assertEquals(10000, DubboConstants.DEFAULT_TIMEOUT_MS);
        assertEquals(0, DubboConstants.NO_RETRY);
        assertEquals("dubbo", DubboConstants.PROTOCOL_NAME);
        assertEquals(20883, DubboConstants.KNOWLEDGE_DUBBO_PORT);
        assertEquals(20882, DubboConstants.MINI_DUBBO_PORT);
        assertEquals("com.medical.dubbo.api.KnowledgeRetrievalDubboService", DubboConstants.KNOWLEDGE_RETRIEVAL_INTERFACE);
    }
}
