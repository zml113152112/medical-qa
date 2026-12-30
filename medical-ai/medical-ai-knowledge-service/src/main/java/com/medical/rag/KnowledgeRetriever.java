package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;

import java.util.List;

/**
 * 知识检索接口（第一阶段为 Mock 实现，第三阶段替换为向量 + 全文混合检索）。
 */
public interface KnowledgeRetriever {

    /**
     * 混合检索候选知识片段。
     *
     * @param question 已脱敏的用户问题
     * @param topK     返回条数
     * @return 候选片段（仅包含审核通过、已发布、未过期、已启用的知识）
     */
    List<KnowledgeCandidate> retrieve(String question, int topK);
}
