package com.medical.ai;

/**
 * Embedding 向量模型接口（需求文档 6.2）。
 */
public interface EmbeddingProvider {

    /**
     * 将文本转换为向量。
     *
     * @param text 输入文本
     * @return 向量（维度由具体模型决定）
     */
    float[] embed(String text);

    /** 供应商名称 */
    String getProviderName();
}
