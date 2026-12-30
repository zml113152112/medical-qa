package com.medical.ai;

import java.util.List;

/**
 * Rerank 重排序接口（需求文档 6.3 仅给出注释，此处补充完整方法签名）。
 */
public interface RerankProvider {

    /**
     * 对候选知识片段重新排序。
     *
     * @param question   用户问题
     * @param candidates 混合检索得到的候选片段
     * @return 按相关性降序排列的候选片段（score 已更新）
     */
    List<KnowledgeCandidate> rerank(String question, List<KnowledgeCandidate> candidates);

    /** 供应商名称 */
    String getProviderName();
}
